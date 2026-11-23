package com.minicoze.server.conversation.service.impl;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.minicoze.server.common.document.DocumentTextParser;
import com.minicoze.server.common.storage.OssObjectReader;
import com.minicoze.server.conversation.entity.MessageAttachmentEntity;
import com.minicoze.server.conversation.mapper.MessageAttachmentMapper;
import com.minicoze.server.conversation.service.AttachmentDocumentService;
import com.minicoze.server.conversation.service.TokenEstimator;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.service.FileService;

/**
 * 文档解析的默认实现。
 *
 * 几个刻意的取舍：
 * - 解析结果落库缓存，但存的是**完整正文**（硬上限 6 万字符），不是当轮截断后的片段：
 *   预算可能随轮次变化（多附件时会重新分配），存片段会让第二次注入反而更少。
 * - 预算按 water-filling 分配（均分保底 + 剩余回收），不做「顺序取满」：
 *   后者会让第 2、3 份完全没有内容，而模型仍会作答 —— 属于静默失效。
 * - 单份失败只标记该份，其余照常：一份坏文件不该让另外两份也失效。
 * - 扫描件（无文本层）不静默跳过，返回可执行建议（改用图片上传走视觉理解）。
 */
@Component
public class AttachmentDocumentServiceImpl implements AttachmentDocumentService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentDocumentServiceImpl.class);

    /** message_attachment.kind 的文档取值，与 ChatServiceImpl 的约定一致 */
    private static final String KIND_DOCUMENT = "DOCUMENT";

    /**
     * 缓存正文的硬上限。
     *
     * 为什么不无限存：单个附件动辄几十万字，全部塞进 TEXT 会让表迅速膨胀。
     * 6 万字符约等于 100 页中文，覆盖真实场景；超出的部分不缓存，
     * 下次问到再重新解析（罕见路径，可接受）。
     */
    private static final int MAX_CACHE_CHARS = 60_000;

    /** 截断时至少留这么多字符，避免预算极小时注入一段无意义的开头 */
    private static final int MIN_INJECT_CHARS = 200;

    private final MessageAttachmentMapper attachmentMapper;
    private final FileService fileService;
    private final OssObjectReader ossObjectReader;
    private final DocumentTextParser documentTextParser;

    public AttachmentDocumentServiceImpl(MessageAttachmentMapper attachmentMapper,
                                         FileService fileService,
                                         OssObjectReader ossObjectReader,
                                         DocumentTextParser documentTextParser) {
        this.attachmentMapper = attachmentMapper;
        this.fileService = fileService;
        this.ossObjectReader = ossObjectReader;
        this.documentTextParser = documentTextParser;
    }

    @Override
    public String describeDocuments(Long userMessageId, Long userId, String traceId,
                                    int budgetTokens) {
        if (userMessageId == null) {
            return "";
        }

        List<MessageAttachmentEntity> documents = documentAttachments(userMessageId);
        if (documents.isEmpty()) {
            return "";
        }
        if (budgetTokens <= 0) {
            // 历史已经很长，硬塞会把请求顶爆模型窗口。
            // 但要明确告知，不能静默忽略用户的附件。
            return "\n\n[附件提示] 本会话上下文已较长，本轮上传的文档未展开。"
                    + "如需针对这份文档提问，建议新开一个会话说清楚要问什么。";
        }

        // 1) 逐份拿到完整正文（缓存优先），失败的标记后跳过
        List<ResolvedDocument> resolved = new ArrayList<>(documents.size());
        for (MessageAttachmentEntity attachment : documents) {
            ResolvedDocument doc = extract(attachment, userId, traceId);
            if (doc == null) {
                markEmpty(attachment, traceId);
                resolved.add(new ResolvedDocument(attachment, "", 0, true));
                continue;
            }
            resolved.add(doc);
        }

        List<ResolvedDocument> usable = resolved.stream().filter(d -> !d.empty).toList();
        if (usable.isEmpty()) {
            // 全是扫描件/失败：给一句可执行的建议，而不是静默返回空串
            return "\n\n[附件提示] 本轮上传的文档没有可提取的文字"
                    + "（可能是扫描件或纯图片）。建议改用图片方式上传，"
                    + "系统会用视觉模型识别图中文字。";
        }

        // 2) 按需求做 water-filling 分配
        int[] allocations = allocate(usable, budgetTokens);

        // 3) 按分配截断并拼装
        StringBuilder sb = new StringBuilder();
        sb.append("\n\n以下是用户本轮上传文档的内容");
        if (budgetTokens < INJECT_TOKEN_BUDGET) {
            sb.append("（本轮上下文较长，已压缩注入量）");
        }
        sb.append("：");

        for (int i = 0; i < usable.size(); i++) {
            ResolvedDocument doc = usable.get(i);
            int maxChars = charsForTokens(allocations[i]);
            String body = doc.fullText.length() <= maxChars
                    ? doc.fullText
                    : doc.fullText.substring(0, maxChars);
            boolean truncated = body.length() < doc.fullText.length();

            sb.append("\n\n[文档 ").append(i + 1).append(": ")
                    .append(doc.attachment.getFileName()).append("]\n")
                    .append(body);
            if (truncated) {
                sb.append("\n（内容已截断：原文 ").append(doc.originalChars)
                        .append(" 字，本次注入 ").append(body.length())
                        .append(" 字。如需细节请指明具体位置或页码）");
            }
            persist(doc, body, truncated, traceId);
        }

        log.info("[document] 文档注入完成 份数={} 预算={}token traceId={}",
                usable.size(), budgetTokens, traceId);
        return sb.toString();
    }

    /** 取本轮消息里的文档附件；图片不走这里（由视觉链路处理）。 */
    private List<MessageAttachmentEntity> documentAttachments(Long userMessageId) {
        List<MessageAttachmentEntity> rows = attachmentMapper.selectByMessageId(userMessageId);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<MessageAttachmentEntity> documents = new ArrayList<>(rows.size());
        for (MessageAttachmentEntity row : rows) {
            if (KIND_DOCUMENT.equals(row.getKind()) && row.getFileId() != null) {
                documents.add(row);
                if (documents.size() >= MAX_DOCS) {
                    break;
                }
            }
        }
        return documents;
    }

    /**
     * 拿到一份文档的完整正文：缓存命中直接用，否则读 OSS + 解析并写回缓存。
     *
     * 任何异常都返回 null，由调用方标记，不向上抛 —— 文档是增强能力。
     */
    private ResolvedDocument extract(MessageAttachmentEntity attachment,
                                     Long userId, String traceId) {
        if (attachment.getDocText() != null && !attachment.getDocText().isBlank()) {
            // 缓存命中：原始长度优先取 doc_chars（缓存有硬上限，缓存正文可能已被裁过）
            int original = attachment.getDocChars() != null
                    ? attachment.getDocChars() : attachment.getDocText().length();
            return new ResolvedDocument(attachment, attachment.getDocText(), original, false);
        }
        try {
            // 复用基础 B 的可见性校验：并发下文件可能刚被删除
            FileEntity file = fileService.findVisible(attachment.getFileId(), userId);
            if (file == null) {
                log.warn("[document] 附件文件已不可见 fileId={} traceId={}",
                        attachment.getFileId(), traceId);
                return null;
            }
            byte[] bytes = ossObjectReader.read(file.getFileUrl());
            if (bytes == null || bytes.length == 0) {
                log.warn("[document] 文件内容为空 fileId={} traceId={}",
                        attachment.getFileId(), traceId);
                return null;
            }
            String ext = extensionOf(file.getFileName());
            String text = documentTextParser.parse(bytes, ext).text();
            if (text == null || text.isBlank()) {
                return null;
            }
            int originalChars = text.length();
            // 缓存完整正文（硬上限），供后续轮次复用
            String cached = originalChars <= MAX_CACHE_CHARS
                    ? text : text.substring(0, MAX_CACHE_CHARS);
            cacheText(attachment, cached, originalChars, traceId);
            // 注意返回 originalChars 而不是 cached.length()：
            // 提示语要对用户说「原文多少字」，用的是真实长度
            return new ResolvedDocument(attachment, cached, originalChars, false);
        } catch (RuntimeException ex) {
            log.warn("[document] 文档解析失败 fileId={} traceId={}",
                    attachment.getFileId(), traceId, ex);
            return null;
        }
    }

    /**
     * 按需求分配 token 预算（water-filling）。
     *
     * 规则：先按「人均份额」发，需求小于份额的按实际需求拿走并退出竞争，
     * 剩余额度重新平分给还需要的那几份，循环直到所有人要么拿满、要么份额耗尽。
     *
     * 这样既保证每份都有内容（不会出现「传了 3 份只有第 1 份生效」），
     * 又不会让小文档占着配额不用。
     */
    int[] allocate(List<ResolvedDocument> docs, int budgetTokens) {
        int n = docs.size();
        int[] demand = new int[n];
        for (int i = 0; i < n; i++) {
            demand[i] = TokenEstimator.estimate(docs.get(i).fullText);
        }

        long total = 0;
        for (int d : demand) {
            total += d;
        }
        if (total <= budgetTokens) {
            return demand;   // 装得下：原样注入，零浪费
        }

        int[] alloc = new int[n];
        boolean[] fixed = new boolean[n];
        int remaining = budgetTokens;
        int active = n;

        while (active > 0) {
            int share = remaining / active;
            boolean settledAny = false;
            for (int i = 0; i < n; i++) {
                if (fixed[i]) {
                    continue;
                }
                if (demand[i] <= share) {
                    alloc[i] = demand[i];
                    fixed[i] = true;
                    remaining -= demand[i];
                    active--;
                    settledAny = true;
                }
            }
            if (!settledAny) {
                // 剩下的人都还需要比份额多的量：平均分掉，结束
                for (int i = 0; i < n; i++) {
                    if (!fixed[i]) {
                        alloc[i] = share;
                    }
                }
                break;
            }
        }
        return alloc;
    }

    /** token → 字符。与 TokenEstimator 的系数互逆（tokens = chars / 0.9 × 1.5） */
    static int charsForTokens(int tokens) {
        if (tokens <= 0) {
            return 0;
        }
        return Math.max(MIN_INJECT_CHARS, (int) Math.floor(tokens * 0.9 / 1.5));
    }

    private static String extensionOf(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            return "";
        }
        return fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase();
    }

    private void cacheText(MessageAttachmentEntity attachment, String text,
                           int originalChars, String traceId) {
        try {
            MessageAttachmentEntity patch = new MessageAttachmentEntity();
            patch.setId(attachment.getId());
            patch.setDocText(text);
            patch.setDocChars(originalChars);
            attachmentMapper.updateById(patch);
            // 回填到实体，本方法后续的 persist 不会覆盖成 null
            attachment.setDocText(text);
            attachment.setDocChars(originalChars);
        } catch (RuntimeException ex) {
            log.warn("[document] 回填正文缓存失败 attachmentId={} traceId={}",
                    attachment.getId(), traceId, ex);
        }
    }

    /** 标记该份没有可提取文本（扫描件/空文档） */
    private void markEmpty(MessageAttachmentEntity attachment, String traceId) {
        try {
            MessageAttachmentEntity patch = new MessageAttachmentEntity();
            patch.setId(attachment.getId());
            patch.setDocChars(0);
            attachmentMapper.updateById(patch);
        } catch (RuntimeException ex) {
            log.warn("[document] 标记空文档失败 attachmentId={} traceId={}",
                    attachment.getId(), traceId, ex);
        }
    }

    /** 记录本轮是否截断（展示用，按轮更新） */
    private void persist(ResolvedDocument doc, String injected, boolean truncated, String traceId) {
        if (!truncated) {
            return;   // 未截断时缓存里已是完整正文，不必再写
        }
        try {
            MessageAttachmentEntity patch = new MessageAttachmentEntity();
            patch.setId(doc.attachment.getId());
            patch.setDocTruncated(true);
            attachmentMapper.updateById(patch);
        } catch (RuntimeException ex) {
            log.warn("[document] 回填截断标记失败 attachmentId={} traceId={}",
                    doc.attachment.getId(), traceId, ex);
        }
    }

    /**
     * 解析结果。
     *
     * {@code fullText} 是可用于注入的正文（受缓存硬上限约束），
     * {@code originalChars} 是**真实提取长度**——两者不同，提示语必须用后者，
     * 否则用户看到的「原文 60000 字」会是缓存上限而不是真实页数换算。
     */
    private record ResolvedDocument(MessageAttachmentEntity attachment,
                                    String fullText, int originalChars, boolean empty) {
    }
}
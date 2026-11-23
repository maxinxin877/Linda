package com.minicoze.server.conversation.service.impl;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.minicoze.server.common.storage.OssObjectReader;
import com.minicoze.server.conversation.entity.MessageAttachmentEntity;
import com.minicoze.server.conversation.mapper.MessageAttachmentMapper;
import com.minicoze.server.conversation.service.AttachmentVisionService;
import com.minicoze.server.conversation.service.VisionContext;
import com.minicoze.server.conversation.service.VisionService;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.service.FileService;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;

/**
 * 视觉描述的默认实现。
 *
 * 取舍说明（都是踩过或预见到的坑）：
 * - 逐张串行调用，不做并发：单轮最多 3 张，串行总耗时可控；
 *   并发会同时开多条到视觉厂商的连接，收益不抵复杂度。
 * - 单张失败只标记该张：一张坏图不该让其余图片也失去描述。
 * - 描述写回 message_attachment（vision_summary / vision_failed）：
 *   历史消息渲染可以直接复用，不必每次重算，也不用二次计费。
 * - 回填失败（数据库异常）只记日志：描述已经拿到，本轮对话照常继续。
 */
@Component
public class AttachmentVisionServiceImpl implements AttachmentVisionService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentVisionServiceImpl.class);

    /** 单轮最多描述几张图。与 ChatRequestDTO 的附件上限（3）对齐 */
    private static final int MAX_IMAGES = 3;

    /** message_attachment.kind 的图片取值，与 ChatServiceImpl 的约定一致 */
    private static final String KIND_IMAGE = "IMAGE";

    private final MessageAttachmentMapper attachmentMapper;
    private final FileService fileService;
    private final OssObjectReader ossObjectReader;
    private final ModelGatewayService modelGatewayService;
    private final VisionService visionService;

    public AttachmentVisionServiceImpl(MessageAttachmentMapper attachmentMapper,
                                       FileService fileService,
                                       OssObjectReader ossObjectReader,
                                       ModelGatewayService modelGatewayService,
                                       VisionService visionService) {
        this.attachmentMapper = attachmentMapper;
        this.fileService = fileService;
        this.ossObjectReader = ossObjectReader;
        this.modelGatewayService = modelGatewayService;
        this.visionService = visionService;
    }

    @Override
    public String describeImages(Long userMessageId, Long visionConfigId, Long userId, String traceId) {
        return describeImages(userMessageId, visionConfigId, userId, traceId, null, null);
    }

    @Override
    public int countImages(Long userMessageId) {
        if (userMessageId == null) {
            return 0;
        }
        return imageAttachments(userMessageId).size();
    }

    @Override
    public String describeImages(Long userMessageId, Long visionConfigId, Long userId, String traceId,
                                 String question, Integer imageIndex) {
        if (userMessageId == null || visionConfigId == null) {
            // 未绑定视觉模型是正常配置，不值得告警
            return "";
        }

        List<MessageAttachmentEntity> images = imageAttachments(userMessageId);
        if (imageIndex != null) {
            // 模型可能给出越界索引：静默回落到「全部」比报错更好，
            // 它只是想要一张图，不该因此整轮失败
            if (imageIndex >= 1 && imageIndex <= images.size()) {
                images = List.of(images.get(imageIndex - 1));
            }
        }
        if (images.isEmpty()) {
            return "";
        }

        VisionContext context = resolveContext(visionConfigId, traceId);
        if (context == null) {
            return "";
        }

        StringBuilder described = new StringBuilder();
        int succeeded = 0;
        for (int i = 0; i < images.size(); i++) {
            MessageAttachmentEntity attachment = images.get(i);
            String text = describeOne(context, attachment, userId, traceId, question);
            if (text == null || text.isBlank()) {
                markFailed(attachment, traceId);
                continue;
            }
            succeeded++;
            described.append("\n[图片 ").append(i + 1).append(" 的内容]\n").append(text.trim());
            markSucceeded(attachment, text, traceId);
        }

        if (succeeded == 0) {
            return "";
        }
        log.info("[vision] 图片理解完成 张数={} traceId={}", succeeded, traceId);

        // 两条调用路径的返回形状不同：
        // - 带问题（工具调用）：模型要的是答案，直接给正文，不要再包一层
        //   「以下是图片转述」，否则它会把导语当成结果的一部分复述出来
        // - 不带问题（预注入）：需要上下文说明这段文字从哪来
        if (question != null && !question.isBlank()) {
            return described.toString().trim();
        }
        return "\n\n以下是用户本轮上传图片的内容转述（共 " + succeeded + " 张），"
                + "请结合图片内容理解用户意图：" + described;
    }

    /** 取本轮消息里的图片附件；文档附件不走视觉（由文本提取链路处理）。 */
    private List<MessageAttachmentEntity> imageAttachments(Long userMessageId) {
        List<MessageAttachmentEntity> rows = attachmentMapper.selectByMessageId(userMessageId);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<MessageAttachmentEntity> images = new ArrayList<>(rows.size());
        for (MessageAttachmentEntity row : rows) {
            if (KIND_IMAGE.equals(row.getKind()) && row.getFileId() != null) {
                images.add(row);
                if (images.size() >= MAX_IMAGES) {
                    break;
                }
            }
        }
        return images;
    }

    /**
     * 按 Agent 绑定的视觉模型取凭据并构造上下文。
     *
     * 取不到就返回 null（= 本轮不做视觉理解）。这里刻意不上抛：
     * 视觉模型被停用/删除后，配了它的 Agent 不该连纯文本对话都发不出去。
     */
    private VisionContext resolveContext(Long visionConfigId, String traceId) {
        try {
            ModelCredentialsVO credentials = modelGatewayService.credentials(visionConfigId);
            if (credentials == null) {
                log.warn("[vision] 视觉模型配置不存在或已停用 visionConfigId={} traceId={}",
                        visionConfigId, traceId);
                return null;
            }
            VisionContext context = new VisionContext(
                    credentials.baseUrl(), credentials.apiKey(),
                    credentials.modelName(), credentials.protocol());
            if (!visionService.available(context)) {
                log.warn("[vision] 视觉模型凭据不完整，跳过图片理解 visionConfigId={} traceId={}",
                        visionConfigId, traceId);
                return null;
            }
            return context;
        } catch (RuntimeException ex) {
            log.warn("[vision] 取视觉模型凭据失败，本轮降级为纯文本 traceId={} visionConfigId={}",
                    traceId, visionConfigId, ex);
            return null;
        }
    }

    /** 读一张图并交给视觉模型；任何异常都返回 null 由调用方标记失败。 */
    private String describeOne(VisionContext context, MessageAttachmentEntity attachment,
                               Long userId, String traceId, String question) {
        try {
            // 复用基础 B 的可见性校验：并发下用户可能刚把文件删了，
            // 这里再挡一次，避免拿着旧 id 去 OSS 取到别人的对象。
            FileEntity file = fileService.findVisible(attachment.getFileId(), userId);
            if (file == null) {
                log.warn("[vision] 附件文件已不可见 fileId={} traceId={}",
                        attachment.getFileId(), traceId);
                return null;
            }
            byte[] bytes = ossObjectReader.read(file.getFileUrl());
            if (bytes == null || bytes.length == 0) {
                log.warn("[vision] 图片内容为空 fileId={} traceId={}",
                        attachment.getFileId(), traceId);
                return null;
            }
            return visionService.describe(context, bytes, file.getMimeType(), traceId, question);
        } catch (RuntimeException ex) {
            log.warn("[vision] 单张图片理解失败 fileId={} traceId={}",
                    attachment.getFileId(), traceId, ex);
            return null;
        }
    }

    /** 回填描述。写库失败不影响本轮：描述已经拼进上下文了。 */
    private void markSucceeded(MessageAttachmentEntity attachment, String text, String traceId) {
        updateQuietly(attachment, text, false, traceId);
    }

    private void markFailed(MessageAttachmentEntity attachment, String traceId) {
        updateQuietly(attachment, null, true, traceId);
    }

    private void updateQuietly(MessageAttachmentEntity attachment, String summary,
                               boolean failed, String traceId) {
        try {
            MessageAttachmentEntity patch = new MessageAttachmentEntity();
            patch.setId(attachment.getId());
            patch.setVisionSummary(summary);
            patch.setVisionFailed(failed);
            attachmentMapper.updateById(patch);
        } catch (RuntimeException ex) {
            log.warn("[vision] 回填视觉描述失败 attachmentId={} traceId={}",
                    attachment.getId(), traceId, ex);
        }
    }
}
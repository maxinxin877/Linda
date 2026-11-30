package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.chunk.ChunkConfig;
import com.minicoze.server.knowledge.chunk.ChunkConfigResolver;
import com.minicoze.server.knowledge.chunk.ChunkResult;
import com.minicoze.server.knowledge.chunk.DocumentChunker;
import com.minicoze.server.knowledge.dto.ChunkConfigDTO;
import com.minicoze.server.knowledge.dto.ChunkPreviewDTO;
import com.minicoze.server.knowledge.dto.ParseConfigDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.parser.DocumentCleaner;
import com.minicoze.server.knowledge.parser.ParseConfig;
import com.minicoze.server.knowledge.parser.ParsedDocument;
import com.minicoze.server.knowledge.parser.ParserRegistry;
import com.minicoze.server.knowledge.service.ChunkPreviewService;
import com.minicoze.server.knowledge.service.ParseConfigResolver;
import com.minicoze.server.knowledge.vo.ChunkPreviewVO;
import com.minicoze.server.knowledge.vo.ChunkPreviewVO.PreviewChunk;
import com.minicoze.server.security.CurrentUserHolder;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 切分预览（D2′）：只读、不落库。
 *
 * <p>链路 = 拉文件 → 解析 → 清洗 → 切分，与索引 Job（{@code DocumentIndexJob}）
 * 前段完全同款调用，保证「预览切出的块」与「真重切落库的块」是同一条流水线；
 * 配置快照链复用 {@link ChunkConfigResolver#resolveForReparse} /
 * {@link ParseConfigResolver#resolveForReparse}，不传配置 = 沿用文档当前快照。
 *
 * <p>差异点（相对 reparse）：预览**不做**状态校验与配置写快照 —— 预览在
 * FAILED/UPLOADED 文档上同样可跑（看按现状切出来是什么样）；预览不改变文档状态。
 *
 * <p>大文件保护：复用 {@link FileFetcher} 的 20MB 上限；响应侧 limit 截断，
 * 默认 200 块，超出给 {@code truncated=true}。
 */
@Service
public class ChunkPreviewServiceImpl implements ChunkPreviewService {

    private static final Logger log = LoggerFactory.getLogger(ChunkPreviewServiceImpl.class);
    /** 预览返回块数默认上限 */
    private static final int DEFAULT_LIMIT = 200;
    /** 预览块正文展示截断：够看内容形态，不传全量正文 */
    private static final int CONTENT_PREVIEW_CHARS = 500;

    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final FileFetcher fileFetcher;
    private final ParserRegistry parserRegistry;
    private final DocumentCleaner cleaner;
    private final DocumentChunker chunker;
    private final ChunkConfigResolver chunkConfigResolver;
    private final ParseConfigResolver parseConfigResolver;

    public ChunkPreviewServiceImpl(KnowledgeDocumentMapper documentMapper,
                                   KnowledgeBaseMapper knowledgeBaseMapper,
                                   FileFetcher fileFetcher,
                                   ParserRegistry parserRegistry,
                                   DocumentCleaner cleaner,
                                   DocumentChunker chunker,
                                   ChunkConfigResolver chunkConfigResolver,
                                   ParseConfigResolver parseConfigResolver) {
        this.documentMapper = documentMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.fileFetcher = fileFetcher;
        this.parserRegistry = parserRegistry;
        this.cleaner = cleaner;
        this.chunker = chunker;
        this.chunkConfigResolver = chunkConfigResolver;
        this.parseConfigResolver = parseConfigResolver;
    }

    @Override
    public ChunkPreviewVO preview(Long kbId, Long docId, ChunkPreviewDTO dto) {
        KnowledgeDocumentEntity doc = requireVisibleDocument(docId, kbId);

        long start = System.currentTimeMillis();
        byte[] bytes = fileFetcher.fetch(doc.getFileUrl());

        KnowledgeBaseEntity kb = knowledgeBaseMapper.selectById(doc.getKbId());
        ChunkConfigDTO chunkConfigDto = dto == null ? null : dto.chunkConfig();
        ParseConfigDTO parseConfigDto = dto == null ? null : dto.parseConfig();

        // 快照链与 reparse 同款：请求 → 文档快照 → 库级 → 全局/全关
        ChunkConfig chunkConfig = chunkConfigResolver.resolveForReparse(
                parseChunkConfig(chunkConfigDto), doc.getChunkConfig(),
                kb == null ? null : kb.getChunkConfig());
        ParseConfig parseConfig = parseConfigResolver.resolveForReparse(
                toParseConfig(parseConfigDto), doc.getParseConfig(),
                kb == null ? null : kb.getParseConfig());

        // 🔴 先解析出配置再 parse：云端识别开关是「解析时」的许可，预览必须与索引同一口径
        // 预览要秒回：禁止 MinerU 整篇解析（索引/重建仍允许）
        ParsedDocument parsed = parserRegistry.parse(bytes, doc.getFileType(), parseConfig, false);
        ParsedDocument effective = parsed.withBlocks(cleaner.clean(parsed.blocks(), parseConfig));
        int limit = resolveLimit(dto == null ? null : dto.limit());

        List<List<String>> sink = new ArrayList<>();
        List<ChunkResult> chunks = chunker.chunk(effective, chunkConfig, sink);

        int totalChars = (int) Math.min(effective.toPlainText().length(), Integer.MAX_VALUE);
        int totalChunks = chunks.size();
        List<PreviewChunk> items = new ArrayList<>();
        for (int i = 0; i < chunks.size() && items.size() < limit; i++) {
            ChunkResult chunk = chunks.get(i);
            String content = chunk.content();
            items.add(new PreviewChunk(
                    i + 1,
                    content.length() > CONTENT_PREVIEW_CHARS ? content.substring(0, CONTENT_PREVIEW_CHARS) : content,
                    content.length(),
                    chunk.pageStart(),
                    chunk.pageEnd(),
                    sink.get(i)));
        }
        log.info("[knowledge] 切分预览 docId={} kbId={} strategy={} totalChunks={} limit={} costMs={}",
                docId, kbId, chunkConfig.strategy(), totalChunks, limit,
                System.currentTimeMillis() - start);
        return new ChunkPreviewVO(totalChunks, totalChars, totalChunks > limit, items);
    }

    private int resolveLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > 1000) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "limit 必须为 1..1000");
        }
        return limit;
    }

    /**
     * 归属口径与 {@code DocumentServiceImpl.requireVisibleDocument} 一致：
     * 他人库的文档与「文档不存在」同码（40400）。内部服务通道豁免归属过滤。
     * 额外做 kbId 交叉校验：路径上的 kbId 与文档实际所属库不一致按不存在处理。
     */
    private KnowledgeDocumentEntity requireVisibleDocument(Long docId, Long kbId) {
        KnowledgeDocumentEntity doc = documentMapper.selectById(docId);
        if (doc == null || doc.getDeletedAt() != null || !kbId.equals(doc.getKbId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
        }
        if (!InternalCaller.isInternalService()) {
            Long owner = CurrentUserHolder.requireUserId();
            KnowledgeBaseEntity kb = knowledgeBaseMapper.selectById(doc.getKbId());
            if (kb == null || kb.getDeletedAt() != null || !owner.equals(kb.getCreatedBy())) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "文档不存在");
            }
        }
        return doc;
    }

    /** 请求切分配置：全空 = 不指定，走快照链（与 DocumentServiceImpl.parseChunkConfig 同口径） */
    private ChunkConfig parseChunkConfig(ChunkConfigDTO config) {
        if (config == null) {
            return null;
        }
        boolean allBlank = config.strategy() == null
                && config.chunkSize() == null
                && config.overlap() == null
                && config.boundary() == null;
        if (allBlank) {
            return null;
        }
        return ChunkConfig.resolve(config.strategy(), config.chunkSize(), config.overlap(),
                config.boundary());
    }

    /** 请求解析配置：全空 = 不指定，走快照链（与 DocumentServiceImpl.toParseConfig 同口径） */
    private ParseConfig toParseConfig(ParseConfigDTO config) {
        if (config == null) {
            return null;
        }
        boolean allBlank = config.removeHeaderFooter() == null
                && config.removePageNumbers() == null
                && config.removeDuplicateBlocks() == null
                && config.tableDualVersion() == null
                && config.contextEnhancement() == null
                && config.cloudOcr() == null
                && config.cloudVlm() == null
                && config.vlmModelConfigId() == null;
        if (allBlank) {
            return null;
        }
        return new ParseConfig(
                Boolean.TRUE.equals(config.removeHeaderFooter()),
                Boolean.TRUE.equals(config.removePageNumbers()),
                Boolean.TRUE.equals(config.removeDuplicateBlocks()),
                Boolean.TRUE.equals(config.tableDualVersion()),
                Boolean.TRUE.equals(config.contextEnhancement()),
                Boolean.TRUE.equals(config.cloudOcr()),
                Boolean.TRUE.equals(config.cloudVlm()), config.vlmModelConfigId());
    }
}

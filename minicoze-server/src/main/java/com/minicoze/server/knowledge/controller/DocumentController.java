package com.minicoze.server.knowledge.controller;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.knowledge.dto.ChunkEnabledDTO;
import com.minicoze.server.knowledge.dto.ChunkPreviewDTO;
import com.minicoze.server.knowledge.dto.CreateChunkDTO;
import com.minicoze.server.knowledge.dto.BatchDocDTO;
import com.minicoze.server.knowledge.dto.RegisterDocDTO;
import com.minicoze.server.knowledge.dto.ReparseDocDTO;
import com.minicoze.server.knowledge.dto.UpdateChunkDTO;
import com.minicoze.server.knowledge.service.ChunkPreviewService;
import com.minicoze.server.knowledge.service.ChunkService;
import com.minicoze.server.knowledge.service.ChunkWriteService;
import com.minicoze.server.knowledge.service.DocumentService;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.knowledge.vo.ChunkPreviewVO;
import com.minicoze.server.knowledge.vo.ChunkVO;
import com.minicoze.server.knowledge.vo.ChunkPositionVO;
import com.minicoze.server.knowledge.vo.BatchResultVO;
import com.minicoze.server.knowledge.vo.DocImpactVO;
import com.minicoze.server.knowledge.vo.DocVO;
import com.minicoze.server.knowledge.vo.IndexStatusVO;
import com.minicoze.server.knowledge.vo.PageVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 文档登记与管理（review/11 §2.6–2.10、2.16）。
 *
 * <p>类上不写 @RequestMapping：本组接口跨两个前缀（/knowledge-bases/{kbId}/documents 与 /documents/{docId}），
 * 逐方法写全路径更清晰。
 */
@Tag(name = "知识库-文档管理")
@RestController
public class DocumentController {

    private final DocumentService documentService;
    private final ChunkService chunkService;
    private final ChunkWriteService chunkWriteService;
    private final ChunkPreviewService chunkPreviewService;

    public DocumentController(DocumentService documentService,
                               ChunkService chunkService,
                               ChunkWriteService chunkWriteService,
                               ChunkPreviewService chunkPreviewService) {
        this.documentService = documentService;
        this.chunkService = chunkService;
        this.chunkWriteService = chunkWriteService;
        this.chunkPreviewService = chunkPreviewService;
    }

    @Operation(summary = "2.6 登记文档并投递异步索引 Job（同库同 file_hash 幂等返回原 docId）")
    @PostMapping("/knowledge-bases/{kbId}/documents")
    public Result<DocVO> register(@PathVariable String kbId, @Valid @RequestBody RegisterDocDTO dto) {
        var result = documentService.register(Ids.parse(kbId, "kbId"), dto);
        if (result.duplicated()) {
            // 同库同 file_hash 重复：HTTP 200 + code=44005，data 携带原 docId
            return new Result<>(ErrorCode.DOCUMENT_DUPLICATED.getCode(),
                    ErrorCode.DOCUMENT_DUPLICATED.getMessage(), result.doc());
        }
        return Result.success(result.doc());
    }

    @Operation(summary = "2.7 文档分页列表")
    @GetMapping("/knowledge-bases/{kbId}/documents")
    public Result<PageVO<DocVO>> list(@PathVariable String kbId,
                                      @RequestParam(required = false) Integer page,
                                      @RequestParam(required = false) Integer pageSize,
                                      @RequestParam(required = false) String status,
                                      @RequestParam(required = false) String keyword) {
        return Result.success(documentService.list(Ids.parse(kbId, "kbId"),
                page == null ? 1 : page, pageSize == null ? 20 : pageSize, status, keyword));
    }

    @Operation(summary = "2.8 索引状态（前端轮询 READY/FAILED）")
    @GetMapping("/documents/{docId}/index-status")
    public Result<IndexStatusVO> indexStatus(@PathVariable String docId) {
        return Result.success(documentService.indexStatus(Ids.parse(docId, "docId")));
    }

    @Operation(summary = "2.10 删除文档（软删 + 清向量）")
    @DeleteMapping("/documents/{docId}")
    public Result<Void> delete(@PathVariable String docId) {
        documentService.delete(Ids.parse(docId, "docId"));
        return Result.success(null);
    }

    @Operation(summary = "2.10 删除影响预览（只读）",
            description = "返回该文档删除时会连带清理的切片数/向量数，以及仍启用该库绑定的 Agent 数。")
    @GetMapping("/documents/{docId}/impact")
    public Result<DocImpactVO> impact(@PathVariable String docId) {
        return Result.success(documentService.impact(Ids.parse(docId, "docId")));
    }

    @Operation(summary = "2.11 批量删除文档",
            description = "逐条独立处理，单条失败不影响其余；所有 docId 必须属于该知识库，"
                    + "混入他人文档整体返回 40400。单次最多 50 个。")
    @PostMapping("/knowledge-bases/{kbId}/documents/batch-delete")
    public Result<BatchResultVO> batchDelete(@PathVariable String kbId,
                                             @Valid @RequestBody BatchDocDTO dto) {
        return Result.success(documentService.batchDelete(
                Ids.parse(kbId, "kbId"), dto.documentIds()));
    }

    @Operation(summary = "2.11 批量重新解析",
            description = "逐条独立处理，单条失败不影响其余；FAILED 与 READY 文档均可重建"
                    + "（批量入口即视为已确认覆盖手工编辑）。PARSING/CHUNKING/EMBEDDING 该条返回 44002。"
                    + "所有 docId 必须属于该知识库，混入他人文档整体返回 40400。")
    @PostMapping("/knowledge-bases/{kbId}/documents/batch-reparse")
    public Result<BatchResultVO> batchReparse(@PathVariable String kbId,
                                               @Valid @RequestBody BatchDocDTO dto) {
        boolean confirm = Boolean.TRUE.equals(dto.confirmOverwrite());
        return Result.success(documentService.batchReparse(
                Ids.parse(kbId, "kbId"), dto.documentIds(), confirm, dto.chunkConfig(), dto.parseConfig()));
    }

    @Operation(summary = "2.10 切片只读分页（支持 keyword / enabled 服务端过滤）")
    @GetMapping("/documents/{docId}/chunks")
    public Result<PageVO<ChunkVO>> chunks(@PathVariable String docId,
                                          @RequestParam(required = false) Integer page,
                                          @RequestParam(required = false) Integer pageSize,
                                          @RequestParam(required = false) String keyword,
                                          @RequestParam(required = false) Boolean enabled) {
        return Result.success(chunkService.listByDocument(Ids.parse(docId, "docId"),
                page == null ? 1 : page, pageSize == null ? 20 : pageSize, keyword, enabled));
    }

    @Operation(summary = "定位切片在未筛选文档列表中的页码")
    @GetMapping("/documents/{docId}/chunks/{chunkId}/position")
    public Result<ChunkPositionVO> chunkPosition(@PathVariable String docId,
                                                  @PathVariable String chunkId,
                                                  @RequestParam(required = false) Integer pageSize) {
        return Result.success(chunkService.position(Ids.parse(docId, "docId"),
                Ids.parse(chunkId, "chunkId"), pageSize == null ? 20 : pageSize));
    }

    @Operation(summary = "2.16 重新解析（FAILED 可直接调；READY 需 confirmOverwrite=true）",
            description = "FAILED 文档直接重建；READY 文档会覆盖手工编辑过的切片，"
                    + "必须带 confirmOverwrite=true，否则返回 44002。PARSING/CHUNKING/EMBEDDING 拒绝。")
    @PostMapping("/documents/{docId}/reparse")
    public Result<IndexStatusVO> reparse(@PathVariable String docId,
                                          @RequestBody(required = false) ReparseDocDTO dto) {
        boolean confirm = dto != null && Boolean.TRUE.equals(dto.confirmOverwrite());
        return Result.success(documentService.reparse(Ids.parse(docId, "docId"), confirm,
                dto == null ? null : dto.chunkConfig(),
                dto == null ? null : dto.parseConfig()));
    }

    @Operation(summary = "切分预览（D2′，只读不落库）",
            description = "跑一遍「拉文件 → 解析 → 清洗 → 切分」，预览该文档在给定配置下会切出什么。"
                    + "配置快照链与 reparse 同语义：不传配置 = 沿用文档当前快照。"
                    + "limit 默认 200（1..1000），超出 truncated=true。")
    @PostMapping("/knowledge-bases/{kbId}/documents/{docId}/chunk-preview")
    public Result<ChunkPreviewVO> chunkPreview(@PathVariable String kbId,
                                                @PathVariable String docId,
                                                @RequestBody(required = false) ChunkPreviewDTO dto) {
        return Result.success(chunkPreviewService.preview(
                Ids.parse(kbId, "kbId"), Ids.parse(docId, "docId"), dto));
    }

    // ===== 切片写接口 =====

    @Operation(summary = "2.17 新增切片（追加到文档末尾，同步写入向量）")
    @PostMapping("/documents/{docId}/chunks")
    public Result<ChunkVO> createChunk(@PathVariable String docId,
                                        @Valid @RequestBody CreateChunkDTO dto) {
        return Result.success(chunkWriteService.create(Ids.parse(docId, "docId"), dto));
    }

    @Operation(summary = "2.18 编辑切片内容（自动重算向量）")
    @PutMapping("/documents/chunks/{chunkId}")
    public Result<ChunkVO> updateChunk(@PathVariable String chunkId,
                                        @Valid @RequestBody UpdateChunkDTO dto) {
        return Result.success(chunkWriteService.update(Ids.parse(chunkId, "chunkId"), dto));
    }

    @Operation(summary = "2.19 删除切片（软删切片 + 物理删向量）")
    @DeleteMapping("/documents/chunks/{chunkId}")
    public Result<Void> deleteChunk(@PathVariable String chunkId) {
        chunkWriteService.delete(Ids.parse(chunkId, "chunkId"));
        return Result.success(null);
    }

    @Operation(summary = "2.20 启用/禁用切片（禁用后不参与检索召回）")
    @PatchMapping("/documents/chunks/{chunkId}/enabled")
    public Result<ChunkVO> setChunkEnabled(@PathVariable String chunkId,
                                            @Valid @RequestBody ChunkEnabledDTO dto) {
        return Result.success(chunkWriteService.setEnabled(
                Ids.parse(chunkId, "chunkId"), Boolean.TRUE.equals(dto.enabled())));
    }
}

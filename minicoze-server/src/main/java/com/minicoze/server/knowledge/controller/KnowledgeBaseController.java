package com.minicoze.server.knowledge.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.knowledge.dto.CreateKbDTO;
import com.minicoze.server.knowledge.dto.ReindexKbDTO;
import com.minicoze.server.knowledge.dto.UpdateKbDTO;
import com.minicoze.server.knowledge.dto.UpdateKbRetrieveConfigDTO;
import com.minicoze.server.knowledge.dto.UpdateKbStatusDTO;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.service.ReindexService;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.knowledge.vo.KbStatsVO;
import com.minicoze.server.knowledge.vo.KbVO;
import com.minicoze.server.knowledge.vo.PageVO;
import com.minicoze.server.knowledge.vo.ReindexResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 知识库 CRUD（review/11 §2.1–2.5）。路径不带 /api 前缀（context-path 已含）。 */
@Tag(name = "知识库-知识库管理")
@RestController
@RequestMapping("/knowledge-bases")
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;
    private final ReindexService reindexService;

    public KnowledgeBaseController(KnowledgeBaseService knowledgeBaseService,
                                   ReindexService reindexService) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.reindexService = reindexService;
    }

    @Operation(summary = "2.1 创建知识库（embeddingModelId 必填，向量维度 1..2000）")
    @PostMapping
    public Result<KbVO> create(@Valid @RequestBody CreateKbDTO dto) {
        return Result.success(knowledgeBaseService.create(dto));
    }

    @Operation(summary = "2.2 知识库分页列表（keyword 过滤库名，status 过滤状态，sort 排序）")
    @GetMapping
    public Result<PageVO<KbVO>> list(@RequestParam(required = false) Integer page,
                                     @RequestParam(required = false) Integer pageSize,
                                     @RequestParam(required = false) String keyword,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(required = false) String sort) {
        return Result.success(knowledgeBaseService.list(
                page == null ? 1 : page,
                pageSize == null ? 20 : pageSize,
                keyword, status, sort));
    }

    @Operation(summary = "2.3 知识库详情（不存在/已删/非 ACTIVE → 44001）")
    @GetMapping("/{kbId}")
    public Result<KbVO> get(@PathVariable String kbId) {
        return Result.success(knowledgeBaseService.get(Ids.parse(kbId, "kbId")));
    }

    @Operation(summary = "2.4 更新知识库（名称/描述/图标；改模型/维度 → 40000）")
    @PutMapping("/{kbId}")
    public Result<KbVO> update(@PathVariable String kbId, @Valid @RequestBody UpdateKbDTO dto) {
        return Result.success(knowledgeBaseService.update(Ids.parse(kbId, "kbId"), dto));
    }

    @Operation(summary = "更新库级检索配置（topK / 阈值）",
            description = "两个字段都可空：null = 清空该库的库级值，恢复继承全局默认"
                    + "（topK 5 / 阈值 0.35）。生效优先级：请求显式参数 > Agent 绑定行 > 库级 > 全局默认。"
                    + "越界 → 40000。")
    @PutMapping("/{kbId}/retrieve-config")
    public Result<KbVO> updateRetrieveConfig(@PathVariable String kbId,
                                              @Valid @RequestBody UpdateKbRetrieveConfigDTO dto) {
        return Result.success(
                knowledgeBaseService.updateRetrieveConfig(Ids.parse(kbId, "kbId"), dto));
    }

    @Operation(summary = "更新库级默认切片配置",
            description = "全空请求 = 清空库级默认，新登记文档恢复走全局默认档。"
                    + "生效优先级：新登记文档 = 请求配置 > 库级默认 > 全局默认；"
                    + "已登记文档 = reparse 请求配置 > 原快照 > 库级默认 > 全局默认。"
                    + "策略约束：default/markdown 固定 500/50，custom 才可配大小与边界。越界 → 40000。")
    @PutMapping("/{kbId}/chunk-config")
    public Result<KbVO> updateChunkConfig(@PathVariable String kbId,
                                           @RequestBody(required = false)
                                           com.minicoze.server.knowledge.dto.ChunkConfigDTO dto) {
        return Result.success(
                knowledgeBaseService.updateChunkConfig(Ids.parse(kbId, "kbId"), dto));
    }

    @Operation(summary = "更新库级解析配置",
            description = "全空请求 = 清空库级值，恢复「全关」（与上线前一致）。"
                    + "字段语义：removeHeaderFooter 仅 PDF 有效（只有 PDF 有页边界才判得出跨页重复），"
                    + "removePageNumbers 去纯数字/第N页行，removeDuplicateBlocks 去重复块，"
                    + "tableDualVersion 表格额外产出自然语言行描述供向量使用，"
                    + "contextEnhancement 向量前置文档名（default 档忽略）。"
                    + "生效优先级：新登记文档 = 请求配置 > 库级默认 > 全关；"
                    + "已登记文档 = reparse 请求配置 > 原快照 > 库级默认 > 全关。")
    @PutMapping("/{kbId}/parse-config")
    public Result<KbVO> updateParseConfig(@PathVariable String kbId,
                                           @RequestBody(required = false)
                                           com.minicoze.server.knowledge.dto.ParseConfigDTO dto) {
        return Result.success(
                knowledgeBaseService.updateParseConfig(Ids.parse(kbId, "kbId"), dto));
    }

    @Operation(summary = "2.7 知识库统计",
            description = "文档 5 态分布 + 切片/向量体量。totalDocs 是全部未软删文档数，"
                    + "与 KbVO.documentCount（只数 READY）口径不同。停用库也可查。")
    @GetMapping("/{kbId}/stats")
    public Result<KbStatsVO> stats(@PathVariable String kbId) {
        return Result.success(knowledgeBaseService.stats(Ids.parse(kbId, "kbId")));
    }

    @Operation(summary = "2.5 删除知识库（软删 + 级联清理文档/切片/向量/绑定）")
    @DeleteMapping("/{kbId}")
    public Result<Void> delete(@PathVariable String kbId) {
        knowledgeBaseService.delete(Ids.parse(kbId, "kbId"));
        return Result.success(null);
    }

    @Operation(summary = "2.6 启用/停用知识库",
            description = "停用只改 status，库内文档/切片/向量保留；"
                    + "运行时检索要求 status=ACTIVE，停用后该库不再被召回，重新启用即恢复。"
                    + "非法 status → 40000；幂等，重复设置同一状态不报错。")
    @PutMapping("/{kbId}/status")
    public Result<KbVO> updateStatus(@PathVariable String kbId,
                                      @Valid @RequestBody UpdateKbStatusDTO dto) {
        return Result.success(knowledgeBaseService.updateStatus(Ids.parse(kbId, "kbId"), dto));
    }

    @Operation(summary = "库级重建索引",
            description = "三个参数是三个互不干涉的维度："
                    + "force 只管向量（false = 只补缺向量/维度不符的切片，true = 先删该库全部向量再重建）；"
                    + "chunkConfig 只管切分（传了 = 按新策略重切，不传 = 不重切，沿用各文档自己的配置快照）；"
                    + "confirmOverwrite 只管手工切片（重切路径下 READY 文档必须显式传 true，"
                    + "否则逐条失败 44002）。逐文档独立处理，单个文档失败不影响其它文档。"
                    + "他人库 → 44001。")
    @PostMapping("/{kbId}/reindex")
    public Result<ReindexResultVO> reindex(@PathVariable String kbId,
                                            @RequestBody(required = false) ReindexKbDTO dto) {
        ReindexKbDTO request = dto == null ? new ReindexKbDTO(null, null, null) : dto;
        return Result.success(reindexService.reindex(
                Ids.parse(kbId, "kbId"),
                Boolean.TRUE.equals(request.force()),
                request.chunkConfig(),
                Boolean.TRUE.equals(request.confirmOverwrite())));
    }
}
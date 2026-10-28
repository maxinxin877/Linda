package com.minicoze.server.knowledge.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.knowledge.dto.CreateKbDTO;
import com.minicoze.server.knowledge.dto.UpdateKbDTO;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.knowledge.vo.KbVO;
import com.minicoze.server.knowledge.vo.PageVO;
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

    public KnowledgeBaseController(KnowledgeBaseService knowledgeBaseService) {
        this.knowledgeBaseService = knowledgeBaseService;
    }

    @Operation(summary = "2.1 创建知识库（embeddingModelId 必填，向量维度 1..2000）")
    @PostMapping
    public Result<KbVO> create(@Valid @RequestBody CreateKbDTO dto) {
        return Result.success(knowledgeBaseService.create(dto));
    }

    @Operation(summary = "2.2 知识库分页列表（keyword 过滤库名）")
    @GetMapping
    public Result<PageVO<KbVO>> list(@RequestParam(required = false) Integer page,
                                     @RequestParam(required = false) Integer pageSize,
                                     @RequestParam(required = false) String keyword) {
        return Result.success(knowledgeBaseService.list(
                page == null ? 1 : page, pageSize == null ? 20 : pageSize, keyword));
    }

    @Operation(summary = "2.3 知识库详情（不存在/已删/非 ACTIVE → 44001）")
    @GetMapping("/{kbId}")
    public Result<KbVO> get(@PathVariable String kbId) {
        return Result.success(knowledgeBaseService.get(Ids.parse(kbId, "kbId")));
    }

    @Operation(summary = "2.4 更新知识库（仅名称/描述；改模型/维度 → 40000）")
    @PutMapping("/{kbId}")
    public Result<KbVO> update(@PathVariable String kbId, @Valid @RequestBody UpdateKbDTO dto) {
        return Result.success(knowledgeBaseService.update(Ids.parse(kbId, "kbId"), dto));
    }

    @Operation(summary = "2.5 删除知识库（软删 + 级联清理文档/切片/向量/绑定）")
    @DeleteMapping("/{kbId}")
    public Result<Void> delete(@PathVariable String kbId) {
        knowledgeBaseService.delete(Ids.parse(kbId, "kbId"));
        return Result.success(null);
    }
}
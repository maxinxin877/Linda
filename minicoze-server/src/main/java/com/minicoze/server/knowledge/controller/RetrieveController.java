package com.minicoze.server.knowledge.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.knowledge.dto.RetrieveDTO;
import com.minicoze.server.knowledge.dto.RetrieveTestDTO;
import com.minicoze.server.knowledge.service.RetrieverService;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.knowledge.vo.RetrieveResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 检索（review/11 §2.11 / §2.12）。
 *
 * <p>🔑 2.12 走内部通道：只接受 X-Service-Token（由 InternalAuthFilter 校验），
 * 不接受外部 JWT；2.11 是前端测试页，走对外 JWT 通道。
 */
@Tag(name = "知识库-检索")
@RestController
public class RetrieveController {

    private final RetrieverService retrieverService;

    public RetrieveController(RetrieverService retrieverService) {
        this.retrieverService = retrieverService;
    }

    @Operation(summary = "2.11 检索测试（仅本库，无 agent/绑定）")
    @PostMapping("/knowledge-bases/{kbId}/retrieve-test")
    public Result<RetrieveResultVO> retrieveTest(@PathVariable String kbId,
                                                 @Valid @RequestBody RetrieveTestDTO dto) {
        return Result.success(retrieverService.retrieveTest(Ids.parse(kbId, "kbId"), dto));
    }

    @Operation(summary = "2.12 通用检索（内部通道，X-Service-Token 鉴权）")
    @PostMapping("/internal/knowledge/retrieve")
    public Result<RetrieveResultVO> retrieve(@Valid @RequestBody RetrieveDTO dto) {
        return Result.success(retrieverService.retrieve(dto));
    }
}
package com.minicoze.server.knowledge.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.knowledge.service.EmbeddingProbeService;
import com.minicoze.server.knowledge.vo.EmbeddingProbeVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 2.17 Embedding 探活（前端建库页前置提示）。 */
@Tag(name = "知识库-模型探活")
@RestController
@RequestMapping("/embeddings")
public class EmbeddingController {

    private final EmbeddingProbeService embeddingProbeService;

    public EmbeddingController(EmbeddingProbeService embeddingProbeService) {
        this.embeddingProbeService = embeddingProbeService;
    }

    @Operation(summary = "2.17 Embedding 探活（不可达仍 code=0，reachable=false）")
    @GetMapping("/models")
    public Result<EmbeddingProbeVO> models() {
        return Result.success(embeddingProbeService.probe());
    }
}
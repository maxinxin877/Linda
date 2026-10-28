package com.minicoze.server.knowledge.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.knowledge.dto.BindingItemDTO;
import com.minicoze.server.knowledge.dto.BindingReplaceDTO;
import com.minicoze.server.knowledge.service.BindingService;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.knowledge.vo.BindingSaveVO;
import com.minicoze.server.knowledge.vo.BindingVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent 挂库（review/11 §2.13–2.15、review/14 §3）。
 * 一期无版本体系：没有 agentVersionId / version 参数，保存即生效。
 */
@Tag(name = "知识库-Agent挂库")
@RestController
@RequestMapping("/agents/{agentId}/knowledge-bases")
public class AgentKnowledgeController {

    private final BindingService bindingService;

    public AgentKnowledgeController(BindingService bindingService) {
        this.bindingService = bindingService;
    }

    @Operation(summary = "2.13 全量覆盖挂库（空 items = 全清；幂等成功）")
    @PutMapping
    public Result<BindingSaveVO> replaceAll(@PathVariable Long agentId,
                                             @Valid @RequestBody BindingReplaceDTO dto) {
        return Result.success(bindingService.replaceAll(agentId, dto));
    }

    @Operation(summary = "2.13a 增量挂库单条（幂等；已软删则复活）")
    @PostMapping
    public Result<BindingSaveVO> addOne(@PathVariable Long agentId,
                                         @Valid @RequestBody BindingItemDTO dto) {
        return Result.success(bindingService.addOne(agentId, dto));
    }

    @Operation(summary = "2.14 已挂库列表（mode=management|runtime）")
    @GetMapping
    public Result<List<BindingVO>> list(@PathVariable Long agentId,
                                        @RequestParam(required = false) String mode) {
        return Result.success(bindingService.list(agentId, mode));
    }

    @Operation(summary = "2.15 解绑单个（软删，幂等成功）")
    @DeleteMapping("/{kbId}")
    public Result<Void> unbind(@PathVariable Long agentId, @PathVariable String kbId) {
        bindingService.unbindOne(agentId, Ids.parse(kbId, "kbId"));
        return Result.success(null);
    }
}
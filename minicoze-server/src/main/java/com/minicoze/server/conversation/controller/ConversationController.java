package com.minicoze.server.conversation.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.Result;
import com.minicoze.server.conversation.dto.RenameConversationDTO;
import com.minicoze.server.conversation.service.ConversationService;
import com.minicoze.server.conversation.vo.ConversationListVO;
import com.minicoze.server.conversation.vo.ConversationVO;
import com.minicoze.server.conversation.vo.RecycleBinPageVO;
import com.minicoze.server.security.CurrentUserHolder;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * 会话 CRUD。
 *
 * {@code @RequestMapping} 不能写 /api 前缀（context-path 已是 /api，
 * 再写就成 /api/api/conversations）；路径也不带版本号。
 *
 * 所有接口都隐含「当前登录用户」维度：userId 从 JWT 解析，不是入参，
 * 因此改 URL 里的 id 读不到别人的会话（归属不符与不存在同返 40400）。
 */
@Tag(name = "对话-会话管理", description = "会话列表、详情、重命名、归档/恢复、彻底删除")
@RestController
@RequestMapping("/conversations")
public class ConversationController {

    private final ConversationService conversationService;

    public ConversationController(ConversationService conversationService) {
        this.conversationService = conversationService;
    }

    /** GET /api/conversations 会话列表 */
    @Operation(summary = "会话列表（分页）",
            description = "返回当前用户的会话，按更新时间倒序。可按 agentId 过滤；"
                    + "归档（软删）的会话不在结果里。preview 会话是否出现由服务端标记决定。")
    @GetMapping
    public Result<ConversationListVO> page(
            @Parameter(description = "按 Agent 过滤，不传则返回全部 Agent 的会话")
            @RequestParam(required = false) Long agentId,
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(required = false) Integer page,
            @Parameter(description = "每页条数")
            @RequestParam(required = false) Integer size) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(conversationService.page(userId, agentId, page, size));
    }

    /** GET /api/conversations/{id} 会话详情 */
    @Operation(summary = "会话详情",
            description = "不存在、已归档或不属于当前用户，统一返回 40400（不泄露会话是否存在）。")
    @GetMapping("/{id}")
    public Result<ConversationVO> detail(
            @Parameter(description = "会话 id", required = true) @PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(ConversationVO.from(conversationService.detail(id, userId)));
    }

    /** PATCH /api/conversations/{id} 重命名 */
    @Operation(summary = "重命名会话",
            description = "只改标题，1~255 字。会话不存在或无权时返回 40400。")
    @PatchMapping("/{id}")
    public Result<Void> rename(
            @Parameter(description = "会话 id", required = true) @PathVariable Long id,
            @RequestBody @Valid RenameConversationDTO dto) {
        Long userId = CurrentUserHolder.requireUserId();
        // 不存在与无权都返 40400，不区分——否则泄露会话是否存在
        boolean ok = conversationService.rename(id, userId, dto.title());
        if (!ok) {
            conversationService.detail(id, userId);   // 会抛 40400
        }
        return Result.success(null);
    }

    /** POST /api/conversations/{id}/archive 归档（软删） */
    @Operation(summary = "归档会话（软删）",
            description = "归档后不出现在列表里，消息与链路记录保留，可用「恢复」还原。")
    @PostMapping("/{id}/archive")
    public Result<Void> archive(
            @Parameter(description = "会话 id", required = true) @PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        conversationService.archive(id, userId);
        return Result.success(null);
    }

    /**
     * POST /api/conversations/{id}/restore 恢复。
     *
     * 恢复会一并清掉 purge_scheduled_at：已经进了清理候选的会话被救回来后，
     * 不清候选标记的话下一次清理仍会把它删掉。
     */
    @Operation(summary = "恢复已删除会话",
            description = "把回收站里的会话还原到列表。会话不存在或无权时返回 40400。")
    @PostMapping("/{id}/restore")
    public Result<Void> restore(
            @Parameter(description = "会话 id", required = true) @PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        if (!conversationService.restore(id, userId)) {
            // 软删的行不在 selectActiveByIdAndUser 的结果里，需单独确认存在性
            throw new com.minicoze.server.common.exception.BusinessException(
                    com.minicoze.server.common.ErrorCode.NOT_FOUND);
        }
        return Result.success(null);
    }

    /** GET /api/conversations/recycle-bin 回收站列表 */
    @Operation(summary = "回收站列表（分页）",
            description = "返回当前用户已删除、仍在保留期内的会话，按删除时间倒序。"
                    + "已过保留期并进入清理候选的会话不会出现在这里。")
    @GetMapping("/recycle-bin")
    public Result<RecycleBinPageVO> recycleBin(
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(required = false) Integer page,
            @Parameter(description = "每页条数")
            @RequestParam(required = false) Integer size) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(conversationService.recycleBin(userId, page, size));
    }

    /**
     * DELETE /api/conversations/{id} 移入回收站。
     *
     * 语义已从「物理删除」改为「移入回收站」：保留期内可恢复，到期由清理任务删除。
     * 之所以不再提供物理删除入口 —— 会话一删就恢复不了，而链路追踪需要这段上下文，
     * 用户的误操作也需要一条退路。真正的物理删除只由 ConversationPurgeJob 内部调用。
     */
    @Operation(summary = "删除会话（移入回收站）",
            description = "删除后进入回收站，保留期内可恢复。到期由后台任务物理清理。"
                    + "重复删除是幂等的。")
    @DeleteMapping("/{id}")
    public Result<Void> delete(
            @Parameter(description = "会话 id", required = true) @PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        conversationService.moveToRecycleBin(id, userId);
        return Result.success(null);
    }
}

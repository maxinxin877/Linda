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
                    + "已归档与已删除的会话都不在结果里（归档列表走 GET /conversations/archived）。")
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

    /**
     * POST /api/conversations/{id}/archive 归档。
     *
     * 归档与回收站是两件事：归档后会话从默认列表消失，但仍可通过
     * GET /conversations/archived 查到，也不受清理任务影响。
     * 此前这里写的是 deleted_at，导致归档的会话直接进了回收站。
     */
    @Operation(summary = "归档会话",
            description = "归档后不出现在默认列表，可通过归档列表查询。消息与链路记录保留。"
                    + "已在回收站的会话不能归档（返回 40400）。")
    @PostMapping("/{id}/archive")
    public Result<Void> archive(
            @Parameter(description = "会话 id", required = true) @PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        if (!conversationService.archive(id, userId)) {
            // 能走到这里说明会话存在但已在回收站：统一按 40400 处理，
            // 不额外暴露「它被删过」这一状态
            throw new com.minicoze.server.common.exception.BusinessException(
                    com.minicoze.server.common.ErrorCode.NOT_FOUND);
        }
        return Result.success(null);
    }

    /** POST /api/conversations/{id}/unarchive 取消归档。幂等 */
    @Operation(summary = "取消归档会话",
            description = "把会话从归档列表放回默认列表。未归档时调用也返回成功。")
    @PostMapping("/{id}/unarchive")
    public Result<Void> unarchive(
            @Parameter(description = "会话 id", required = true) @PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        conversationService.unarchive(id, userId);
        return Result.success(null);
    }

    /**
     * GET /api/conversations/archived 归档列表。
     *
     * agentId 必填：每个用户有自己的 Agent，归档列表按 Agent 组织。
     * 设计成可选会让「不传 agentId 就返回全部归档」变成一条无过滤的宽查询，
     * 而前端永远需要先选 Agent 才能展示，可选参数只会带来误用。
     */
    @Operation(summary = "归档会话列表（分页）",
            description = "返回指定 Agent 下、当前用户已归档且未删除的会话，按归档时间倒序。"
                    + "agentId 必填。")
    @GetMapping("/archived")
    public Result<ConversationListVO> archived(
            @Parameter(description = "Agent id（必填）", required = true)
            @RequestParam Long agentId,
            @Parameter(description = "页码，从 1 开始")
            @RequestParam(required = false) Integer page,
            @Parameter(description = "每页条数")
            @RequestParam(required = false) Integer size) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(conversationService.archivedPage(userId, agentId, page, size));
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

    /**
     * DELETE /api/conversations/{id}/preview 彻底删除一条预览会话。
     *
     * 与上面的 delete 不同：这里是物理删除，不进回收站。
     *
     * 为什么预览会话要单独一条路径：它是 Agent 搭建页「试聊」产生的临时数据，
     * 用户点「清空」的语义就是「不要了」。走回收站会让这些临时会话涌进用户的
     * 回收站列表 —— 而回收站查询并不排除 is_preview，那反而制造了脏数据。
     *
     * 为什么不能像以前那样只丢前端 id：ConversationPurgeJob 只处理
     * deleted_at IS NOT NULL 的会话，预览会话从没进过回收站，留着永远不会被清掉，
     * 实测库里已积压 20 条。
     *
     * 幂等：id 不存在、不属于本人、或不是预览会话，一律返回成功 ——
     * 用户连点两次或网络重试都不该报错，同时不通过响应差异泄露会话是否存在。
     */
    @Operation(summary = "删除预览会话（物理删除）",
            description = "仅供 Agent 搭建页的预览面板使用。物理删除会话及其消息，不进回收站。"
                    + "非预览会话或不属于当前用户时同样返回成功。")
    @DeleteMapping("/{id}/preview")
    public Result<Void> purgePreview(
            @Parameter(description = "预览会话 id", required = true) @PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        conversationService.purgePreviewConversation(id, userId);
        return Result.success(null);
    }}

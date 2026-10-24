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
import com.minicoze.server.security.CurrentUserHolder;

import jakarta.validation.Valid;

 /**
 * 会话 CRUD。
 *
 * 🔴 @RequestMapping 绝不能写 /api 前缀：
 * context-path=/api 会自动拼接，写了就成了 /api/api/conversations。
 *
 * 🔴 路径不带版本号：统一 /api/xxx，不写 /api/v1/xxx。
 */
@RestController
@RequestMapping("/conversations")
public class ConversationController {

    private final ConversationService conversationService;

    public ConversationController(ConversationService conversationService) {
        this.conversationService = conversationService;
    }

    /** GET /api/conversations 会话列表 */
    @GetMapping
    public Result<ConversationListVO> page(@RequestParam(required = false) Long agentId,
                                          @RequestParam(required = false) Integer page,
                                          @RequestParam(required = false) Integer size) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(conversationService.page(userId, agentId, page, size));
    }

    /** GET /api/conversations/{id} 会话详情 */
    @GetMapping("/{id}")
    public Result<ConversationVO> detail(@PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        return Result.success(ConversationVO.from(conversationService.detail(id, userId)));
    }

    /** PATCH /api/conversations/{id} 重命名 */
    @PatchMapping("/{id}")
    public Result<Void> rename(@PathVariable Long id,
                              @RequestBody @Valid RenameConversationDTO dto) {
        Long userId = CurrentUserHolder.requireUserId();
        // 🔴 不存在与无权都返回 40400，不区分——否则泄露会话是否存在
        boolean ok = conversationService.rename(id, userId, dto.title());
        if (!ok) {
            conversationService.detail(id, userId);   // 会抛 40400
        }
        return Result.success(null);
    }

    /** POST /api/conversations/{id}/archive 归档（软删） */
    @PostMapping("/{id}/archive")
    public Result<Void> archive(@PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        conversationService.archive(id, userId);
        return Result.success(null);
    }

    /** POST /api/conversations/{id}/restore 恢复 */
    @PostMapping("/{id}/restore")
    public Result<Void> restore(@PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        if (!conversationService.restore(id, userId)) {
            // 软删的行不在 selectActiveByIdAndUser 的结果里，需单独确认存在性
            throw new com.minicoze.server.common.exception.BusinessException(
                    com.minicoze.server.common.ErrorCode.NOT_FOUND);
        }
        return Result.success(null);
    }

    /** DELETE /api/conversations/{id} 彻底删除（物理删，不可逆） */
    @DeleteMapping("/{id}")
    public Result<Void> deleteHard(@PathVariable Long id) {
        Long userId = CurrentUserHolder.requireUserId();
        if (!conversationService.deleteHard(id, userId)) {
            throw new com.minicoze.server.common.exception.BusinessException(
                    com.minicoze.server.common.ErrorCode.NOT_FOUND);
        }
        return Result.success(null);
    }
}

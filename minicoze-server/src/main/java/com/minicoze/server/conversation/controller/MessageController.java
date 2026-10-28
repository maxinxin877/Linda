package com.minicoze.server.conversation.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.Result;
import com.minicoze.server.conversation.service.ConversationService;
import com.minicoze.server.conversation.service.MessageService;
import com.minicoze.server.conversation.vo.MessagePageVO;
import com.minicoze.server.security.CurrentUserHolder;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 历史消息分页。
 *
 * 必须先校验会话归属再查消息，否则改 URL 里的 id 就能读别人会话。
 */
@Tag(name = "对话-历史消息", description = "按会话分页读取历史消息（游标分页）")
@RestController
@RequestMapping("/conversations")
public class MessageController {

    private final MessageService messageService;
    private final ConversationService conversationService;

    public MessageController(MessageService messageService, ConversationService conversationService) {
        this.messageService = messageService;
        this.conversationService = conversationService;
    }

    /**
     * GET /api/conversations/{id}/messages 历史分页。
     *
     * @param cursor 游标：只返回 seq 小于它的记录；首页不传
     */
    @Operation(summary = "历史消息分页（游标）",
            description = "按 seq 倒序返回，一次拉一屏。响应里的 nextCursor 传给下一页的 cursor，"
                    + "为 null 表示已到底。会话不存在或不属于当前用户返回 40400。")
    @GetMapping("/{id}/messages")
    public Result<MessagePageVO> page(
            @Parameter(description = "会话 id", required = true) @PathVariable Long id,
            @Parameter(description = "游标：只返回 seq 小于它的消息；首页不传")
            @RequestParam(required = false) Integer cursor,
            @Parameter(description = "每页条数，默认 50，最大 200")
            @RequestParam(required = false) Integer limit) {
        Long userId = CurrentUserHolder.requireUserId();
        // 归属校验先行：会话不存在或不属于该用户都抛 40400
        conversationService.requireActive(id, userId);

        int size = (limit == null || limit < 1) ? 50 : Math.min(limit, 200);
        return Result.success(messageService.pageByConversation(id, cursor, size));
    }
}
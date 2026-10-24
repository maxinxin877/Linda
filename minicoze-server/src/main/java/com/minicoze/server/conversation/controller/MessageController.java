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

 /**
 * 历史消息分页。
 *
 * 🔴 先校验会话归属再查消息：否则改一下 URL 里的 id 就能读别人会话的历史。
 */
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
    @GetMapping("/{id}/messages")
    public Result<MessagePageVO> page(@PathVariable Long id,
                                      @RequestParam(required = false) Integer cursor,
                                      @RequestParam(required = false) Integer limit) {
        Long userId = CurrentUserHolder.requireUserId();
        // 🔴 归属校验先行：会话不存在或不属于该用户都抛 40400
        conversationService.requireActive(id, userId);

        int size = (limit == null || limit < 1) ? 50 : Math.min(limit, 200);
        return Result.success(messageService.pageByConversation(id, cursor, size));
    }
}

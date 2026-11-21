package com.minicoze.server.conversation.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 对话请求的附件字段约束。
 *
 * 本测试的存在理由是防回归：content 与 attachmentIds 是「至少一个非空」的
 * 或关系，这种约束写不进 DTO 注解，只能在业务层校验。写错的后果分两种 ——
 * 写严了（content 仍强制非空）用户没法只发图；写松了两样都空也放行，
 * 会插一条空消息进历史记录。
 *
 * 这里验的是 hasAttachments 这种纯函数，不起容器。
 * 真正拦截「两样都空」的校验在 ChatServiceImpl.prepare，
 * 由 ChatServiceImpl 的用例覆盖。
 */
@DisplayName("ChatRequestDTO 附件字段")
class ChatRequestDTOAttachmentTest {

    private static ChatRequestDTO dto(String content, List<String> attachmentIds) {
        return new ChatRequestDTO(null, 1L, content, null, false, attachmentIds);
    }

    @Test
    @DisplayName("只传图不打字：content 为空但本轮合法")
    void attachmentOnlyIsValid() {
        ChatRequestDTO req = dto(null, List.of("2119411200187756546"));

        assertTrue(req.hasAttachments());
        // 关键在于没有抛异常、也没有断言 content 非空 ——
        // 允许「只丢一张图过来」正是去掉 @NotBlank 的原因
    }

    @Test
    @DisplayName("只打字不传附件：hasAttachments=false")
    void textOnlyHasNoAttachments() {
        ChatRequestDTO req = dto("你好", null);

        assertFalse(req.hasAttachments());
    }

    @Test
    @DisplayName("附件列表为空数组时，按没有附件处理")
    void emptyListMeansNoAttachments() {
        ChatRequestDTO req = dto("你好", List.of());

        assertFalse(req.hasAttachments(),
                "空列表不能算「有附件」，否则两样都空的场景会被误判为合法");
    }

    @Test
    @DisplayName("文字 + 附件同时存在也合法")
    void textAndAttachmentTogether() {
        ChatRequestDTO req = dto("帮我看看这个报错", List.of("111", "222"));

        assertEquals("帮我看看这个报错", req.content());
        assertTrue(req.hasAttachments());
    }
}

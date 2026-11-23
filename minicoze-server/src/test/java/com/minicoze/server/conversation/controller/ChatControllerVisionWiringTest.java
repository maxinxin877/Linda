package com.minicoze.server.conversation.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.conversation.dto.AgentRunRequestDTO;
import com.minicoze.server.conversation.dto.ChatRequestDTO;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AttachmentVisionService;
import com.minicoze.server.conversation.service.ChatPrepare;
import com.minicoze.server.conversation.service.ChatService;
import com.minicoze.server.conversation.service.MessageService;
import com.minicoze.server.conversation.service.PythonAgentClientService;
import com.minicoze.server.conversation.service.SseEventPublisher;
import com.minicoze.server.conversation.service.StreamCancelHandle;
import com.minicoze.server.conversation.stream.ContextCompressionService;
import com.minicoze.server.security.TraceIdContext;

/**
 * 视觉工具注入的接线验证。
 *
 * 2026-11-22 起视觉从「无条件预转述」改成「按需工具」：
 * 主链路不再调用视觉模型，而是把 vision__describe_image 注入给模型，
 * 由模型自己决定要不要看图、问什么。
 *
 * 所以这里钉的是注入的三个条件缺一不可 —— 尤其「本轮没有图片时不注入」，
 * 否则每个纯文字对话都会多一个用不上的工具，污染提示词还白算 token。
 */
class ChatControllerVisionWiringTest {

    private static final String TRACE_ID = "0123456789abcdef0123456789abcdef";
    private static final Long USER_ID = 43L;
    private static final Long MESSAGE_ID = 11L;
    private static final long VISION_CONFIG_ID = 2122324529656360962L;
    private static final String ORIGINAL = "看看这张图";
    private static final String VISION_TOOL = "vision__describe_image";

    private ChatService chatService;
    private AgentConfigService config;
    private AttachmentVisionService vision;
    private PythonAgentClientService python;
    private ChatController controller;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("43", null,
                        AuthorityUtils.createAuthorityList("ROLE_USER")));
        TraceIdContext.bind(TRACE_ID);

        chatService = mock(ChatService.class);
        config = mock(AgentConfigService.class);
        vision = mock(AttachmentVisionService.class);
        MessageService messageService = mock(MessageService.class);
        python = mock(PythonAgentClientService.class);
        SseEventPublisher publisher = mock(SseEventPublisher.class);
        ContextCompressionService compression = mock(ContextCompressionService.class);

        when(config.historyTurns(any())).thenReturn(0);
        when(config.buildContext(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(runtimeContext());
        when(python.run(any(AgentRunRequestDTO.class), any()))
                .thenReturn(StreamCancelHandle.NONE);

        controller = new ChatController(chatService, messageService, config, python,
                publisher, null, compression, vision,
                // 本类只验视觉接线，文档链路传空桩
                (messageId, userId, traceId, budget) -> "",
                (Executor) Runnable::run);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static AgentRuntimeContext runtimeContext() {
        AgentRuntimeContext.AgentConfig agentConfig = new AgentRuntimeContext.AgentConfig(
                2L, 1L, null, null, null, null, "", 0.7, null, 4096, null, Map.of(), null);
        return new AgentRuntimeContext(agentConfig, List.of(), List.of(), Map.of(),
                9L, null, MESSAGE_ID);
    }

    private void givenPrepare(String visionConfigId) {
        AgentInfo agentInfo = new AgentInfo(
                1L, "sys", 2L, "deepseek", "deepseek-flash", 0.7, null, 4096, 10,
                List.of(), List.of(), List.of(), 3, visionConfigId, USER_ID);
        ChatPrepare prepare = new ChatPrepare(9L, 2L, USER_ID, MESSAGE_ID, 12L, 2,
                TRACE_ID, false, ORIGINAL, "看看这张图", agentInfo, 0);
        when(chatService.prepare(any(ChatRequestDTO.class), any(), any())).thenReturn(prepare);
    }

    private static ChatRequestDTO request() {
        return new ChatRequestDTO(9L, 2L, ORIGINAL, Map.of(), false, List.of());
    }

    /** 捕获实际发给 Python 的上下文，断言工具列表里有没有视觉工具 */
    private AgentRuntimeContext runAndCapture() {
        controller.chat(request());
        ArgumentCaptor<AgentRunRequestDTO> captor =
                ArgumentCaptor.forClass(AgentRunRequestDTO.class);
        verify(python, org.mockito.Mockito.atLeastOnce()).run(captor.capture(), any());
        return captor.getValue().context();
    }

    @Test
    @DisplayName("有图 + 配了视觉模型：注入视觉工具，且不再预转述图片")
    void visionToolIsInjected() {
        givenPrepare(String.valueOf(VISION_CONFIG_ID));
        when(vision.countImages(MESSAGE_ID)).thenReturn(1);

        AgentRuntimeContext ctx = runAndCapture();

        assertTrue(ctx.tools().stream().anyMatch(t -> VISION_TOOL.equals(t.name())),
                "视觉工具没注入，模型无法看图：" + ctx.tools());
        // 预转述必须彻底移除：留着就是双重成本，两段描述还可能互相矛盾
        verify(vision, never()).describeImages(anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("没配视觉模型：不注入工具（但附件照常落库）")
    void noVisionConfigDoesNotInject() {
        givenPrepare(null);

        AgentRuntimeContext ctx = runAndCapture();

        assertTrue(ctx.tools().stream().noneMatch(t -> VISION_TOOL.equals(t.name())),
                "未配置视觉模型却注入了工具，模型会调一个必然失败的工具");
    }

    @Test
    @DisplayName("本轮没有图片：不注入工具，纯文字对话不受影响")
    void noImagesDoesNotInject() {
        givenPrepare(String.valueOf(VISION_CONFIG_ID));
        when(vision.countImages(MESSAGE_ID)).thenReturn(0);

        AgentRuntimeContext ctx = runAndCapture();

        assertTrue(ctx.tools().stream().noneMatch(t -> VISION_TOOL.equals(t.name())),
                "没有图片却注入工具，污染提示词且增加误调概率");
    }

    @Test
    @DisplayName("原文后追加工具提醒，但不拼入任何图片描述")
    void userContentGetsReminderInsteadOfDescription() {
        givenPrepare(String.valueOf(VISION_CONFIG_ID));
        when(vision.countImages(MESSAGE_ID)).thenReturn(1);

        controller.chat(request());

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(config).buildContext(any(), any(), content.capture(), any(), any(), any(), any());
        String sent = content.getValue();

        assertTrue(sent.startsWith(ORIGINAL), "用户原文被改动或丢失：" + sent);
        // 提醒必须贴近本轮问题：实测只放 system prompt 时，模型有时会
        // 直接答「你没传图」，完全不调工具
        assertTrue(sent.contains(VISION_TOOL) || sent.contains("vision__describe_image"),
                "本轮没有生成工具提醒，模型可能忽略图片：" + sent);
        // 但绝不能把图片内容预转述进来 —— 那就退回了改造前的行为
        verify(vision, never()).describeImages(anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("没有图片时不加提醒，纯文字对话的 content 保持原文")
    void noImagesKeepsContentUntouched() {
        givenPrepare(String.valueOf(VISION_CONFIG_ID));
        when(vision.countImages(MESSAGE_ID)).thenReturn(0);

        controller.chat(request());

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(config).buildContext(any(), any(), content.capture(), any(), any(), any(), any());
        assertEquals(ORIGINAL, content.getValue(),
                "没有图片却往用户文本里加了提醒，会污染每一轮纯文字对话");
    }
}
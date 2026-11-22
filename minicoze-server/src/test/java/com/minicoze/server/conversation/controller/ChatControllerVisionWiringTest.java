package com.minicoze.server.conversation.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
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
 * 视觉描述接入上下文组装的接线验证。
 *
 * 为什么单开一个类：{@code AttachmentVisionServiceImplTest} 只证明「服务本身
 * 能给对文本」，证明不了「ChatController 真的把它拼进了发给模型的 content」。
 * 中间断掉的话，前面所有单测照样全绿，而用户上传的图片依旧不会被理解 ——
 * 这正是本项目反复踩过的「测了 A 没测 B」。
 */
class ChatControllerVisionWiringTest {

    private static final String TRACE_ID = "0123456789abcdef0123456789abcdef";
    private static final Long USER_ID = 43L;
    private static final Long MESSAGE_ID = 11L;
    private static final long VISION_CONFIG_ID = 2122324529656360962L;
    private static final String ORIGINAL = "看看这张图";
    private static final String VISION_TEXT = "\n\n以下是图片内容转述：一张柱状图";

    private ChatService chatService;
    private AgentConfigService config;
    private AttachmentVisionService vision;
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
        PythonAgentClientService python = mock(PythonAgentClientService.class);
        SseEventPublisher publisher = mock(SseEventPublisher.class);
        ContextCompressionService compression = mock(ContextCompressionService.class);

        // 0 轮历史：让 compressIfNeeded 早退，本用例只关心拼接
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

    /** 构造一轮 prepare；visionConfigId 为 null 表示 Agent 没绑视觉模型 */
    private void givenPrepareWithVisionConfig(String visionConfigId) {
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

    private String capturedContextContent() {
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(config).buildContext(any(), any(), content.capture(), any(), any(), any(), any());
        return content.getValue();
    }

    @Test
    @DisplayName("配了视觉模型：描述必须拼在本轮用户文本之后，visionConfigId 要解析成 Long 传下去")
    void visionTextIsAppendedToContent() {
        givenPrepareWithVisionConfig(String.valueOf(VISION_CONFIG_ID));
        when(vision.describeImages(any(), any(), any(), any())).thenReturn(VISION_TEXT);

        controller.chat(request());

        String content = capturedContextContent();
        assertTrue(content.startsWith(ORIGINAL), "用户原文被覆盖了：" + content);
        assertTrue(content.contains("一张柱状图"),
                "图片描述没进发给模型的 content，模型等于没看图：" + content);

        // 参数也要对：传错 id 会选到别的视觉模型，或让服务永远早退
        verify(vision).describeImages(eq(MESSAGE_ID), eq(VISION_CONFIG_ID),
                eq(USER_ID), eq(TRACE_ID));
    }

    @Test
    @DisplayName("没配视觉模型：visionConfigId 以 null 传下去，content 保持用户原文")
    void noVisionConfigKeepsOriginalContent() {
        givenPrepareWithVisionConfig(null);
        when(vision.describeImages(any(), isNull(), any(), any())).thenReturn("");

        controller.chat(request());

        assertEquals(ORIGINAL, capturedContextContent(),
                "未配置视觉时 content 不该被改动");
        verify(vision).describeImages(eq(MESSAGE_ID), isNull(), eq(USER_ID), eq(TRACE_ID));
    }

    @Test
    @DisplayName("视觉降级返回空串：不能把空段落拼进 content")
    void emptyVisionTextDoesNotPolluteContent() {
        givenPrepareWithVisionConfig(String.valueOf(VISION_CONFIG_ID));
        when(vision.describeImages(any(), any(), any(), any())).thenReturn("");

        controller.chat(request());

        assertEquals(ORIGINAL, capturedContextContent(),
                "降级后 content 应保持原文，实际被改成了别的");
    }

    @Test
    @DisplayName("纯文字对话也必须调用视觉服务（由它内部早退）：靠它判断有没有图片")
    void visionServiceIsAlwaysConsulted() {
        givenPrepareWithVisionConfig(String.valueOf(VISION_CONFIG_ID));
        when(vision.describeImages(any(), any(), any(), any())).thenReturn("");

        controller.chat(request());

        // 这里断言「调用了」而不是「没调用」：附件是否存在由服务内部查库决定，
        // 控制器不该自己判断，否则「有没有图」这条规则会散落两处。
        verify(vision).describeImages(any(), any(), any(), any());
    }
}
package com.minicoze.server.conversation.controller;

import java.util.Map;
import java.util.concurrent.Executor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.config.TraceExecutorConfig;
import com.minicoze.server.conversation.dto.ApiChatRequestDTO;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentRunSummary;
import com.minicoze.server.conversation.service.ApiChatPrepare;
import com.minicoze.server.conversation.service.ApiChatService;
import com.minicoze.server.conversation.service.PythonAgentClientService;
import com.minicoze.server.conversation.service.SseEventPublisher;
import com.minicoze.server.conversation.stream.ChatStreamRunner;
import com.minicoze.server.conversation.stream.StreamTerminalPort;
import com.minicoze.server.security.TraceIdContext;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * 外部 API / SDK 对话入口（核心 D 调用）。
 *
 * 路径 {@code /internal/} 命中 {@code InternalAuthFilter}（校验 {@code X-Service-Token}），
 * 并由 {@code JwtAuthenticationFilter.authenticateInternal()} 授予
 * {@code ROLE_INTERNAL_SERVICE}。不走 JWT：调用方是同一进程内的核心 D，扩散
 * {@code JWT_SECRET} 等于谁能伪造任意用户；服务间令牌把爆炸半径锁在内部接口。
 *
 * context-path 是 /api，对外实际是 {@code POST /api/internal/agent/sdk-stream}。
 *
 * 与 {@link ChatController} 的差别：user_id 取自 {@code X-User-Id}（D 从 api_key 反查）；
 * 不落 conversation / message；没有停止接口，调用方靠断开连接停止。
 * 流的执行体（回调、分发、终态降级、断流）两边共用 {@link ChatStreamRunner}，
 * 本类只保留入口独有的部分。
 */
@Tag(name = "对话-外部 SDK 入口",
        description = "供核心 D（API Key 体系）进程内调用的对话入口。鉴权走 X-Service-Token，不走 JWT")
@RestController
@RequestMapping("/internal/agent")
public class InternalApiChatController {

    private static final Logger log = LoggerFactory.getLogger(InternalApiChatController.class);

    /**
     * 调用方用户 id 请求头。
     *
     * 由核心 D 从 {@code api_key.user_id} 反查后填入，不能做成请求体字段：
     * 请求体由外部调用方控制，信它等于谁都能冒充他人消耗 token、写 agent_trace。
     */
    private static final String USER_ID_HEADER = "X-User-Id";

    private final ApiChatService apiChatService;
    private final AgentConfigService agentConfigService;

    /**
     * 入口无关的流执行器。
     *
     * 与 {@code ChatController} 共用 {@code streamExecutor}，绝不能退回
     * {@code traceExecutor}——后者承载带 500ms 硬超时的短查询，
     * 混入长阻塞的流式任务会让工具元数据集体超时（详见 {@link TraceExecutorConfig}）。
     */
    private final ChatStreamRunner runner;

    public InternalApiChatController(ApiChatService apiChatService,
                                     AgentConfigService agentConfigService,
                                     PythonAgentClientService pythonAgentClient,
                                     SseEventPublisher ssePublisher,
                                     @Qualifier(TraceExecutorConfig.STREAM_EXECUTOR_NAME) Executor streamExecutor) {
        this.apiChatService = apiChatService;
        this.agentConfigService = agentConfigService;
        this.runner = new ChatStreamRunner(pythonAgentClient, ssePublisher, streamExecutor);
    }

    /**
     * 外部流式对话。
     *
     * 准备阶段同步执行：{@code agent_trace} 落库后才有 traceId 可下发 start 帧。
     * 重复 traceId 在此抛 40901。
     *
     * @param rawUserId  {@code X-User-Id} 头，必填，缺失/非法直接 40000
     *
     * 不接收 {@code X-Trace-Id} 形参：该头由 {@code TraceIdFilter} 解析校验后
     * 写进 {@code TraceIdContext}，此处取上下文即可。留一个未使用的参数会让人误以为
     * 它才是 traceId 的入口。
     */
    @Operation(summary = "外部 SDK 流式对话（SSE）",
            description = """
                    供核心 D 调用的对话入口，与 /conversations/chat 是同一套 SSE 协议（7 类事件），
                    但有五点差异：

                    1. 鉴权不同——必须带 X-Service-Token 与 X-User-Id 两个头。
                       X-User-Id 由核心 D 从 api_key.user_id 反查后填入，不接受请求体传值：
                       请求体由外部调用方控制，信它等于谁都能冒充他人消耗 token。
                    2. 入参是完整 messages 列表，最后一条 user 视为本轮输入（不是单个 content）。
                    3. 不落 conversation / message 表，只写 agent_trace，因此 start 帧里的
                       conversationId / messageId / seq 恒为 null 或 0。
                    4. 没有中断接口——调用方断开连接即视为停止。
                    5. 只跑正式发布版配置，草稿态不可用。

                    start 帧里的三个 id 恒空是刻意设计：不落 message 表就没有真实 messageId，
                    发一个临时雪花 id 会让 SDK 使用者误以为可以回查。""",
            parameters = {
                    // X-Service-Token 由 InternalAuthFilter 校验，不是方法参数，
                    // 不在这里声明就完全不会出现在文档里，调用方无从知道要带这个头。
                    @Parameter(name = "X-Service-Token", in = ParameterIn.HEADER, required = true,
                            description = "服务间令牌，值与服务端 AGENT_INTERNAL_TOKEN 一致。"
                                    + "缺失或错误直接 401，由 InternalAuthFilter 拦截，不会进到 Controller")
            })
    @PostMapping("/sdk-stream")
    public SseEmitter sdkStream(@RequestBody @Valid ApiChatRequestDTO req,
                                @Parameter(description = "调用方用户 id。核心 D 从 api_key.user_id 反查后填入，"
                                        + "不接受请求体传值；缺失或非数字返回 40000", required = true)
                                @RequestHeader(value = USER_ID_HEADER, required = false) String rawUserId) {
        Long userId = parseUserId(rawUserId);
        // 与响应头、日志、Python 侧必须是同一个 traceId
        String traceId = TraceIdContext.get();

        // 准备阶段（事务内），失败直接抛，由 GlobalExceptionHandler 转业务码
        ApiChatPrepare prep = apiChatService.begin(req, traceId, userId);

        return runner.start(
                "api-chat",
                // 三个 id 恒 null、assistantSeq 恒 0。不落 message 表就没有真实
                // messageId，发一个「临时雪花」会让 SDK 使用者以为能回查，比 null 更糟
                new ChatStreamRunner.StartFrame(null, null, null, 0),
                () -> buildRuntimeContext(prep),
                new ApiTerminalPort(prep),
                prep.agentInfo() == null ? null : prep.agentInfo().toolCallLimit());
    }

    /** 组装 Python 侧上下文。历史由调用方自带，不查库。 */
    private AgentRuntimeContext buildRuntimeContext(ApiChatPrepare prep) {
        return agentConfigService.buildContext(
                prep.agentInfo(),
                prep.history(),
                prep.inputText(),
                // D 的请求体无 variables，显式传空表（传 null 也能被 Python 兜底，但语义模糊）
                Map.of(),
                // conversationId 传 null：外部链路没有会话。Python 侧是 `if conversation_id:`
                // 假值判断，null 时该键整个不出现在检索请求体里（不是发 null），B 侧按字段缺失处理
                null,
                null,
                // 外部链路没有会话/消息，但 Agent 维度必须有：
                // Python 拿它当 plugin_invocation.agent_id（NOT NULL）
                prep.agentId());
    }

    /**
     * 外部入口的终态写入：只有 agent_trace 一张表。
     *
     * 没有 {@code persistPartial} —— 外部入口没有「停止」接口，
     * 部分正文随连接断开一起丢弃，这与既有行为一致（此前也没有补写）。
     */
    private final class ApiTerminalPort implements StreamTerminalPort {

        private final ApiChatPrepare prep;

        private ApiTerminalPort(ApiChatPrepare prep) {
            this.prep = prep;
        }

        @Override
        public String traceId() {
            return prep.traceId();
        }

        @Override
        public boolean success(String content, AgentRunSummary summary) {
            apiChatService.finish(prep, content, summary);
            return true;
        }

        @Override
        public boolean fail(Integer code, String message) {
            try {
                apiChatService.fail(prep, code, message);
                return true;
            } catch (Exception ex) {
                log.error("[api-chat] 终态写入失败，agent_trace 将永久 RUNNING，需人工修复 traceId={}",
                        prep.traceId(), ex);
                return false;
            }
        }

        @Override
        public void timeout(String partialText) {
            apiChatService.timeout(prep);
        }

        @Override
        public boolean abort() {
            return apiChatService.abort(prep);
        }
    }

    /**
     * 解析 {@code X-User-Id}。
     *
     * 必填，缺失直接 40000，不用哨兵值兜底：{@code agent_trace.user_id} 是 NOT NULL，
     * 哨兵值会写进流水表（{@code /usage} 凭空多出「用户 0」），还会让越权校验永远失败，
     * 排查时分不清「没传」还是「传错了」。
     */
    private Long parseUserId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    USER_ID_HEADER + " 不能为空：该头由核心 D 从 api_key 反查后填入");
        }
        try {
            long v = Long.parseLong(raw.trim());
            if (v <= 0) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        USER_ID_HEADER + " 必须是正整数: " + raw);
            }
            return v;
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    USER_ID_HEADER + " 格式非法（须为数字）: " + raw);
        }
    }
}

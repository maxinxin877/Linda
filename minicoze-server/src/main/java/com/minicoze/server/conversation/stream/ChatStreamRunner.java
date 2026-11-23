package com.minicoze.server.conversation.stream;

import java.util.Map;
import java.util.concurrent.Executor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.SseEventType;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.conversation.dto.AgentRunRequestDTO;
import com.minicoze.server.conversation.service.AgentRunSummary;
import com.minicoze.server.conversation.service.PythonAgentClientService;
import com.minicoze.server.conversation.service.SseEventPublisher;
import com.minicoze.server.conversation.service.StreamCancelHandle;

/**
 * 入口无关的 SSE 流执行器。
 *
 * 浏览器入口与外部 SDK 入口曾经各抄一份流执行代码，已经分叉过：同一个「调用方断开」
 * 场景，浏览器侧记 ABORTED、SDK 侧记 FAILED + 50201，两条链路的失败率无法横向比较。
 * 所以统一到本类，只保留所有入口都一样的部分。
 *
 * 入口差异收敛成三处：
 * - {@link StreamTerminalPort} 终态写哪里（message / trace 还是只有 trace）
 * - {@link #start} 的 context 参数 历史消息从哪来（查库 / 调用方自带）
 * - {@link StartFrame} start 帧里的 id 是真实值还是 null
 *
 * 不注入任何 conversation 服务：构造参数只有两个入口都必然有的三样，
 * 所以它可以脱离业务被测。
 */
public final class ChatStreamRunner {

    private static final Logger log = LoggerFactory.getLogger(ChatStreamRunner.class);

    /** SseEmitter 超时，与 Python 侧 timeoutSeconds（300s）对齐 */
    public static final long SSE_TIMEOUT_MS = 300_000L;

    /** start 帧内容；外部入口三个 id 恒 null / 0，浏览器入口是真实落库值 */
    public record StartFrame(Long conversationId, Long userMessageId,
                             Long assistantMessageId, int assistantSeq) {
    }

    /**
     * 本轮上文的组装方式。
     *
     * 做成函数而不是让执行器自己查库：外部 SDK 入口的历史由调用方随请求带来，
     * 它没有 conversationId，查库既查不到也不该查。
     */
    @FunctionalInterface
    public interface ContextBuilder {
        AgentRuntimeContext build();
    }

    private final PythonAgentClientService pythonAgentClient;
    private final SseEventPublisher ssePublisher;
    private final Executor streamExecutor;

    public ChatStreamRunner(PythonAgentClientService pythonAgentClient,
                            SseEventPublisher ssePublisher,
                            Executor streamExecutor) {
        this.pythonAgentClient = pythonAgentClient;
        this.ssePublisher = ssePublisher;
        this.streamExecutor = streamExecutor;
    }

    /**
     * 发起一条流：注册回调 → 下发 start → 异步跑主循环。
     *
     * 本方法必须在请求线程同步执行完：三张表落库之后才有 id 可发，
     * 放异步线程会让前端先拿到一个空连接再干等。
     *
     * 三个回调必须在 {@code execute} 之前注册，顺序不可换。
     * 否则存在「流已跑完、回调还没挂上」的窗口，此时客户端断开没人写终态，
     * message 永久 STREAMING、trace 永久 RUNNING。
     *
     * @param tag        日志前缀（{@code chat} / {@code api-chat}），仅用于区分入口
     * @param startFrame start 帧内容
     * @param context    上下文组装函数，在主循环里调用（会查历史，故不能放请求线程）
     * @param port       终态写入口
     */
    public SseEmitter start(String tag, StartFrame startFrame, ContextBuilder context,
                            StreamTerminalPort port) {
        return start(tag, startFrame, context, port, null);
    }

    /**
     * 启动流并携带 Agent 级工具调用轮数。
     *
     * 这个重载曾被一次合并冲突解决误删，导致「配置页能设轮数、实际永远 3 轮」。
     * 删的时候其余链条（AgentRuntimeConfigVO / AgentRunRequestDTO / Python schema）
     * 都还在，半删状态就是它不该被删的证据。
     *
     * @param toolCallLimit Agent 级轮数上限；null 表示用链路默认值 3
     */
    public SseEmitter start(String tag, StartFrame startFrame, ContextBuilder context,
                            StreamTerminalPort port, Integer toolCallLimit) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        // start 帧：conversationId 在此之前已由 prepare 落库，故是首帧
        ssePublisher.sendStart(emitter, startFrame.conversationId(), startFrame.userMessageId(),
                startFrame.assistantMessageId(), startFrame.assistantSeq(), port.traceId());

        // 终态抢占权：整条流只能有一个责任方写终态
        StreamOutcome outcome = new StreamOutcome();

        emitter.onError(ex -> {
            if (outcome.claim()) {
                log.warn("[{}] SSE 连接异常，补写终态 traceId={} reason={}",
                        tag, port.traceId(), ex.toString());
                // 和 stop() 同一口径：先落终态、再断流。
                //
                // SSE 上的异常绝大多数是「调用方走了」（浏览器关页、进程退出、读超时），
                // 底层的 WSAECONNABORTED / EOF 都不是服务端故障。此前直接 safeFail
                // 会把一次断连记成 FAILED + 50201，链路页与统计都跟着失真，
                // 排查时还会把人引去查 Python（那边其实返回的是 200）。
                //
                // abort() 的条件更新天然幂等：若流线程已先收尾，这里返回 false，
                // 才退回 fail 兜底（那种情况确实不是单纯断连）。
                if (!port.abort()) {
                    port.fail(ErrorCode.UPSTREAM_ERROR.getCode(), "SSE 连接异常：" + ex.getMessage());
                }
                cancelUpstream(tag, port);
            }
        });
        emitter.onTimeout(() -> {
            if (outcome.claim()) {
                // 带上流线程已产出的正文：超时前可能已经生成几千字，
                // 落成空串会让用户刷新后内容凭空消失。
                String partial = outcome.partialText();
                log.warn("[{}] SSE 超时（{}ms），补写终态 traceId={} 已产出={} 字符",
                        tag, SSE_TIMEOUT_MS, port.traceId(), partial == null ? 0 : partial.length());
                safeTimeout(tag, port, partial);
                cancelUpstream(tag, port);
            }
        });
        emitter.onCompletion(() -> {
            // 正常结束时流线程已 claim，此处空转；只有「emitter 未经流线程收尾」才生效
            if (outcome.claim()) {
                log.warn("[{}] SSE 已关闭但未写终态，补写 traceId={}", tag, port.traceId());
                port.fail(ErrorCode.UPSTREAM_ERROR.getCode(), "SSE 连接已关闭，流未正常结束");
                cancelUpstream(tag, port);
            }
        });

        try {
            streamExecutor.execute(() -> runLoop(tag, emitter, context, port, outcome, toolCallLimit));
        } catch (TaskRejectedException ex) {
            // 流式池饱和：队列为 0 + AbortPolicy，这里必然立刻抛而不是排队。
            // 排队毫无意义 —— start 帧已经发出去了，用户只会干等 300s 拿一个含糊的超时。
            // 必须先写终态（否则 message/trace 永久悬挂），再下发 error 帧。
            log.error("[{}] 流式线程池已满，拒绝本次请求 traceId={}", tag, port.traceId(), ex);
            if (outcome.claim()) {
                ssePublisher.sendError(emitter, ErrorCode.RATE_LIMITED.getCode(), "服务繁忙，请稍后重试");
                port.fail(ErrorCode.RATE_LIMITED.getCode(), "流式并发已达上限，请求被拒绝");
            }
            emitter.complete();
        }

        return emitter;
    }

    /**
     * 流式主循环，跑在异步线程，不占请求线程。
     *
     * 流式期间绝不开事务，整段在异步线程里做 token 内存聚合。
     * 逐帧落库会把一次流式变成上千次写。
     */
    private void runLoop(String tag, SseEmitter emitter, ContextBuilder context,
                         StreamTerminalPort port, StreamOutcome outcome, Integer toolCallLimit) {
        StringBuilder buffer = new StringBuilder();

        // 取消句柄必须在外层持有：abort 从另一个线程打断流后，
        // 这里要靠它区分「用户主动停止」与「上游故障」，两者处理方式完全不同
        StreamCancelHandle[] handle = {StreamCancelHandle.NONE};

        try {
            AgentRunRequestDTO runReq = new AgentRunRequestDTO(context.build(), toolCallLimit, null);

            handle[0] = pythonAgentClient.run(runReq, event -> {
                // 必须就地兜住：本方法跑在 Reactor 的事件回调里，异常冒出去后外层
                // dispatch 的 catch 已无从写终态（claim 可能已被用掉），
                // message 会永久 STREAMING、trace 永久 RUNNING。
                try {
                    dispatch(tag, emitter, event.type(), event.data(), buffer, port, outcome);
                } catch (Exception ex) {
                    log.error("[{}] 事件处理失败，已就地兜住 type={} traceId={}",
                            tag, event.type(), port.traceId(), ex);
                }
            });

            // 取消后 run() 可能「正常返回」而不是抛异常（dispose 直接结束流），
            // 这条路径走不到下面的 catch，必须在这里补一次收尾，
            // 否则用户点停止后 message 会一直停在 STREAMING
            if (handle[0].isCancelled()) {
                persistPartial(tag, port, buffer);
                // 取消本身就是一种终态：抢下来，避免 finally 的 complete()
                // 触发 onCompletion 再补写一次，打出「SSE 已关闭但未写终态」的假告警
                outcome.claim();
            }
        } catch (BusinessException ex) {
            if (handle[0].isCancelled()) {
                // 被中断导致的退出不能写 fail：abort() 已把 trace/message 落成 ABORTED，
                // 这里再写会覆盖成 FAILED，用户明明是自己停的，链路却记成故障
                persistPartial(tag, port, buffer);
                outcome.claim();
            } else if (outcome.claim()) {
                log.warn("[{}] 流式失败 code={} message={} traceId={}",
                        tag, ex.getCode(), ex.getMessage(), port.traceId());
                ssePublisher.sendError(emitter, ex.getCode(), ex.getMessage());
                port.fail(ex.getCode(), ex.getMessage());
            }
        } catch (Exception ex) {
            if (handle[0].isCancelled()) {
                persistPartial(tag, port, buffer);
                outcome.claim();
            } else if (outcome.claim()) {
                log.error("[{}] 流式异常 traceId={}", tag, port.traceId(), ex);
                ssePublisher.sendError(emitter, ErrorCode.INTERNAL_ERROR.getCode(),
                        ErrorCode.INTERNAL_ERROR.getMessage());
                port.fail(ErrorCode.INTERNAL_ERROR.getCode(), ex.getMessage());
            }
        } finally {
            // 取消路径要先 complete，前端点停止后仍连着这条 SSE，
            // 不给结束信号会一直等到超时。其余路径 complete() 幂等。
            emitter.complete();
        }
    }

    /** 单帧分发。抽出来是为了让 runLoop 的 try/catch 边界干净，也便于单测。 */
    private void dispatch(String tag, SseEmitter emitter, String type, Map<String, Object> data,
                          StringBuilder buffer, StreamTerminalPort port, StreamOutcome outcome) {
        switch (type) {
            case SseEventType.TOKEN -> {
                String text = str(data, "text");
                boolean reasoning = isReasoning(data);
                // reasoning=true 是推理模型的思维链，推给前端显示但不累加进 buffer。
                // 攒进去会把「思考 + 答案」拼成一坨落库，用户刷新后看到的就是这个拼接体。
                // 7 类事件是冻结契约，思维链靠此标记位区分，不新增第 8 类事件。
                if (!reasoning) {
                    buffer.append(text == null ? "" : text);
                    // 同步一份快照给 StreamOutcome：超时/关闭回调在别的线程，
                    // 拿不到这个局部 buffer，靠它抢救已产出的正文
                    outcome.updatePartialText(buffer.toString());
                }
                ssePublisher.sendToken(emitter, text, reasoning);
            }
            // 工具事件由核心 F/C 负责「先落对方表、再推 SSE」，此处只转发
            case SseEventType.TOOL_CALL -> ssePublisher.sendToolCall(emitter, data);
            case SseEventType.TOOL_RESULT -> ssePublisher.sendToolResult(emitter, data);
            case SseEventType.REFERENCE -> ssePublisher.sendReference(emitter, data);
            case SseEventType.DONE -> onDone(tag, emitter, data, buffer, port, outcome);
            case SseEventType.ERROR -> {
                // 用 Python 给的 code，不要一律按 50201 兜：上游能区分 50401（模型超时）
                // 与 50000（内部错误），硬编码会让前端看到的诊断方向是错的。
                int code = intCode(data, "code", ErrorCode.UPSTREAM_ERROR.getCode());
                String msg = str(data, "message");
                // 上游原文与浏览器看到的文案必须分开走：
                // 浏览器要人话（「余额不足，请充值」），库里要凭据（厂商 request_id）。
                // 早先两者合一，结果气泡里直接显示厂商 JSON，落库也只剩那句 JSON，
                // 拿不到 request_id 就没法找厂商对账。
                String upstream = upstreamDetail(data);
                if (upstream != null) {
                    log.warn("[{}] 本轮失败 code={} 上游详情={} traceId={}",
                            tag, code, upstream, port.traceId());
                }
                String persistMsg = persistMessage(msg, upstream);
                ssePublisher.sendError(emitter, code, msg);
                if (outcome.claim()) {
                    port.fail(code, persistMsg);
                }
            }
            default -> log.debug("[{}] 忽略未知事件类型 type={}", tag, type);
        }
    }

    private void onDone(String tag, SseEmitter emitter, Map<String, Object> data,
                        StringBuilder buffer, StreamTerminalPort port, StreamOutcome outcome) {
        AgentRunSummary summary = AgentRunSummary.from(data);
        // 终态单事务：可能已被 onError/onTimeout 抢先写过终态，
        // 此时再写会把 ABORTED/FAILED 覆盖成 SUCCEEDED
        if (!outcome.claim()) {
            log.info("[{}] 终态已被回调抢先写入，跳过 finish traceId={}", tag, port.traceId());
            return;
        }

        // done 帧必须等终态真的写成功之后再发。提前发的话，一旦终态降级成 FAILED，
        // 前端已经收到 done，就会认为本轮成功（不重试、不提示），后台却记着一条故障，
        // 两边永久不一致，用户看到的内容和库里存的也对不上。
        if (safeSuccess(tag, port, buffer.toString(), summary)) {
            ssePublisher.sendDone(emitter, data);
        } else {
            // 降级已把终态写成 FAILED。此时 done 绝不能发，
            // 但契约要求「done 与 error 只出现其一」—— 既然 done 不发，就必须发 error。
            ssePublisher.sendError(emitter, ErrorCode.INTERNAL_ERROR.getCode(),
                    "回答已生成，但保存失败，请稍后重试");
        }
    }

    /**
     * 写成功终态，异常就地兜住并转写失败终态。
     *
     * 返回值不是装饰：调用方必须据此决定发 {@code done} 还是 {@code error}。
     *
     * @return true = SUCCEEDED 已落库；false = 已降级成 FAILED（或降级也失败）
     */
    private boolean safeSuccess(String tag, StreamTerminalPort port, String text,
                                AgentRunSummary summary) {
        try {
            return port.success(text, summary);
        } catch (Exception ex) {
            log.error("[{}] 成功终态写入失败，转写失败终态 traceId={}", tag, port.traceId(), ex);
            // 必须 return false，不能 return port.fail(...)：两个方法的 boolean 语义不同。
            // fail 返回的是「FAILED 是否写成功」，而降级成功时它返回 true ——
            // 直接透传会让调用方以为 SUCCEEDED 已落库，于是照旧发 done 帧。
            try {
                port.fail(ErrorCode.INTERNAL_ERROR.getCode(), "终态写入失败：" + ex.getMessage());
            } catch (Exception ignored) {
                // 降级也失败：已由外层 error 日志记录，这里不能再抛
            }
            return false;
        }
    }

    /** 写超时终态，绝不外抛。 */
    private void safeTimeout(String tag, StreamTerminalPort port, String partialText) {
        try {
            port.timeout(partialText == null ? "" : partialText);
        } catch (Exception ex) {
            log.error("[{}] 超时终态写入失败，记录将永久悬挂，需人工修复 traceId={}",
                    tag, port.traceId(), ex);
        }
    }

    /**
     * 用户中断后，把已生成的部分落库。
     *
     * stop 线程只改状态、拿不到流线程的聚合缓冲，内容是空的。不管的话，
     * 用户点了停止再刷新，已看到的那半段回答就消失了。故由流线程收尾时补写一次。
     */
    private void persistPartial(String tag, StreamTerminalPort port, StringBuilder buffer) {
        String partial = buffer.toString();
        if (partial.isEmpty()) {
            log.info("[{}] 用户中断，尚无内容可落库 traceId={}", tag, port.traceId());
            return;
        }
        try {
            port.persistPartial(partial);
            log.info("[{}] 用户中断，已保存部分内容 {} 字符 traceId={}",
                    tag, partial.length(), port.traceId());
        } catch (Exception ex) {
            // 部分内容写失败不能影响中断本身：用户要的是「停」，不是「存」
            log.warn("[{}] 保存部分内容失败（中断已生效）traceId={}", tag, port.traceId(), ex);
        }
    }

    /**
     * 调用方已经走了，别再让模型白跑。
     *
     * SSE 回调只写终态、不断流，所以调用方断开后前端收不到内容了，但 Reactor 订阅还活着，
     * 模型会一直生成到自然结束或 {@code done.await} 的 305s 超时 —— 白烧推理 token，
     * 还独占一个 {@code streamExecutor} 线程（流式并发的稀缺资源）。
     *
     * {@code cancelByTraceId} 对 null / 未知 traceId 安全返回 false，重复调用幂等。
     */
    private void cancelUpstream(String tag, StreamTerminalPort port) {
        try {
            boolean broken = pythonAgentClient.cancelByTraceId(port.traceId());
            log.info("[{}] 调用方已断开，模型侧已断流={} traceId={}", tag, broken, port.traceId());
        } catch (Exception ex) {
            // 断流失败不影响终态（已经写过），只记一条，别让收尾逻辑再抛
            log.warn("[{}] 断流失败（终态已写）traceId={}", tag, port.traceId(), ex);
        }
    }

    private String str(Map<String, Object> data, String key) {
        if (data == null) {
            return null;
        }
        Object v = data.get(key);
        return v == null ? null : String.valueOf(v);
    }

    /**
     * 取整数业务码，缺失/非法时用兜底值。
     *
     * 上游发的是 JSON number，反序列化到 Map 后可能是 Integer / Long，
     * 也可能因为上游改写成字符串而变成 String，三种都认。
     */
    private int intCode(Map<String, Object> data, String key, int fallback) {
        if (data == null) {
            return fallback;
        }
        Object v = data.get(key);
        if (v instanceof Number n) {
            return n.intValue();
        }
        if (v != null) {
            try {
                return Integer.parseInt(String.valueOf(v).trim());
            } catch (NumberFormatException ignored) {
                // 非数字：上游发了个奇怪的码，用兜底值而不是抛出去打断收尾
            }
        }
        return fallback;
    }

    /**
     * 该 token 帧是否为推理模型的思考过程。
     *
     * 兼容布尔 true 与字符串 "true"：反序列化到 {@code Map<String,Object>}
     * 时值类型取决于上游怎么写。
     */
    private boolean isReasoning(Map<String, Object> data) {
        if (data == null) {
            return false;
        }
        Object v = data.get("reasoning");
        return Boolean.TRUE.equals(v) || "true".equals(String.valueOf(v));
    }

    /**
     * 提取上游失败详情，拼成一行可读文本；没有则返回 null。
     *
     * Python 把厂商原始响应体放在 {@code detail} 里（见 app/errors.py 的
     * {@code AgentError.to_payload}）。这里只取两个已知键，不整包序列化：
     * 一是避免把未知结构原样泄进日志，二是这两个键已够定位
     * 「哪家、什么状态、request_id 是多少」。
     */
    private String upstreamDetail(Map<String, Object> data) {
        if (data == null || !(data.get("detail") instanceof Map<?, ?> detail)) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        Object status = detail.get("httpStatus");
        if (status != null) {
            sb.append("httpStatus=").append(status);
        }
        Object body = detail.get("upstreamBody");
        if (body != null) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append("upstreamBody=").append(body);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /**
     * 拼出落库用的错误信息：面向用户的那句 + 上游诊断详情。
     *
     * 为什么落库要带详情而 SSE 不带：同一个错误有两个读者。
     * 用户只需要知道「该去充值/换 Key」；而三个月后有人查
     * 「这家厂商到底报了什么」时，需要原文里的 request_id。
     */
    private String persistMessage(String message, String upstream) {
        if (upstream == null || upstream.isEmpty()) {
            return message;
        }
        return message + " | " + upstream;
    }
}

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
 * <p>浏览器入口（{@code /conversations/chat}）与外部 SDK 入口
 * （{@code /internal/agent/sdk-stream}）此前各自复制了一份约 200 行的流执行代码：
 * 三个 SSE 回调、{@code streamTo} 的事件 switch、终态降级三件套、断流收尾。
 * 两份实现已经出现过分叉——同一个「调用方断开」场景，浏览器侧记 ABORTED、
 * SDK 侧记 FAILED + 50201，导致两条链路的失败率无法横向比较。
 *
 * <p>本类只保留「所有入口都一样」的部分。真正的入口差异被收敛成三处：
 * <ul>
 *   <li>{@link StreamTerminalPort} —— 终态写哪里（message / trace 还是只有 trace）</li>
 *   <li>{@link #buildContext} —— 历史消息从哪来（查库 / 调用方自带）</li>
 *   <li>{@link #startFrame} —— start 帧里的 id 是真实值还是 null</li>
 * </ul>
 *
 * <p>不注入任何 conversation 服务：构造参数只有「Python 客户端 + SSE 发布器 +
 * 流式线程池」这三样两个入口都必然有的东西，所以它是可以脱离业务被测的。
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
     * <p>做成函数而不是让执行器去查库：外部 SDK 入口的历史由调用方随请求带来，
     * 不需要也<b>不应该</b>查库（它没有 conversationId）。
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
     * <p>本方法必须在请求线程同步执行完：三张表落库（已由调用方在 prepare 阶段完成）
     * 之后才有 id 可发，放异步线程会让前端先拿到空连接再干等。
     *
     * <p>顺序不可换：三个回调必须在 {@code execute} 之前注册，否则存在
     * 「流已跑完、回调还没挂上」的窗口 —— 此时客户端断开就没人写终态，
     * message 永久 STREAMING、trace 永久 RUNNING。
     *
     * @param tag          日志前缀（{@code chat} / {@code api-chat}），仅用于区分入口
     * @param startFrame   start 帧内容
     * @param context      上下文组装函数，在主循环里调用（会查历史，故不能放请求线程）
     * @param port         终态写入口
     */
    public SseEmitter start(String tag, StartFrame startFrame, ContextBuilder context,
                            StreamTerminalPort port) {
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
            streamExecutor.execute(() -> runLoop(tag, emitter, context, port, outcome));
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
     * <p>铁律②：流式期间【绝不开事务】，整段在异步线程里做 token 内存聚合。
     * 逐帧落库会把一次流式变成上千次写。
     */
    private void runLoop(String tag, SseEmitter emitter, ContextBuilder context,
                         StreamTerminalPort port, StreamOutcome outcome) {
        StringBuilder buffer = new StringBuilder();

        // 🔴 取消句柄必须在外层持有：abort 从另一个线程打断流后，
        //    这里要靠它区分「用户主动停止」与「上游故障」，处理方式完全不同
        StreamCancelHandle[] handle = {StreamCancelHandle.NONE};

        try {
            AgentRunRequestDTO runReq = new AgentRunRequestDTO(context.build(), null, null);

            handle[0] = pythonAgentClient.run(runReq, event -> {
                // 🔴 必须就地兜住：本方法跑在 Reactor 的事件回调里，外面 dispatch()
                //    会用 catch (Exception) 把一切吞掉（它防的是「推 SSE 失败中断流」）。
                //    异常一旦冒出去而 claim 已用掉，就再没有路径写终态 →
                //    message 永久 STREAMING、trace 永久 RUNNING。
                try {
                    dispatch(tag, emitter, event.type(), event.data(), buffer, port, outcome);
                } catch (Exception ex) {
                    log.error("[{}] 事件处理失败，已就地兜住 type={} traceId={}",
                            tag, event.type(), port.traceId(), ex);
                }
            });

            // 🔴 取消后 run() 可能「正常返回」而不是抛异常（dispose 直接结束流），
            //    这条路径走不到下面的 catch，必须在这里补一次收尾，
            //    否则用户点停止后 message 会一直停在 STREAMING
            if (handle[0].isCancelled()) {
                persistPartial(tag, port, buffer);
                // 取消本身就是一种终态：抢下来，避免 finally 的 complete()
                // 触发 onCompletion 再补写一次，打出「SSE 已关闭但未写终态」的假告警
                outcome.claim();
            }
        } catch (BusinessException ex) {
            if (handle[0].isCancelled()) {
                // 🔴 被中断导致的退出不能写 fail：abort() 已把 trace/message 落成 ABORTED，
                //    这里再写会覆盖成 FAILED，用户明明是自己停的，链路却记成故障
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
                // 🔴 reasoning=true 是推理模型的思维链，推给前端显示但绝不累加进 buffer
                //    —— 否则会混进正文落库，用户刷新后看到「思考过程 + 答案」的拼接体。
                //    7 类事件是冻结契约，思维链靠此标记位区分，不新增第 8 类事件。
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
                // 🔴 用 Python 给的 code，不要一律按 50201 兜：
                //    上游能区分 50401（模型超时）与 50000（内部错误），
                //    硬编码会让前端看到的诊断方向是错的。
                int code = intCode(data, "code", ErrorCode.UPSTREAM_ERROR.getCode());
                String msg = str(data, "message");
                ssePublisher.sendError(emitter, code, msg);
                if (outcome.claim()) {
                    port.fail(code, msg);
                }
            }
            default -> log.debug("[{}] 忽略未知事件类型 type={}", tag, type);
        }
    }

    private void onDone(String tag, SseEmitter emitter, Map<String, Object> data,
                        StringBuilder buffer, StreamTerminalPort port, StreamOutcome outcome) {
        AgentRunSummary summary = AgentRunSummary.from(data);
        // 铁律③：终态单事务。可能已被 onError/onTimeout 抢先写过终态，
        // 此时再写会把 ABORTED/FAILED 覆盖成 SUCCEEDED
        if (!outcome.claim()) {
            log.info("[{}] 终态已被回调抢先写入，跳过 finish traceId={}", tag, port.traceId());
            return;
        }

        // 🔴 done 帧必须等终态真的写成功之后再发，不能提前发。
        //    提前发的话，一旦终态降级成 FAILED，前端已经收到 done：
        //    它认为本轮成功（不重试、不提示），后台却记着一条故障，
        //    两边永久不一致，且用户看到的内容和库里存的也对不上。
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
     * <p>🔴 返回值不是装饰：调用方必须据此决定发 {@code done} 还是 {@code error}。
     * 返回 {@code false} 表示「成功终态写失败、已降级写成 FAILED」，
     * 此时若照旧发 done，前端会当作本轮成功——它不重试也不提示，
     * 而后台记的是一条 FAILED，两边永久不一致。
     *
     * @return true = SUCCEEDED 已落库；false = 已降级成 FAILED（或降级也失败）
     */
    private boolean safeSuccess(String tag, StreamTerminalPort port, String text,
                                AgentRunSummary summary) {
        try {
            return port.success(text, summary);
        } catch (Exception ex) {
            log.error("[{}] 成功终态写入失败，转写失败终态 traceId={}", tag, port.traceId(), ex);
            // 🔴 必须 return false，不能 return port.fail(...)：
            //    两个方法的 boolean 语义不同 —— fail 返回「FAILED 是否写成功」，
            //    而本方法要回答的是「SUCCEEDED 是否写成功」。降级成功时 fail 返回 true，
            //    直接透传会让调用方以为成功终态已落库，于是照旧发 done 帧。
            //    降级成不成功，SUCCEEDED 都没写成，一律 false。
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
            log.error("[{}] 🔴 超时终态写入失败，记录将永久悬挂，需人工修复 traceId={}",
                    tag, port.traceId(), ex);
        }
    }

    /**
     * 用户中断后，把已生成的部分落库。
     *
     * <p>stop 线程只改状态、拿不到流线程的聚合缓冲，内容是空的。不管的话，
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
            // 🔴 部分内容写失败不能影响中断本身：用户要的是"停"，不是"存"
            log.warn("[{}] 保存部分内容失败（中断已生效）traceId={}", tag, port.traceId(), ex);
        }
    }

    /**
     * 调用方已经走了，别再让模型白跑。
     *
     * <p>三个 SSE 回调原本只写终态、不断流。于是调用方断开后：前端确实收不到内容了，
     * 但 Reactor 订阅还活着、{@code cancelled} 标志还是 false，模型会一直生成到
     * 自然结束或 {@code done.await} 的 305s 超时 —— 白烧推理 token，
     * 还独占一个 {@code streamExecutor} 线程（流式并发的稀缺资源）。
     *
     * <p>{@code cancelByTraceId} 对 null / 未知 traceId 安全返回 false，重复调用幂等。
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
     * <p>上游发的是 JSON number，反序列化到 Map 后可能是 Integer / Long，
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
     * <p>兼容布尔 true 与字符串 "true"：反序列化到 {@code Map<String,Object>}
     * 时值类型取决于上游怎么写。
     */
    private boolean isReasoning(Map<String, Object> data) {
        if (data == null) {
            return false;
        }
        Object v = data.get("reasoning");
        return Boolean.TRUE.equals(v) || "true".equals(String.valueOf(v));
    }
}

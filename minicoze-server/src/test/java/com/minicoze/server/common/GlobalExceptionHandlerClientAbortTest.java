package com.minicoze.server.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * 客户端提前断开时不能刷 ERROR 日志（N3，2026-10-30）。
 *
 * <h3>防的问题</h3>
 *
 * <p>SSE 流式期间用户关标签页 / 刷新 / 切页 / 断网，服务端下一次
 * {@code emitter.send} 必然写失败。这个 IOException 会冒到兜底
 * {@code @ExceptionHandler(Exception.class)}，打出
 * {@code [ERROR] unhandled exception} + 40 多行 Netty/Tomcat 栈。
 * 真实环境实测（slow 模式收 3 token 后断 TCP）一次断流产生 4~5 条这种 ERROR。
 * 用户正常操作就能触发，生产上是纯噪音，还会把告警阈值刷穿、把真 ERROR 埋掉。
 *
 * <h3>🔴 为什么必须挂 ListAppender 抓日志事件，而不是重定向 System.err</h3>
 *
 * <p>本仓库的 {@code logback-spring.xml} 用 {@code ConsoleAppender}，
 * 它默认写 <b>System.out</b>，不是 System.err。第一版测试重定向了 System.err，
 * 结果所有「日志里不该有 ERROR」的断言<b>全部空转通过</b>——什么都捕获不到，
 * 再错的实现也是绿的。这是「假绿」的又一个变体：不是断言写松了，
 * 而是<b>观测点根本没接上</b>。
 *
 * <p>改用 logback 的 {@link ListAppender} 直接挂到 Logger 上，
 * 拿到的才是真正的 {@link ILoggingEvent}（含 level），与控制台输出无关。
 *
 * <h3>反向验证</h3>
 * <ul>
 *   <li>删掉 {@code @ExceptionHandler({IOException.class, ...})} 那个方法 →
 *       {@link #windowsClientAbortNotLoggedAsError} 必须变红；</li>
 *   <li>让 {@code isClientAbort} 恒返回 false →
 *       {@link #windowsClientAbortNotLoggedAsError} 必须变红。</li>
 * </ul>
 */
@DisplayName("客户端断开不应刷 ERROR 日志")
class GlobalExceptionHandlerClientAbortTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(objectMapper);

    private Logger handlerLogger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void attachAppender() {
        // 🔴 挂 ListAppender 而不是重定向 System.out/err：
        //    ConsoleAppender 的目标流由 logback 决定，重定向容易挂不上，
        //    挂上了也拿不到 level（只能 grep 字符串，脆且读不准）。
        handlerLogger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        appender = new ListAppender<>();
        appender.start();
        handlerLogger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        if (handlerLogger != null && appender != null) {
            handlerLogger.detachAppender(appender);
            appender.stop();
        }
    }

    /** 本类关注的日志：本 handler 记下的、级别 >= WARN 的条目 */
    private List<ILoggingEvent> warningsAndAbove() {
        return appender.list.stream()
                .filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN))
                .collect(Collectors.toList());
    }

    private String describe(List<ILoggingEvent> events) {
        if (events.isEmpty()) {
            return "（没有 WARN 及以上日志）";
        }
        return events.stream()
                .map(e -> e.getLevel() + " " + e.getFormattedMessage())
                .collect(Collectors.joining(" | "));
    }

    // ============================================================
    // 客户端断开：四种真实形态都必须被识别
    // ============================================================

    @Test
    @DisplayName("🔴 Windows 中文 JDK：'你的主机中的软件中止了一个已建立的连接' 必须不记 ERROR")
    void windowsClientAbortNotLoggedAsError() {
        // 这是本机实测抓到的那条消息，一字不差
        IOException ex = new IOException("你的主机中的软件中止了一个已建立的连接。");

        handler.handleClientAbort(ex, new MockHttpServletResponse());

        List<ILoggingEvent> bad = warningsAndAbove();
        assertTrue(bad.isEmpty(),
                "🔴 客户端断开被记成了 WARN/ERROR：用户关标签页就会刷一条 ERROR + 全栈，"
                        + "生产上把告警阈值刷穿、把真 ERROR 埋掉。实际日志=" + describe(bad));
    }

    @Test
    @DisplayName("Linux / CI：'Connection reset by peer' 同样不算故障")
    void connectionResetNotLoggedAsError() {
        handler.handleClientAbort(new IOException("Connection reset by peer"),
                new MockHttpServletResponse());

        List<ILoggingEvent> bad = warningsAndAbove();
        assertTrue(bad.isEmpty(),
                "Linux/CI 上的断开消息没被识别。实际日志=" + describe(bad));
    }

    @Test
    @DisplayName("Broken pipe 也是客户端先走（curl 管道被关）")
    void brokenPipeNotLoggedAsError() {
        handler.handleClientAbort(new IOException("Broken pipe"),
                new MockHttpServletResponse());

        List<ILoggingEvent> bad = warningsAndAbove();
        assertTrue(bad.isEmpty(),
                "Broken pipe 没被识别成客户端断开。实际日志=" + describe(bad));
    }

    @Test
    @DisplayName("Spring 6.1 的 AsyncRequestNotUsableException 按类型识别，不看消息")
    void asyncRequestNotUsableRecognizedByType() {
        // 消息故意不含任何关键字：只能靠类型判断，验证类型分支真的在起作用
        handler.handleClientAbort(
                new AsyncRequestNotUsableException("没有任何关键字的消息"),
                new MockHttpServletResponse());

        List<ILoggingEvent> bad = warningsAndAbove();
        assertTrue(bad.isEmpty(),
                "按类型识别失效（是不是只写了消息关键字分支？）。实际日志=" + describe(bad));
    }

    @Test
    @DisplayName("异常被包了一层时仍能识别（沿 cause 链找，不只看最外层）")
    void wrappedClientAbortStillRecognized() {
        // Spring 常把容器异常包一到两层；只看 ex.getMessage() 会漏判
        IOException ex = new IOException("写响应失败",
                new IOException("你的主机中的软件中止了一个已建立的连接。"));

        handler.handleClientAbort(ex, new MockHttpServletResponse());

        List<ILoggingEvent> bad = warningsAndAbove();
        assertTrue(bad.isEmpty(),
                "只看了最外层消息，没沿 cause 链找。实际日志=" + describe(bad));
    }

    // ============================================================
    // 真 IO 故障不能被误吞
    // ============================================================

    @Test
    @DisplayName("🔴 真 IO 故障（不是断开）必须仍然记 ERROR，不能被误吞")
    void realIoFailureStillLoggedAsError() {
        // 磁盘满 / 序列化失败这类必须报出来，否则问题永远查不到
        handler.handleClientAbort(new IOException("No space left on device"),
                new MockHttpServletResponse());

        List<ILoggingEvent> bad = warningsAndAbove();
        assertFalse(bad.isEmpty(),
                "🔴 真 IO 故障被当成客户端断开静默吞掉了：磁盘满这类问题永远查不到。");
        assertTrue(bad.stream().anyMatch(e -> e.getLevel() == Level.ERROR),
                "真 IO 故障只记了 WARN/DEBUG，级别不够。实际日志=" + describe(bad));
    }

    @Test
    @DisplayName("客户端断开时不写响应状态和 body（连接已断，写什么都会二次抛）")
    void clientAbortDoesNotWriteResponse() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.handleClientAbort(new IOException("Connection reset by peer"), response);

        assertEquals(200, response.getStatus(),
                "客户端已断开还去 setStatus(500)，会再抛一次异常");
        assertEquals(0, response.getContentAsByteArray().length,
                "客户端已断开还写 body，会再抛一次异常");
    }
}
package com.minicoze.sdk.util;

import com.minicoze.sdk.model.event.StreamEvent;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SSE 解析的字节级用例。
 *
 * 这层最容易出错的不是业务，而是协议细节：一帧以空行结束、注释行要跳过、
 * 冒号后那个空格可有可无、CRLF 与 LF 都要认、中文不能被按字节截断。
 * 这些一旦错了，表现是「偶发解析失败」或「流式回答少了几个字」，很难从日志看出来。
 */
class SseReaderTest {

    @Test
    void parsesFrameWithoutSpaceAfterColon() throws Exception {
        StreamEvent event = firstFrame("event:start\ndata:{\"traceId\":\"t1\"}\n\n");

        assertEquals("start", event.type());
        assertEquals("t1", event.text("traceId"));
    }

    @Test
    void parsesFrameWithSpaceAfterColon() throws Exception {
        StreamEvent event = firstFrame("event: token\ndata: {\"delta\":\"你好\"}\n\n");

        assertEquals("token", event.type());
        assertEquals("你好", event.text("delta"), "冒号后的单个空格必须被去掉，但内容里的空格不能动");
    }

    @Test
    void supportsCrLfLineEndings() throws Exception {
        StreamEvent event = firstFrame("event:done\r\ndata:{\"totalTokens\":9}\r\n\r\n");

        assertEquals("done", event.type());
        assertEquals(9, event.data().path("totalTokens").asInt());
    }

    @Test
    void skipsCommentLinesUsedAsHeartbeat() throws Exception {
        StreamEvent event = firstFrame(":heartbeat\n:keep-alive\nevent:token\ndata:{\"delta\":\"a\"}\n\n");

        assertEquals("token", event.type());
    }

    @Test
    void joinsMultiLineDataWithNewline() throws Exception {
        StreamEvent event = firstFrame("event:token\ndata:{\"delta\":\"a\",\ndata:\"seq\":1}\n\n");

        assertEquals("token", event.type());
        assertEquals("a", event.text("delta"));
        assertEquals(1, event.data().path("seq").asInt());
    }

    @Test
    void keepsChineseTextIntact() throws Exception {
        StreamEvent event = firstFrame("event:token\ndata:{\"delta\":\"这是中文，不能乱码\"}\n\n");

        assertEquals("这是中文，不能乱码", event.text("delta"));
    }

    @Test
    void returnsNullAfterStreamEnds() throws Exception {
        try (SseReader reader = reader("event:done\ndata:{}\n\n")) {
            assertNotNull(reader.next());
            assertNull(reader.next(), "流结束后必须返回 null，否则调用方会死循环");
        }
    }

    @Test
    void flushesHalfFrameAtEof() throws Exception {
        // 服务端异常断流：最后一帧只有数据没有结尾空行，也要交出去
        try (SseReader reader = reader("event:token\ndata:{\"delta\":\"末尾\"}")) {
            StreamEvent event = reader.next();

            assertNotNull(event);
            assertEquals("token", event.type());
            assertTrue(event.raw().contains("末尾"));
        }
    }

    private StreamEvent firstFrame(String payload) throws Exception {
        try (SseReader reader = reader(payload)) {
            StreamEvent event = reader.next();
            assertNotNull(event);
            return event;
        }
    }

    private SseReader reader(String payload) {
        return new SseReader(new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8)));
    }
}

package com.minicoze.sdk.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.sdk.model.event.StreamEvent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 极简 SSE 解析器：把 InputStream 切成一个个 {@link StreamEvent}。
 *
 * <p>只处理本项目用得到的字段（event / data），id / retry 一律忽略。
 *
 * <p>⚠️ 三个必须处理的协议细节：
 * <ul>
 *   <li><b>空行</b>才是一帧的结束（不是按 event 切）</li>
 *   <li>以 <b>{@code :}</b> 开头的是注释行（服务端 15s 一次心跳 {@code :heartbeat}），必须跳过</li>
 *   <li>{@code data:} 后面可能跟一个空格，要去掉，否则 JSON 解析失败</li>
 * </ul>
 */
public final class SseReader implements AutoCloseable {

    private final BufferedReader reader;

    public SseReader(InputStream in) {
        // 服务端 Content-Type 是 text/event-stream;charset=UTF-8，固定按 UTF-8 读
        this.reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    /**
     * 读下一帧。
     *
     * @return 下一帧；流结束返回 {@code null}
     */
    public StreamEvent next() throws IOException {
        String event = null;
        StringBuilder data = null;

        String line;
        while ((line = reader.readLine()) != null) {

            // ① 空行 = 一帧结束
            if (line.isEmpty()) {
                if (event != null || data != null) {
                    return build(event, data);
                }
                continue;   // 连着多个空行，跳过
            }

            // ② 注释行（心跳），跳过
            if (line.charAt(0) == ':') {
                continue;
            }

            if (line.startsWith("event:")) {
                event = value(line, 6);
            } else if (line.startsWith("data:")) {
                if (data == null) {
                    data = new StringBuilder();
                } else {
                    // 规范：多行 data 用 \n 拼接
                    data.append('\n');
                }
                data.append(value(line, 5));
            }
            // id: / retry: / 其它字段：本项目不用，忽略
        }

        // ③ EOF 时如果还有半帧，也要交出去（服务端异常断流的情况）
        return (event != null || data != null) ? build(event, data) : null;
    }

    private StreamEvent build(String event, StringBuilder data) throws IOException {
        String raw = data == null ? "" : data.toString();
        JsonNode node = raw.isEmpty() ? null : Json.MAPPER.readTree(raw);
        return new StreamEvent(event, node, raw);
    }

    /**
     * 取冒号后面的值，只去掉一个前导空格（保留缩进，避免破坏 JSON 里的字符串）
     */
    private static String value(String line, int prefixLength) {
        String v = line.substring(prefixLength);
        return v.startsWith(" ") ? v.substring(1) : v;
    }

    @Override
    public void close() throws IOException {
        reader.close();
    }
}

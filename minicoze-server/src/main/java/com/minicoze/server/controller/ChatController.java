package com.minicoze.server.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.Result;
import com.minicoze.server.dto.ChatRequestDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * 对话占位接口（POST /api/chat、POST /api/chat/stream）。
 * <p>本阶段不调用 Python AI 服务、不接任何模型：流式实现直接发固定事件序列，
 * WebClient Bean 保持未使用状态，仅用于后续接入。
 */
@Tag(name = "对话（占位）", description = "骨架阶段占位接口：不调用 Python AI 服务、不接任何模型")
@RestController
@RequestMapping("/chat")
public class ChatController {

    /** SSE 响应头要求：Content-Type: text/event-stream; charset=UTF-8 */
    private static final MediaType TEXT_EVENT_STREAM_UTF8 =
            new MediaType("text", "event-stream", StandardCharsets.UTF_8);

    private final ObjectMapper objectMapper;

    public ChatController(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 同步对话占位：单对象统一返回 data: null */
    @Operation(summary = "同步对话（占位）", description = "固定返回 data: null")
    @PostMapping
    public Result<Void> chat(@RequestBody(required = false) ChatRequestDTO request) {
        return Result.success(null);
    }

    /** 流式对话占位：固定 3 帧 message + 1 帧 done */
    @Operation(summary = "流式对话（SSE 占位）",
            description = "固定发送 3 帧 message + 1 帧 done；响应头 text/event-stream;charset=UTF-8、"
                    + "Cache-Control: no-cache、X-Accel-Buffering: no")
    @PostMapping("/stream")
    public ResponseEntity<Flux<ServerSentEvent<String>>> stream(
            @RequestBody(required = false) ChatRequestDTO request) {
        List<ServerSentEvent<String>> frames = new ArrayList<>();
        for (int index = 1; index <= 3; index++) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("delta", "占位文本 " + index);
            frames.add(frame("message", Result.success(data)));
        }
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("finishReason", "stop");
        frames.add(frame("done", Result.success(done)));

        return ResponseEntity.ok()
                .contentType(TEXT_EVENT_STREAM_UTF8)
                .cacheControl(CacheControl.noCache())
                // 反向代理必须关闭缓冲（Nginx 侧同时配置 proxy_buffering off）
                .header("X-Accel-Buffering", "no")
                .body(Flux.fromIterable(frames));
    }

    /** 统一 SSE 帧：使用标准 event: 字段，data 为统一 JSON 结构字符串 */
    private ServerSentEvent<String> frame(String event, Result<?> payload) {
        return ServerSentEvent.<String>builder()
                .event(event)
                .data(toJson(payload))
                .build();
    }

    private String toJson(Result<?> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            // error 帧结构：{"code":50000,"message":"internal error","data":null}
            return "{\"code\":50000,\"message\":\"internal error\",\"data\":null}";
        }
    }
}

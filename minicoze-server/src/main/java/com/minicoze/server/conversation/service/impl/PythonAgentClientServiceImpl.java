package com.minicoze.server.conversation.service.impl;

import java.io.BufferedReader;
import java.time.Duration;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentStreamEvent;
import com.minicoze.server.config.HttpClientConfig;
import com.minicoze.server.conversation.dto.AgentRunRequestDTO;
import com.minicoze.server.conversation.service.PythonAgentClientService;
import com.minicoze.server.security.TraceIdContext;

/** {@link PythonAgentClientService} 实现。 */
@Service
public class PythonAgentClientServiceImpl implements PythonAgentClientService {

    private static final Logger log = LoggerFactory.getLogger(PythonAgentClientServiceImpl.class);

    private final WebClient webClient;
    private final ObjectMapper objectMapper;

    public PythonAgentClientServiceImpl(WebClient aiWebClient, ObjectMapper objectMapper) {
        this.webClient = aiWebClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public void run(AgentRunRequestDTO request, Consumer<AgentStreamEvent> onEvent) {
        Duration timeout = Duration.ofSeconds(request.timeoutSecondsOrDefault());

        // 🔴 NDJSON（一行一个 JSON），不是 SSE（无 event:/data: 前缀）。
        // bodyToFlux(String.class) 按行切分，混淆两种格式会导致解析全失败且日志看不出原因。
        try {
            webClient.post()
                    .uri(HttpClientConfig.AI_AGENT_RUN_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_NDJSON)
                    .bodyValue(request)
                    .retrieve()
                    .bodyToFlux(String.class)
                    .timeout(timeout)
                    .doOnNext(line -> dispatch(line, onEvent))
                    .blockLast(timeout);

            log.info("[chat] Python 流式正常结束 traceId={}", TraceIdContext.get());
        } catch (WebClientResponseException ex) {
            // Python 返回了非 2xx：4xx 多半是内部令牌不对，5xx 是它自己崩了
            log.error("[chat] Python 返回异常 status={} traceId={}",
                    ex.getStatusCode(), TraceIdContext.get());
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "Agent 服务返回异常（HTTP " + ex.getStatusCode().value() + "）");
        } catch (WebClientRequestException ex) {
            log.error("[chat] Python 不可达 traceId={}", TraceIdContext.get(), ex);
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "Agent 服务不可达");
        } catch (RuntimeException ex) {
            // 🔴 Reactor 的 timeout() 与流中断都抛 RuntimeException（前者是
            // IllegalStateException 包裹的 TimeoutException），从类型上无法区分，
            // 故统一按「超时或中断」处理，原异常完整留在日志里供排查
            log.error("[chat] Python 流式超时或中断（上限 {}s）traceId={}",
                    request.timeoutSecondsOrDefault(), TraceIdContext.get(), ex);
            throw new BusinessException(ErrorCode.AGENT_TIMEOUT);
        }
    }

    /** 解析一行并回调。解析失败或回调抛异常都不中断流 */
    private void dispatch(String line, Consumer<AgentStreamEvent> onEvent) {
        JsonNode node = parse(line);
        if (node == null) {
            return;
        }
        String type = node.path("type").asText(null);
        if (type == null || type.isBlank()) {
            return;
        }
        AgentStreamEvent event = new AgentStreamEvent(type,
                objectMapper.convertValue(node.path("data"), java.util.Map.class));
        try {
            onEvent.accept(event);
        } catch (Exception ex) {
            // 🔴 推 SSE 失败不能中断流——用户已经看到的内容会突然断掉，
            // 且日志里是一条看不懂的栈
            log.warn("[chat] SSE 帧推送失败 traceId={} type={}", TraceIdContext.get(), type, ex);
        }
    }

    private JsonNode parse(String line) {
        if (line == null || line.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(line);
        } catch (Exception ex) {
            // 可能是心跳行或脏数据，跳过即可
            log.warn("[chat] NDJSON 行解析失败已跳过 traceId={} line={}",
                    TraceIdContext.get(), abbreviate(line));
            return null;
        }
    }

    private String abbreviate(String s) {
        return s.length() <= 200 ? s : s.substring(0, 200) + "...";
    }
}
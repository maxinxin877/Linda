package com.minicoze.server.evaluation.support;

import com.minicoze.server.common.http.ChatEndpoints;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模型评估器用的「调一次 LLM 拿文本」客户端。
 *
 * <p>为什么不用模型管理的接口：那边从二期起**不再代调上游**，
 * 只提供 {@link ModelGatewayService#credentials} 下发明文凭据，
 * 调用方自己拼请求（对话上下文压缩也是这套做法）。
 *
 * <p>为什么不用 {@code minicoze.model-service.base-url} 回环：
 * 那是「模型服务」的口子，走它等于同进程再发一次 HTTP，还多一层鉴权。
 * 这里直接打上游，少一跳。
 *
 * <p><b>apiKey 的处置</b>：只在方法内存活，不写日志、不进返回值、不落库。
 */
@Component
public class EvalChatClient {

    private static final Logger log = LoggerFactory.getLogger(EvalChatClient.class);

    /** 打分输出上限：只要一个分数加几句理由，给多了纯浪费 */
    private static final int MAX_TOKENS = 1024;

    private final ModelGatewayService modelGatewayService;
    private final int timeoutMs;

    public EvalChatClient(ModelGatewayService modelGatewayService,
                          @Value("${minicoze.eval.model-evaluator-timeout-ms:60000}") int timeoutMs) {
        this.modelGatewayService = modelGatewayService;
        this.timeoutMs = timeoutMs;
    }

    /**
     * 调一次模型，返回纯文本。
     *
     * <p>抛异常而不是返回 null：调用方（模型评估器）要把失败如实记成
     * 「该评估器对这一条 failed」，吞掉就变成静默的 0 分，比报错更误导。
     *
     * @throws EvalChatException 上游不可达、超时、响应结构不对
     */
    public String complete(String modelId, String prompt) {
        Long modelConfigId = ParseSupport.parseId(modelId, "modelId");
        ModelCredentialsVO cred = modelGatewayService.credentials(modelConfigId);
        String protocol = cred.protocol();

        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        RestClient client = RestClient.builder().requestFactory(factory).build();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cred.modelName());
        if (ChatEndpoints.isAnthropic(protocol)) {
            // Anthropic：system 是顶层字段；max_tokens 必填；显式关 thinking
            // （开着会返回思考块，既费钱又拖慢，打分只要结论）
            body.put("system", prompt);
            body.put("messages", List.of(Map.of("role", "user", "content", "请打分")));
            body.put("max_tokens", MAX_TOKENS);
            body.put("thinking", Map.of("type", "disabled"));
        } else {
            body.put("messages", List.of(Map.of("role", "user", "content", prompt)));
            body.put("max_tokens", MAX_TOKENS);
        }
        // 温度为 0：打分要可复现，同一份回答两次跑出不同分数没法用来做回归
        body.put("temperature", 0);

        RestClient.RequestBodySpec spec = client.post()
                .uri(ChatEndpoints.chatUri(cred.baseUrl(), protocol))
                .header(ChatEndpoints.apiKeyHeaderName(protocol),
                        ChatEndpoints.apiKeyHeaderValue(cred.apiKey(), protocol))
                .contentType(MediaType.APPLICATION_JSON);
        if (ChatEndpoints.isAnthropic(protocol)) {
            spec = spec.header("anthropic-version", ChatEndpoints.ANTHROPIC_VERSION);
        }

        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = spec.body(body).retrieve().body(Map.class);
            String text = extractContent(response, protocol);
            if (text == null || text.isBlank()) {
                throw new EvalChatException("模型返回为空");
            }
            return text;
        } catch (EvalChatException ex) {
            throw ex;
        } catch (Exception ex) {
            // 上游报错原文可能带 key 片段，只记类型与摘要长度
            log.warn("[eval] 模型评估调用失败 modelId={} protocol={} reason={}",
                    modelId, protocol, ex.getClass().getSimpleName());
            throw new EvalChatException("模型调用失败：" + ex.getClass().getSimpleName());
        }
    }

    /**
     * 取响应正文。
     *
     * <p>两套协议结构不同：OpenAI 是 {@code choices[0].message.content}（字符串）；
     * Anthropic 是 {@code content} 块数组，要挑 {@code type=text} 的块拼接
     * （第一块可能是 thinking，直接取第一个会拿到思考内容）。
     */
    @SuppressWarnings("unchecked")
    private String extractContent(Map<String, Object> response, String protocol) {
        if (response == null) {
            return null;
        }
        if (ChatEndpoints.isAnthropic(protocol)) {
            Object blocks = response.get("content");
            if (!(blocks instanceof List<?> list)) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            for (Object block : list) {
                if (block instanceof Map<?, ?> map && "text".equals(map.get("type"))) {
                    Object value = map.get("text");
                    if (value != null) {
                        sb.append(value);
                    }
                }
            }
            return sb.toString();
        }
        Object choices = response.get("choices");
        if (!(choices instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        Object first = list.get(0);
        if (!(first instanceof Map<?, ?> choice)) {
            return null;
        }
        Object message = choice.get("message");
        if (!(message instanceof Map<?, ?> msg)) {
            return null;
        }
        Object content = msg.get("content");
        return content == null ? null : String.valueOf(content);
    }

    /** 模型评估调用失败，由调用方记成该评估结果的 failed */
    public static class EvalChatException extends RuntimeException {
        public EvalChatException(String message) {
            super(message);
        }
    }
}

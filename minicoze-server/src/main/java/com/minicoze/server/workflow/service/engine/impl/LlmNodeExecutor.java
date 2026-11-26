package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import com.minicoze.server.workflow.service.engine.NodeExecutor;
import com.minicoze.server.workflow.service.engine.TransientNodeFailureException;

import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

@Component
public class LlmNodeExecutor implements NodeExecutor {

    private static final Logger log = LoggerFactory.getLogger(LlmNodeExecutor.class);

    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;
    private final ModelGatewayService modelGatewayService;

    @Value("${minicoze.ai.base-url}")
    private String aiBaseUrl;

    /**
     * 调 Python 内部接口用的服务令牌。
     *
     * 🔴 走 Spring 配置（{@code minicoze.internal.token} ← {@code AGENT_INTERNAL_TOKEN}），
     * 不再直接 {@code System.getenv}：环境变量只在进程启动时读得到，
     * 单测与 Spring 上下文里注入不进去，只能靠 IDE 手工配环境变量才能跑通。
     */
    @Value("${minicoze.internal.token:}")
    private String internalToken;

    public LlmNodeExecutor(ObjectMapper objectMapper, ModelGatewayService modelGatewayService) {
        this.objectMapper = objectMapper;
        this.modelGatewayService = modelGatewayService;

        // 🔴 核心修复：设置 RestTemplate 的连接和读取超时，防止下游卡死导致线程耗尽
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        // 连接超时：3 秒（如果连不上 Python 服务，3秒后直接抛异常）
        factory.setConnectTimeout(3000);
        // 读取超时：60 秒（大模型生成通常较慢，但绝不能无限等）
        factory.setReadTimeout(60000);

        this.restTemplate = new RestTemplate(factory);

    }

    @Override
    public String execute(CanvasGraphDTO.Node node, String inputData, String traceId, String agentId) {
        try {
            String prompt = "";
            String systemPrompt = "";
            String modelConfigIdStr = "";

            if (node.getData() != null) {
                if (node.getData().has("userPrompt")) prompt = node.getData().get("userPrompt").asText();
                if (node.getData().has("systemPrompt")) systemPrompt = node.getData().get("systemPrompt").asText();
                if (node.getData().has("modelConfigId")) modelConfigIdStr = node.getData().get("modelConfigId").asText();
            }

            if (prompt == null || prompt.isEmpty()) {
                prompt = inputData;
            }

            if (modelConfigIdStr == null || modelConfigIdStr.isEmpty()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "LLM节点未配置模型ID (modelConfigId)");
            }

            Long modelConfigId = parseModelConfigId(modelConfigIdStr);
            ModelCredentialsVO cred = modelGatewayService.credentials(modelConfigId);

            if (cred == null || cred.apiKey() == null) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "获取模型配置失败，API Key 为空");
            }

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("message", prompt);
            requestBody.put("history", new ArrayList<>());
            requestBody.put("system_prompt", systemPrompt);
            requestBody.put("model", cred.modelName());
            // 🔴 凭据随请求下发，不再让 Python 用自己环境变量里的第二把 key。
            //    之前只传 modelName，Python 用自己的 DEEPSEEK_API_KEY 去调：
            //    模型管理里改 key 对工作流不生效，且 base_url 可能与模型配置指向
            //    不同服务商（实测模型配置是 api.deepseek.com，Python 默认是
            //    阿里云 dashscope），key 会被打到错误地址上。
            //    凭据只在内存里拼进请求体，不落库、不打日志。
            requestBody.put("base_url", cred.baseUrl());
            requestBody.put("api_key", cred.apiKey());

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId);
            headers.set("X-Service-Token", resolveInternalToken());

            log.info("🧠 LLM 节点正在请求 Python，Model: {}, ConfigId: {}, TraceId: {}",
                    cred.modelName(), modelConfigId, traceId);

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);
            String pythonUrl = aiBaseUrl + "/ai/chat";

            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(pythonUrl, entity, Map.class);

            if (response == null || !response.containsKey("reply")) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "Python 服务返回格式错误，缺少 reply 字段");
            }

            String reply = (String) response.get("reply");

            // 🔴 模型输出是「用户内容」：可能含业务数据、个人信息，长度可达数万字符。
            // info 级别只记长度和 traceId（够定位是哪次运行），
            // 完整内容降到 debug —— 默认 INFO 配置下不落盘，排查时按需打开。
            log.info("🤖 大模型返回完成: {} 字符, TraceId: {}",
                    reply == null ? 0 : reply.length(), traceId);
            if (log.isDebugEnabled()) {
                log.debug("🤖 大模型返回内容: {}", reply);
            }

            // token 用量随节点输出一起返回：服务层按节点流水汇总到 workflow_run 的统计列。
            // Python 侧没返回（旧容器）时给 0，不阻断节点执行。
            Map<String, Object> output = new HashMap<>();
            output.put("output", reply);
            output.put("promptTokens", asInt(response.get("prompt_tokens")));
            output.put("completionTokens", asInt(response.get("completion_tokens")));
            output.put("totalTokens", asInt(response.get("total_tokens")));
            output.put("modelCalls", asInt(response.get("model_calls")));
            return objectMapper.writeValueAsString(output);

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("LLM 节点执行失败, traceId: {}", traceId, e);
            // 传输层抖动（连不上 Python、读超时）与上游 5xx 属于「重试可能成功」，
            // 交给引擎按节点 maxRetries 决定是否重试；其余异常保持原语义
            if (isTransient(e)) {
                throw new TransientNodeFailureException(ErrorCode.INTERNAL_ERROR,
                        "LLM 节点执行失败: " + e.getMessage());
            }
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "LLM 节点执行失败: " + e.getMessage());
        }
    }

    /**
     * 判断异常是否属于传输层/上游临时故障。
     *
     * 只认这两类：连不上或读超时（ResourceAccessException 的常见子类），
     * 以及 Python 侧回了 5xx（HttpServerErrorException）。4xx 是请求本身有问题，
     * 重试只会得到同样的结果，还要再烧一次 token。
     */
    private boolean isTransient(Exception e) {
        if (e instanceof org.springframework.web.client.ResourceAccessException) {
            return true;
        }
        if (e instanceof org.springframework.web.client.HttpServerErrorException) {
            return true;
        }
        return e.getCause() instanceof org.springframework.web.client.ResourceAccessException;
    }

    @Override
    public String getType() {
        return "llm";
    }

    /**
     * 取内部通道令牌。
     *
     * 未配置时返回空串并打一条 warn，而不是抛异常：令牌缺失是部署配置问题，
     * 该在启动期由 {@code InternalTokenProperties#validate} 拦住（当前尚未接线，
     * 属已知遗留）；业务节点这里只保证「不把 null 塞进请求头」，
     * 让下游按正常 401 失败，而不是在拼 header 时抛一个无从下手的 NPE。
     */
    private String resolveInternalToken() {
        if (internalToken == null || internalToken.isBlank()) {
            log.warn("内部通道令牌未配置（minicoze.internal.token / AGENT_INTERNAL_TOKEN），"
                    + "调用 Python 内部接口预计返回 401");
            return "";
        }
        return internalToken;
    }

    /**
     * 解析画布上的 modelConfigId。
     *
     * 节点配置是前端传上来的 JSON，{@code modelConfigId} 完全可能是
     * "abc"、"" 之外的空格串、甚至对象（{@code asText()} 拿到 "null"）。
     * 直接 {@code Long.parseLong} 会抛 NumberFormatException，被本类的
     * 兜底 catch 翻译成 50000「服务内部错误」—— 明明是用户配置错了，
     * 却报成服务端故障，前端也拿不到可操作的提示。
     * 这里显式转成 40000 参数错误。
     */
    private static Long parseModelConfigId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "LLM节点未配置模型ID (modelConfigId)");
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "LLM节点 modelConfigId 格式非法（应为整数）: " + raw);
        }
    }

    /** 宽松取整：Python 返回可能是 Integer / Long / null，缺省按 0 处理 */
    private static int asInt(Object value) {        if (value == null) {
            return 0;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
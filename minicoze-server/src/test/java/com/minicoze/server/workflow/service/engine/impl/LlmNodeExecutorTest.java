package com.minicoze.server.workflow.service.engine.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;

class LlmNodeExecutorTest {
    @Test
    void loadsModelCredentialsByIdAndUsesConfiguredModelName() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        ModelGatewayService modelGateway = mock(ModelGatewayService.class);
        RestTemplate restTemplate = mock(RestTemplate.class);
        LlmNodeExecutor executor = new LlmNodeExecutor(objectMapper, modelGateway);
        ReflectionTestUtils.setField(executor, "restTemplate", restTemplate);
        ReflectionTestUtils.setField(executor, "aiBaseUrl", "http://ai-service");

        when(modelGateway.credentials(1900000000000002001L)).thenReturn(
                new ModelCredentialsVO(
                        "1900000000000002001",
                        "deepseek-v4-pro",
                        // modelType：基础 D 在 V2.9 后新增的第三参，供调用方做类型防绕过校验。
                        // 本用例走的是 LLM 节点，类型必须是 chat
                        "chat",
                        // protocol：基础 D 在 V2.9.1 后新增的第四参（openai / anthropic）。
                        // 本用例走 /chat/completions 固定路径，填 openai。
                        // 🔴 临时编译修复：补齐的是 modelmanagement 侧加字段造成的构造器不匹配，
                        // 属 workflow 模块，请模块 owner 复核后保留或改回。
                        "openai",
                        "https://configured.example/v1",
                        "test-api-key"));
        when(restTemplate.postForObject(
                eq("http://ai-service/ai/chat"), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(Map.of("reply", "ok"));

        CanvasGraphDTO.Node node = new CanvasGraphDTO.Node();
        node.setId("llm-node");
        node.setType("llm");
        ObjectNode data = objectMapper.createObjectNode();
        data.put("modelConfigId", "1900000000000002001");
        data.put("model", "deepseek-v4-pro");
        data.put("userPrompt", "hello");
        node.setData(data);

        // execute 新增了 agentId 参数（工作流 LLM 节点回传 usage 时需要它做归属）。
        // 本用例传 null：它验的是「按 modelConfigId 加载凭据」，agentId 不参与该路径。
        String output = executor.execute(node, "{}", "trace-test", null);

        verify(modelGateway).credentials(1900000000000002001L);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> request =
                ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForObject(
                eq("http://ai-service/ai/chat"), request.capture(), eq(Map.class));
        assertThat(request.getValue().getBody())
                .containsEntry("model", "deepseek-v4-pro");
        assertThat(objectMapper.readTree(output).path("output").asText()).isEqualTo("ok");
    }
}

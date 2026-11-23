package com.minicoze.server.workflow.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;

import static org.junit.jupiter.api.Assertions.*;

public class WorkflowServiceTest {

    private WorkflowServiceImpl workflowService;
    private ObjectMapper objectMapper;

    @BeforeEach
    public void setUp() {
        objectMapper = new ObjectMapper();
        workflowService = new WorkflowServiceImpl(null, null, null, null, objectMapper, null, null);
    }

    @Test
    @DisplayName("边界测试：传入 JSON 数组结构应抛出参数异常")
    public void testValidateInputSchema_WhenNotObject_ShouldThrowException() throws Exception {
        JsonNode invalidSchema = objectMapper.readTree("[{\"type\": \"string\"}]");
        var method = WorkflowServiceImpl.class.getDeclaredMethod("validateInputSchema", JsonNode.class);
        method.setAccessible(true);

        InvocationTargetException exception = assertThrows(InvocationTargetException.class, () -> {
            method.invoke(workflowService, invalidSchema);
        });
        Throwable cause = exception.getCause();
        assertTrue(cause instanceof BusinessException);
        assertTrue(cause.getMessage().contains("inputSchema 必须是 JSON 对象"));
    }

    @Test
    @DisplayName("边界测试：Schema 的 type 不是 object 应抛出参数异常")
    public void testValidateInputSchema_WhenTypeIsNotObject_ShouldThrowException() throws Exception {
        JsonNode invalidTypeSchema = objectMapper.readTree("{\"type\": \"array\"}");
        var method = WorkflowServiceImpl.class.getDeclaredMethod("validateInputSchema", JsonNode.class);
        method.setAccessible(true);

        InvocationTargetException exception = assertThrows(InvocationTargetException.class, () -> {
            method.invoke(workflowService, invalidTypeSchema);
        });
        Throwable cause = exception.getCause();
        assertTrue(cause instanceof BusinessException);
        assertTrue(cause.getMessage().contains("inputSchema.type 只能是 object"));
    }

    @Test
    @DisplayName("正常测试：合法的 Schema 应顺利通过校验")
    public void testValidateInputSchema_WhenValid_ShouldNotThrowException() throws Exception {
        JsonNode validSchema = objectMapper.readTree("{\"type\": \"object\", \"properties\": {\"city\": {\"type\": \"string\"}}}");
        var method = WorkflowServiceImpl.class.getDeclaredMethod("validateInputSchema", JsonNode.class);
        method.setAccessible(true);

        assertDoesNotThrow(() -> {
            try {
                method.invoke(workflowService, validSchema);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    @Test
    @DisplayName("空值兜底：传入 null 不应触发空指针异常")
    public void testValidateInputSchema_WhenNull_ShouldNotThrowException() throws Exception {
        var method = WorkflowServiceImpl.class.getDeclaredMethod("validateInputSchema", JsonNode.class);
        method.setAccessible(true);

        assertDoesNotThrow(() -> {
            try {
                method.invoke(workflowService, new Object[]{null});
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    @Test
    @DisplayName("异常防御：超长报错文本应被安全截断至 1000 字符")
    public void testTruncateMsg_WhenExceedsLimit_ShouldBeTruncated() throws Exception {
        StringBuilder longMsgBuilder = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            longMsgBuilder.append("I/O error on POST request for http://localhost:8000/ai/tools/test/invoke: Read timed out. ");
        }
        String longMsg = longMsgBuilder.toString();

        var method = WorkflowServiceImpl.class.getDeclaredMethod("truncateMsg", String.class);
        method.setAccessible(true);

        String truncated = (String) method.invoke(workflowService, longMsg);

        assertNotNull(truncated);
        assertEquals(1000, truncated.length());
        assertTrue(longMsg.startsWith(truncated));
    }
}
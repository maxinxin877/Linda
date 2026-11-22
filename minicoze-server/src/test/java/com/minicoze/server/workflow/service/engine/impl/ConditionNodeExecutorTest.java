package com.minicoze.server.workflow.service.engine.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 判断节点五种比较方式的回归测试。
 *
 * <p>为什么值得单独测：条件是「用户自己写的、跑起来才发现错」的配置，
 * 而这五种语义里有一半是边界问题（空 left、非数字、大小写、空格）。
 * 这些口径已写进前端契约文档，测试就是那张文档的可执行版本 ——
 * 谁改 evaluate() 里的判断，这里必须跟着红。
 */
class ConditionNodeExecutorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ConditionNodeExecutor executor = new ConditionNodeExecutor(objectMapper);

    private CanvasGraphDTO.Node node(String left, String op, String right) {
        CanvasGraphDTO.Node node = new CanvasGraphDTO.Node();
        node.setId("cond_1");
        node.setType("condition");
        ObjectNode data = objectMapper.createObjectNode();
        if (left != null) data.put("left", left);
        if (op != null) data.put("op", op);
        if (right != null) data.put("right", right);
        node.setData(data);
        return node;
    }

    private boolean matched(CanvasGraphDTO.Node node) {
        try {
            JsonNode output = objectMapper.readTree(executor.execute(node, "{}", "trace-test", null));
            return "true".equals(output.get("branch").asText());
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void contains区分大小写且按子串匹配() {
        assertTrue(matched(node("我要退款", "contains", "退款")));
        assertTrue(matched(node("我要退款，但是我不想退货", "contains", "退款")));
        // 「退货」不含「退款」：这正是演示里要展示的精确子串语义
        assertEquals(false, matched(node("退货怎么弄", "contains", "退款")));
        assertEquals(false, matched(node("REFUND please", "contains", "退款")));
    }

    @Test
    void equals去空格但区分大小写() {
        assertTrue(matched(node("  yes  ", "equals", "yes")));
        assertEquals(false, matched(node("Yes", "equals", "yes")));
        // 空 left 一律 false：两个空字段「相等」没有业务意义，只会掩盖配置错误
        assertEquals(false, matched(node("", "equals", "")));
        assertEquals(false, matched(node("   ", "equals", "")));
    }

    @Test
    void notEmpty只看left不看right() {
        assertTrue(matched(node("x", "notEmpty", "随便写什么都不影响")));
        assertEquals(false, matched(node("   ", "notEmpty", "x")));
        assertEquals(false, matched(node("", "notEmpty", "x")));
    }

    @Test
    void gt与lt按数字比较() {
        assertTrue(matched(node("100", "gt", "50")));
        assertEquals(false, matched(node("50", "gt", "100")));
        assertTrue(matched(node("1.5", "lt", "2")));
        // 相等时两侧都为 false
        assertEquals(false, matched(node("10", "gt", "10")));
        assertEquals(false, matched(node("10", "lt", "10")));
    }

    @Test
    void 非数字比较判false而不抛错() {
        // 分支判断失败不该让整次运行挂掉，这是刻意的取舍
        assertEquals(false, matched(node("十", "gt", "5")));
        assertEquals(false, matched(node("abc", "lt", "5")));
        assertEquals(false, matched(node("", "gt", "5")));
    }

    @Test
    void op大小写不敏感() {
        assertTrue(matched(node("我要退款", "CONTAINS", "退款")));
        assertTrue(matched(node("100", "GT", "50")));
    }

    @Test
    void 缺少op时报错并给出可选值() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> executor.execute(node("x", null, "y"), "{}", "trace-test", null));
        assertTrue(error.getMessage().contains("缺少比较方式"), "实际: " + error.getMessage());
    }

    @Test
    void 未知op时报错() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> executor.execute(node("x", "startsWith", "y"), "{}", "trace-test", null));
        assertTrue(error.getMessage().contains("不支持的比较方式"), "实际: " + error.getMessage());
    }
}

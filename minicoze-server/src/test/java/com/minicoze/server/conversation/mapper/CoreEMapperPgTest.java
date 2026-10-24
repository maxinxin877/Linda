package com.minicoze.server.conversation.mapper;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 核心 E 三个 Mapper 的**真实 PostgreSQL** 集成测试。
 *
 * <p>🔴 <b>本测试的存在理由是防回归</b>：曾经三个 Mapper 的可空参数都用
 * {@code #{x} IS NULL} 写法，而 JDBC 占位符不带类型信息，
 * PostgreSQL 无法推断类型，直接报：
 * <pre>ERROR: could not determine data type of parameter $2</pre>
 * <p>这类 Bug 在「不连库的纯 Mockito 单测」里<b>永远测不出来</b> —— 必须真连 PG。
 *
 * <p><b>为什么默认跳过、需显式开启</b>：{@code @SpringBootTest} 会拉起 Flyway +
 * Hikari，依赖本机真实 PG 凭据（各人不同），CI 上必然挂。
 * 与 {@code AgentTraceQueryServiceTest} 同样的取舍：让默认测试不依赖外部状态。
 * 本机跑法：
 * <pre>
 * export RUN_PG_INTEGRATION_TEST=true
 * export SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/minicoze
 * export POSTGRES_USER=minicoze
 * export POSTGRES_PASSWORD=***
 * mvn test -Dtest=CoreEMapperPgTest
 * </pre>
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "RUN_PG_INTEGRATION_TEST", matches = "true")
class CoreEMapperPgTest {

    @Autowired
    private MessageMapper messageMapper;

    @Autowired
    private ConversationMapper conversationMapper;

    @Autowired
    private AgentTraceMapper agentTraceMapper;

    @Test
    @DisplayName("MessageMapper.selectPageByConversation：beforeSeq 为 null 不得因类型推断失败")
    void messagePageWithNullCursor() {
        // 随便一个不存在的会话 id —— SQL 若能执行，参数类型推断就没问题
        assertDoesNotThrow(() -> messageMapper.selectPageByConversation(1L, null, 10));
    }

    @Test
    @DisplayName("MessageMapper.selectPageByConversation：beforeSeq 有值时也能执行")
    void messagePageWithCursor() {
        assertDoesNotThrow(() -> messageMapper.selectPageByConversation(1L, 100, 10));
    }

    @Test
    @DisplayName("ConversationMapper：agentId 为 null 与有值时都能执行")
    void conversationListWithNullAndValueAgentId() {
        assertDoesNotThrow(() -> conversationMapper.selectConversationList(1L, null, 10, 0));
        assertDoesNotThrow(() -> conversationMapper.selectConversationList(1L, 1L, 10, 0));
    }

    @Test
    @DisplayName("ConversationMapper.countConversations：agentId 为 null 时能执行")
    void conversationCountWithNullAgentId() {
        long n = conversationMapper.countConversations(1L, null);
        assertEquals(0L, n, "不存在的用户应返回 0");
    }

    @Test
    @DisplayName("AgentTraceMapper.selectTraceList：status 为 null 与有值时都能执行")
    void traceListWithNullAndValueStatus() {
        assertDoesNotThrow(() -> agentTraceMapper.selectTraceList(1L, null, 10, 0));
        assertDoesNotThrow(() -> agentTraceMapper.selectTraceList(1L, "RUNNING", 10, 0));
    }

    @Test
    @DisplayName("AgentTraceMapper：按 traceId 查全字段（内部用）能执行")
    void traceByTraceId() {
        assertDoesNotThrow(() ->
                agentTraceMapper.selectByTraceId("00000000000000000000000000000000"));
    }

    @Test
    @DisplayName("MessageMapper.completeAssistant：token_usage 是 jsonb 列，写 JSON 字符串不得报类型错")
    void completeAssistantWritesJsonb() {
        // 🔴 曾经的 Bug：token_usage 列是 jsonb，入参是 JSON 字符串，
        //    PG 报 "column token_usage is of type jsonb but expression is of type character varying"
        //    → 终态收尾失败 → agent_trace 永远停在 RUNNING。
        //    这里用「不存在的 id」触发 UPDATE（影响 0 行），
        //    足以验证 SQL 的类型转换是否正确 —— 若 CAST 缺失，报错在执行期就会抛。
        assertDoesNotThrow(() -> messageMapper.completeAssistant(
                -1L, "内容", "qwen-plus",
                "{\"promptTokens\":30,\"completionTokens\":12,\"totalTokens\":42}",
                "COMPLETED", 100, 50, null));
    }

    @Test
    @DisplayName("MessageMapper.completeAssistant：tokenUsage 为 null 时也要能执行")
    void completeAssistantWithNullTokenUsage() {
        assertDoesNotThrow(() -> messageMapper.completeAssistant(
                -1L, "内容", null, null, "FAILED", null, null, "出错"));
    }
}

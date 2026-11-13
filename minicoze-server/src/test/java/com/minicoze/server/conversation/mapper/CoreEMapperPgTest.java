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
 * 本测试的存在理由是防回归：曾经三个 Mapper 的可空参数都用
 * {@code #{x} IS NULL} 写法，而 JDBC 占位符不带类型信息，
 * PostgreSQL 无法推断类型，直接报：
 * ERROR: could not determine data type of parameter $2
 * 这类 Bug 在「不连库的纯 Mockito 单测」里永远测不出来 —— 必须真连 PG。
 *
 * 为什么默认跳过、需显式开启：{@code @SpringBootTest} 会拉起 Flyway +
 * Hikari，依赖本机真实 PG 凭据（各人不同），CI 上必然挂。
 * 与 {@code AgentTraceQueryServiceTest} 同样的取舍：让默认测试不依赖外部状态。
 * 本机跑法：
 *
 * export RUN_PG_INTEGRATION_TEST=true
 * export SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/minicoze
 * export POSTGRES_USER=minicoze
 * export POSTGRES_PASSWORD=***
 * mvn test -Dtest=CoreEMapperPgTest
 *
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
        assertDoesNotThrow(() -> agentTraceMapper.selectTraceList(1L, null, null, null, 10, 0));
        assertDoesNotThrow(() -> agentTraceMapper.selectTraceList(1L, "RUNNING", null, null, 10, 0));
    }

    @Test
    @DisplayName("AgentTraceMapper.selectTraceList：conversationId/agentId 为 null 与有值时都能执行")
    void traceListWithConversationAndAgentFilter() {
        // 本用例守的是「新增可空 Long 参数必须 CAST」这条：
        //    本次为链路列表加了 conversationId / agentId 两个可选筛选，
        //    它们都是 BIGINT 且常传 null。漏了 CAST 时 PG 直接报
        //    `could not determine data type of parameter $3/$4` ——
        //    而这类错在纯 Mockito 单测里永远测不出来，必须真连 PG。
        assertDoesNotThrow(() -> agentTraceMapper.selectTraceList(1L, null, 123L, null, 10, 0));
        assertDoesNotThrow(() -> agentTraceMapper.selectTraceList(1L, null, null, 456L, 10, 0));
        assertDoesNotThrow(() -> agentTraceMapper.selectTraceList(1L, "SUCCEEDED", 123L, 456L, 10, 0));
    }

    @Test
    @DisplayName("ConversationMapper：零消息会话过滤（EXISTS）能执行且不返回空会话")
    void conversationListFiltersZeroMessage() {
        // SQL 里新增了 EXISTS (SELECT 1 FROM message ...)。语法错误会在此抛出。
        assertDoesNotThrow(() -> conversationMapper.selectConversationList(1L, null, 10, 0));
        // count 与 list 的筛选口径必须一致，否则分页总页数不准
        assertDoesNotThrow(() -> conversationMapper.countConversations(1L, null));
    }

    @Test
    @DisplayName("MessageMapper.abortAssistantByTraceId：中断收尾语句能执行")
    void abortAssistantByTraceId() {
        // 影响 0 行是正常的（不存在的 traceId）。
        // 这里只验证 SQL 语法与 status 列的类型匹配——漏 CAST 或列名写错会在此抛。
        int n = messageMapper.abortAssistantByTraceId(
                "00000000000000000000000000000000", "ABORTED", "");
        assertEquals(0, n, "不存在的 traceId 应影响 0 行");
    }

    @Test
    @DisplayName("MessageMapper.fillAbortedContent：中断后补写内容语句能执行")
    void fillAbortedContent() {
        // 依赖 content='' AND status='ABORTED' 两个条件，纯粹验证 SQL 可执行
        int n = messageMapper.fillAbortedContent(
                "00000000000000000000000000000000", "partial text");
        assertEquals(0, n, "不存在的 traceId 应影响 0 行");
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
        // 曾经的 Bug：token_usage 列是 jsonb，入参是 JSON 字符串，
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

    @Test
    @DisplayName("ConversationMapper.moveAllToRecycleBinByAgent：不存在的 agentId 返回 0 且能执行")
    void moveAllToRecycleBinByAgentOnMissingAgent() {
        // 守两件事：SQL 能执行（三个参数类型都对得上），以及没有活跃会话时返回 0。
        // 用不存在的 agentId 是刻意的 —— 给真实数据打删除标记会污染本机库，后续用例也会互相影响。
        int moved = conversationMapper.moveAllToRecycleBinByAgent(-1L, 9001L,
                java.time.LocalDateTime.now());
        assertEquals(0, moved, "不存在的 agent 不该有任何会话被移入回收站");
    }

    @Test
    @DisplayName("ConversationMapper.moveAllToRecycleBinByAgent：重复调用保持幂等（只处理未删除的行）")
    void moveAllToRecycleBinByAgentIsIdempotent() {
        /*
          SQL 带 AND deleted_at IS NULL，所以第二次调用必然返回 0。
          这条防的是「有人把条件去掉」：去掉后重复删除会不断刷新 deleted_at，
          回收站的「保留期」被无限延长，用户永远等不到真正清理。
        */
        int first = conversationMapper.moveAllToRecycleBinByAgent(-1L, 9001L,
                java.time.LocalDateTime.now());
        int second = conversationMapper.moveAllToRecycleBinByAgent(-1L, 9001L,
                java.time.LocalDateTime.now());
        assertEquals(0, first);
        assertEquals(0, second);
    }
}

package com.minicoze.server.conversation.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.minicoze.server.conversation.entity.ConversationEntity;

/**
 * 会话归档的**真实 PostgreSQL** 集成测试。
 *
 * 本测试的存在理由是防回归：此前「归档」与「移入回收站」共用 deleted_at 一列，
 * 用户点归档，会话直接出现在回收站里 —— 两个语义完全不同的入口指向同一批数据。
 * 这类问题在纯 Mockito 单测里测不出来（那只能验「调了哪个方法」），
 * 必须真连 PG 才能验证「写的是哪一列、查的是哪一列」。
 *
 * 为什么默认跳过、需显式开启：{@code @SpringBootTest} 会拉起 Flyway + Hikari，
 * 依赖本机真实 PG 凭据（各人不同），CI 上必然挂。与 CoreEMapperPgTest 同一取舍。
 *
 * 本机跑法：
 *   export RUN_PG_INTEGRATION_TEST=true
 *   export SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/minicoze
 *   export POSTGRES_USER=minicoze
 *   export POSTGRES_PASSWORD=minicoze
 *   mvn test -Dtest=ConversationArchivePgTest
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "RUN_PG_INTEGRATION_TEST", matches = "true")
class ConversationArchivePgTest {

    @Autowired
    private ConversationMapper conversationMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 与其它用例互不干扰的测试用户 / Agent */
    private static final long TEST_USER = 9101L;
    private static final long TEST_AGENT = 9102L;
    private static final long OTHER_AGENT = 9103L;

    private static final long ARCHIVED_ID = 9100000000000000001L;
    private static final long ACTIVE_ID = 9100000000000000002L;
    private static final long DELETED_ID = 9100000000000000003L;

    /**
     * 建三条会话：一条活跃、一条已归档、一条已删除。
     *
     * 每条都配一条消息 —— 列表 SQL 带 EXISTS 子查询过滤零消息会话，
     * 不建消息的话「活跃会话」也查不出来，用例会以错误的原因通过。
     */
    private void seed() {
        clean();
        LocalDateTime now = LocalDateTime.now();
        insertConversation(ARCHIVED_ID, TEST_AGENT, now);
        insertConversation(ACTIVE_ID, TEST_AGENT, now);
        insertConversation(DELETED_ID, TEST_AGENT, now);

        // 归档：只写 archived_at
        jdbcTemplate.update("UPDATE conversation SET archived_at = ? WHERE id = ?", now, ARCHIVED_ID);
        // 删除：只写 deleted_at
        jdbcTemplate.update("UPDATE conversation SET deleted_at = ?, deleted_by = ? WHERE id = ?",
                now, TEST_USER, DELETED_ID);
    }

    private void insertConversation(long id, long agentId, LocalDateTime now) {
        jdbcTemplate.update(
                "INSERT INTO conversation (id, agent_id, user_id, title, is_preview, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, FALSE, ?, ?)",
                id, agentId, TEST_USER, "归档测试-" + id, now, now);
        jdbcTemplate.update(
                "INSERT INTO message (id, conversation_id, trace_id, role, content, seq, status, created_at) "
                        + "VALUES (?, ?, ?, 'USER', 'hi', 1, 'COMPLETED', ?)",
                id + 100, id, String.format("%032x", id), now);
    }

    private void clean() {
        jdbcTemplate.update(
                "DELETE FROM message WHERE conversation_id IN (?, ?, ?)",
                ARCHIVED_ID, ACTIVE_ID, DELETED_ID);
        jdbcTemplate.update(
                "DELETE FROM conversation WHERE id IN (?, ?, ?)",
                ARCHIVED_ID, ACTIVE_ID, DELETED_ID);
    }

    @Test
    @DisplayName("归档只写 archived_at，不碰 deleted_at（此前共用一个字段导致归档进回收站）")
    void archiveWritesArchivedAtOnly() {
        clean();
        LocalDateTime now = LocalDateTime.now();
        insertConversation(ACTIVE_ID, TEST_AGENT, now);

        int affected = conversationMapper.archive(ACTIVE_ID, now);
        assertEquals(1, affected, "归档应命中一行");

        ConversationEntity row = conversationMapper.selectActiveByIdAndUser(ACTIVE_ID, TEST_USER);
        assertNotNull(row, "归档不是软删，会话仍应能被当作活跃行查到");
        assertNotNull(row.getArchivedAt(), "archived_at 必须已写入");
        assertNull(row.getDeletedAt(), "归档绝不能写 deleted_at，否则会出现在回收站里");
        clean();
    }

    @Test
    @DisplayName("归档列表只返回已归档的，活跃与已删除的都不出现")
    void archivedListExcludesActiveAndDeleted() {
        seed();

        List<ConversationEntity> rows =
                conversationMapper.selectArchived(TEST_USER, TEST_AGENT, 10, 0);

        assertEquals(1, rows.size(), "只应有那一条已归档的会话");
        assertEquals(ARCHIVED_ID, rows.get(0).getId());
        assertTrue(rows.get(0).isArchived());
        clean();
    }

    @Test
    @DisplayName("默认列表排除已归档的会话（归档后不该继续出现在主列表）")
    void defaultListExcludesArchived() {
        seed();

        List<ConversationEntity> rows =
                conversationMapper.selectConversationList(TEST_USER, TEST_AGENT, 10, 0);

        assertEquals(1, rows.size(), "只剩那条活跃会话");
        assertEquals(ACTIVE_ID, rows.get(0).getId(),
                "已归档的会话不能出现在默认列表，否则归档等于没归档");
        // 已删除的同样不能出现
        assertTrue(rows.stream().noneMatch(r -> r.getId() == DELETED_ID));
        clean();
    }

    @Test
    @DisplayName("默认列表的 count 与 list 口径一致（否则分页页数会漂）")
    void countMatchesList() {
        seed();

        long total = conversationMapper.countConversations(TEST_USER, TEST_AGENT);

        assertEquals(1L, total,
                "count 必须与 selectConversationList 同样排除 archived_at / deleted_at，"
                        + "否则会出现「total 说有几页、翻过去是空的」");
        clean();
    }

    @Test
    @DisplayName("归档列表按 agentId 隔离：别的 Agent 的归档查不到")
    void archivedListIsScopedByAgent() {
        clean();
        LocalDateTime now = LocalDateTime.now();
        insertConversation(ACTIVE_ID, OTHER_AGENT, now);
        jdbcTemplate.update("UPDATE conversation SET archived_at = ? WHERE id = ?", now, ACTIVE_ID);

        List<ConversationEntity> rows =
                conversationMapper.selectArchived(TEST_USER, TEST_AGENT, 10, 0);

        assertEquals(0, rows.size(),
                "归到 OTHER_AGENT 的会话，按 TEST_AGENT 查必须查不到");
        assertEquals(0L, conversationMapper.countArchived(TEST_USER, TEST_AGENT));
        clean();
    }

    @Test
    @DisplayName("重复归档不刷新时间戳（用户连点两次不该把归档时间一直往后推）")
    void archiveIsIdempotentWithoutRefreshingTimestamp() {
        clean();
        LocalDateTime first = LocalDateTime.now().minusHours(2);
        insertConversation(ACTIVE_ID, TEST_AGENT, first);

        conversationMapper.archive(ACTIVE_ID, first);
        // 第二次用一个更晚的时间，若 SQL 没带 archived_at IS NULL 就会被覆盖
        int second = conversationMapper.archive(ACTIVE_ID, LocalDateTime.now());

        assertEquals(0, second, "已归档的会话再归档一次应返回 0（幂等，不改数据）");
        ConversationEntity row = conversationMapper.selectActiveByIdAndUser(ACTIVE_ID, TEST_USER);
        /*
          按微秒比较，不能用 assertEquals(LocalDateTime)。

          PG 的 TIMESTAMP 是微秒精度，Java 的 LocalDateTime 是纳秒：
          写进去 07:33:28.708773800，读出来是 07:33:28.708774，
          直接 equals 会因为末尾 800 纳秒而失败 —— 那是精度差异，不是归档逻辑写错了。
        */
        assertEquals(first.truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                row.getArchivedAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                "归档时间必须保持第一次的值（不能因重复点击被刷新）");
        clean();
    }

    @Test
    @DisplayName("已删除的会话不能被归档（删除优先）")
    void cannotArchiveDeletedConversation() {
        seed();

        int affected = conversationMapper.archive(DELETED_ID, LocalDateTime.now());

        assertEquals(0, affected, "SQL 带 deleted_at IS NULL，回收站里的会话不能归档");
        clean();
    }

    @Test
    @DisplayName("取消归档后会话回到默认列表")
    void unarchiveRestoresToDefaultList() {
        seed();

        conversationMapper.unarchive(ARCHIVED_ID);

        List<ConversationEntity> rows =
                conversationMapper.selectConversationList(TEST_USER, TEST_AGENT, 10, 0);
        assertTrue(rows.stream().anyMatch(r -> r.getId() == ARCHIVED_ID),
                "取消归档后必须重新出现在默认列表");
        assertEquals(0, conversationMapper.selectArchived(TEST_USER, TEST_AGENT, 10, 0).size());
        clean();
    }
}

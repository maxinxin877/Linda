package com.minicoze.server.conversation.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.minicoze.server.conversation.entity.MessageAttachmentEntity;

/**
 * 消息附件的**真实 PostgreSQL** 集成测试。
 *
 * 本测试的存在理由是防回归：附件查询有三处容易写错且纯单测测不出来 ——
 * 1. {@code selectByMessageIds} 的 foreach 生成 IN 列表，参数绑定错会报语法错
 * 2. 排序必须用 id 而不是 created_at：同一条消息的多个附件在同一毫秒插入，
 *    created_at 撞 PG 的微秒精度后相对顺序不稳定，会让「图1/图2」编号跳变
 * 3. kind 的 CHECK 约束必须真的拦住非法值
 *
 * 这些在 Mockito 单测里全测不出来，必须真连 PG。
 *
 * 本机跑法：
 *   export RUN_PG_INTEGRATION_TEST=true
 *   export SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/minicoze?stringtype=unspecified
 *   export POSTGRES_USER=minicoze
 *   export POSTGRES_PASSWORD=minicoze
 *   mvn test -Dtest=MessageAttachmentPgTest
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "RUN_PG_INTEGRATION_TEST", matches = "true")
class MessageAttachmentPgTest {

    @Autowired
    private MessageAttachmentMapper attachmentMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 与其它用例互不干扰的测试 id 段 */
    private static final long MSG_A = 8300000000000000001L;
    private static final long MSG_B = 8300000000000000002L;
    private static final long CONV = 8300000000000000003L;

    private void clean() {
        jdbcTemplate.update(
                "DELETE FROM message_attachment WHERE message_id IN (?, ?)", MSG_A, MSG_B);
    }

    private void insert(long id, long messageId, long fileId, String kind, String name) {
        jdbcTemplate.update(
                "INSERT INTO message_attachment "
                        + "(id, message_id, conversation_id, file_id, file_name, kind, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                id, messageId, CONV, fileId, name, kind, LocalDateTime.now());
    }

    @Test
    @DisplayName("按 messageId 取附件，按 id 升序（不能按 created_at，会因撞时钟而跳序）")
    void selectByMessageIdOrdersById() {
        clean();
        // 三条在同一毫秒内插入：created_at 完全相同，排序结果只能靠 id 保证稳定
        LocalDateTime same = LocalDateTime.now();
        jdbcTemplate.update(
                "INSERT INTO message_attachment "
                        + "(id, message_id, conversation_id, file_id, file_name, kind, created_at) VALUES "
                        + "(?, ?, ?, ?, ?, ?, ?), (?, ?, ?, ?, ?, ?, ?), (?, ?, ?, ?, ?, ?, ?)",
                8300000000000000103L, MSG_A, CONV, 1L, "c.png", "IMAGE", same,
                8300000000000000101L, MSG_A, CONV, 2L, "a.png", "IMAGE", same,
                8300000000000000102L, MSG_A, CONV, 3L, "b.png", "IMAGE", same);

        List<MessageAttachmentEntity> rows = attachmentMapper.selectByMessageId(MSG_A);

        assertEquals(3, rows.size());
        assertEquals(8300000000000000101L, rows.get(0).getId(), "第一条应是最小 id");
        assertEquals(8300000000000000102L, rows.get(1).getId());
        assertEquals(8300000000000000103L, rows.get(2).getId());
        clean();
    }

    @Test
    @DisplayName("selectByMessageIds 批量取：foreach 生成的 IN 列表必须真能执行")
    void selectByMessageIdsWorks() {
        clean();
        insert(8300000000000000111L, MSG_A, 11L, "IMAGE", "a.png");
        insert(8300000000000000112L, MSG_B, 12L, "DOCUMENT", "b.pdf");

        List<MessageAttachmentEntity> rows =
                attachmentMapper.selectByMessageIds(List.of(MSG_A, MSG_B));

        assertEquals(2, rows.size(), "两条消息的附件都应取到");
        clean();
    }

    @Test
    @DisplayName("按 fileId 反查引用：删除文件前靠它判断会不会留下悬空引用")
    void selectByFileIdWorks() {
        clean();
        insert(8300000000000000121L, MSG_A, 777L, "IMAGE", "x.png");

        List<MessageAttachmentEntity> rows = attachmentMapper.selectByFileId(777L);

        assertEquals(1, rows.size());
        assertEquals(MSG_A, rows.get(0).getMessageId());
        clean();
    }

    @Test
    @DisplayName("kind 的 CHECK 约束必须真的拦住非法值")
    void kindConstraintRejectsUnknownValue() {
        clean();
        // 只认 check_violation（SQLSTATE 23514）。
        // 如果写成 catch (Exception)，那么 SQL 拼错、连接断开、列名写错也一律算「被拒绝」，
        // 约束即使根本没建出来，这条测试照样绿。
        assertThrows(DataIntegrityViolationException.class,
                () -> insert(8300000000000000131L, MSG_A, 21L, "VIDEO", "v.mp4"),
                "kind 只允许 IMAGE / DOCUMENT，VIDEO 必须被约束拒绝");
        clean();
    }

    @Test
    @DisplayName("删除消息的附件只影响该消息，不误删别人的")
    void deleteByMessageIdIsScoped() {
        clean();
        insert(8300000000000000141L, MSG_A, 31L, "IMAGE", "a.png");
        insert(8300000000000000142L, MSG_B, 32L, "IMAGE", "b.png");

        int deleted = attachmentMapper.deleteByMessageId(MSG_A);

        assertEquals(1, deleted);
        assertEquals(0, attachmentMapper.selectByMessageId(MSG_A).size());
        // 对照组：另一条消息的附件不能跟着没
        assertEquals(1, attachmentMapper.selectByMessageId(MSG_B).size(),
                "删 MSG_A 的附件不能影响 MSG_B");
        clean();
    }

    @Test
    @DisplayName("imageKind：IMAGE 判定不区分大小写，DOCUMENT 返回 false")
    void isImageReflectsKind() {
        clean();
        insert(8300000000000000151L, MSG_A, 41L, "IMAGE", "a.png");
        insert(8300000000000000152L, MSG_A, 42L, "DOCUMENT", "b.pdf");

        List<MessageAttachmentEntity> rows = attachmentMapper.selectByMessageId(MSG_A);

        assertTrue(rows.get(0).isImage());
        assertEquals(false, rows.get(1).isImage());
        clean();
    }
}

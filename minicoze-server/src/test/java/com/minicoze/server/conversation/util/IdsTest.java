package com.minicoze.server.conversation.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 雪花 ID 生成工具测试。
 *
 * <p>🔴 防的是<b>主键重复</b>：团队规范要求「BIGINT 雪花主键，应用层生成，DB 不自增」，
 * 若生成器退化成随机数或固定值，同会话内插多行会撞主键。
 */
class IdsTest {

    @Test
    @DisplayName("生成的 ID 为正数且趋势递增")
    void idsArePositiveAndIncreasing() {
        long prev = Ids.nextId();
        for (int i = 0; i < 100; i++) {
            long next = Ids.nextId();
            assertTrue(next > 0, "ID 应为正数：" + next);
            assertTrue(next > prev, "ID 应趋势递增：" + next + " <= " + prev);
            prev = next;
        }
    }

    @Test
    @DisplayName("🔴 连续生成的 ID 不重复（撞主键会直接插入失败）")
    void idsAreUnique() {
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            long id = Ids.nextId();
            assertTrue(ids.add(id), "ID 重复了：" + id);
        }
        assertEquals(1000, ids.size());
    }

    @Test
    @DisplayName("ID 是 64 位范围内的正数（不是负数或溢出）")
    void idsFitInLong() {
        long id = Ids.nextId();
        assertTrue(id > 0, "ID 应为正：" + id);
        assertTrue(id <= Long.MAX_VALUE, "ID 不应溢出：" + id);
    }
}
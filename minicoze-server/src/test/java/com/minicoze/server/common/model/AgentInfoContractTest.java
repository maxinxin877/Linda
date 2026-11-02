package com.minicoze.server.common.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.RecordComponent;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.common.exception.agent.AgentInfo;

/**
 * AgentInfo 契约测试（2026-10-27）。
 *
 * 防的是「加字段时插错位置导致静默串位」。
 *
 * 实测结论（2026-10-27）：把 createdBy 插到 plugins 之前会因类型不兼容
 * 直接编译失败，所以「错位」这一层编译器已经拦住了。但编译器拦不住
 * ① 字段放在末尾却改错语义（位置对、含义串）；② 将来加同类型字段后互换。
 * 所以这里锁两件事：createdBy 必须在末位且为 Long；字段总数是 13
 * （加字段必须同步改本测试，逼迫改的人想清楚位置）。
 */
class AgentInfoContractTest {

    @Test
    @DisplayName("🔴 createdBy 必须是末位字段（插在中间会与同类型字段静默串位）")
    void createdByIsLastComponent() {
        RecordComponent[] components = AgentInfo.class.getRecordComponents();

        assertEquals(13, components.length,
                "字段数变了：加字段请确认是否该放末尾，并同步更新本测试");
        assertEquals("createdBy", components[components.length - 1].getName(),
                "createdBy 必须在末尾，实际末位是 " + components[components.length - 1].getName());
        assertEquals(Long.class, components[components.length - 1].getType(),
                "createdBy 类型必须是 Long（对应 agent.created_by，BIGINT）");
    }

    @Test
    @DisplayName("按末位传参能取到归属用户（模拟核心 A 的填充姿势）")
    void createdByIsReadableFromLastPosition() {
        AgentInfo info = new AgentInfo(
                7L, "sys", 3L, "deepseek", "deepseek-chat", 0.7, 0.9, 8192, 10,
                List.of(), List.of(), List.of(),
                1900000000000000009L);

        assertEquals(1900000000000000009L, info.createdBy(),
                "末位传参应落到 createdBy，落到别的字段说明位置约定被破坏");
        assertEquals(7L, info.versionId(), "versionId 不应受影响");
        assertEquals(3L, info.modelConfigId(), "modelConfigId 不应受影响");
    }

    @Test
    @DisplayName("createdBy 为 null 时正常构造（本地 dev 通道无 Agent 表，校验须放行而非拒绝）")
    void nullCreatedByIsAllowed() {
        AgentInfo info = new AgentInfo(
                null, "", 1L, null, null, 0.7, null, 8192, null,
                List.of(), List.of(), List.of(), null);

        assertNull(info.createdBy(), "无归属时 createdBy 应为 null，而不是 0 或 -1");
    }
}
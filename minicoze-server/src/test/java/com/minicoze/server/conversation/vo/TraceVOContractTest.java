package com.minicoze.server.conversation.vo;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.conversation.entity.AgentTraceEntity;

/**
 * TraceVO 映射契约测试。
 *
 * 为什么需要：{@code TraceVO.from()} 是**手写的位置参数映射**（record 没法和
 * Entity 自动对字段名），漏映射一个字段不会编译报错，只会让前端拿到 null。
 *
 * 本次就踩过：实体加了 {@code firstReasoningMs}，VO 没跟上，
 * 前端「首响应」恒为空，而任何单测都发现不了——因为没人在测这条链路。
 */
@DisplayName("TraceVO 映射契约")
class TraceVOContractTest {

    private static AgentTraceEntity fullEntity() {
        AgentTraceEntity e = new AgentTraceEntity();
        e.setTraceId("t1");
        e.setAgentId(1L);
        e.setUserId(2L);
        e.setStatus("SUCCEEDED");
        e.setFirstTokenMs(6686);
        e.setFirstReasoningMs(679);
        e.setPrepareCostMs(18);
        e.setCompressCostMs(0);
        e.setDurationMs(42349);
        e.setStartedAt(LocalDateTime.of(2026, 11, 18, 20, 10, 28));
        return e;
    }

    @Test
    @DisplayName("首响应与首答案必须映射成两个不同的值")
    void mapsBothFirstResponseFields() {
        TraceVO vo = TraceVO.from(fullEntity());

        // 🔴 核心断言：这两个值必须**各自独立**映射。
        // 若映射时把 firstReasoningMs 也接了 getFirstTokenMs，
        // 推理模型的思考时间会被完全掩盖，而 UI 上看起来一切正常。
        assertThat(vo.firstReasoningMs()).isEqualTo(679);
        assertThat(vo.firstTokenMs()).isEqualTo(6686);
        assertThat(vo.firstReasoningMs()).isLessThan(vo.firstTokenMs());
    }

    @Test
    @DisplayName("prepare / compress 耗时必须映射")
    void mapsCostFields() {
        TraceVO vo = TraceVO.from(fullEntity());

        assertThat(vo.prepareCostMs()).isEqualTo(18);
        // 0 是合法值（表示未触发压缩），不能被映射成 null
        assertThat(vo.compressCostMs()).isZero();
    }

    @Test
    @DisplayName("未测量的字段保持 null，不填 0")
    void nullStaysNull() {
        AgentTraceEntity e = new AgentTraceEntity();
        e.setTraceId("t2");
        e.setAgentId(1L);
        e.setUserId(2L);
        e.setStatus("RUNNING");

        TraceVO vo = TraceVO.from(e);

        // null = 未知（历史数据），0 = 实测为零。两者混用会让统计偏低
        assertThat(vo.firstReasoningMs()).isNull();
        assertThat(vo.prepareCostMs()).isNull();
        assertThat(vo.compressCostMs()).isNull();
    }
}

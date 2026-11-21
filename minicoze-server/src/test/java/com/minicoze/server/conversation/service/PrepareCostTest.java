package com.minicoze.server.conversation.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.conversation.entity.AgentTraceEntity;

/**
 * prepare / compress 两个耗时埋点的契约测试。
 *
 * 为什么值得测：prepare 跑在请求线程且持会话行锁，这段时间前端
 * **连 start 帧都收不到**，是完全的空白期；压缩在流开始前同步调一次模型，
 * 同样阻塞首字。此前两者都没有任何指标，本次审查里那些「2-6ms」「1-2s」
 * 全是估的（docs/74 第四、五章）。
 *
 * 本测试钉住的是**字段语义**而不是数值：
 * - null = 未测量（历史数据）
 * - 0    = 未发生（本轮没触发压缩）
 * 把两者混为一谈，会让人把「没测」读成「不耗时」，继续在错误方向上优化。
 */
@DisplayName("prepare / compress 耗时埋点契约")
class PrepareCostTest {

    @Test
    @DisplayName("ChatPrepare 承载 prepare 耗时，语义为毫秒整数")
    void chatPrepareCarriesCost() {
        ChatPrepare prep = new ChatPrepare(1L, 2L, 3L, 4L, 5L, 6,
                "trace", false, "hi", "hi", null, 42);

        assertThat(prep.prepareCostMs()).isEqualTo(42);
        assertThat(prep.prepareCostMs()).isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("未测量的耗时为 null，不是 0")
    void unmeasuredIsNullNotZero() {
        AgentTraceEntity e = new AgentTraceEntity();

        // 🔴 关键断言：默认必须是 null。若默认成 0，
        // 历史数据与「实测为 0」就无法区分，统计会系统性低估
        assertThat(e.getPrepareCostMs()).isNull();
        assertThat(e.getCompressCostMs()).isNull();
    }

    @Test
    @DisplayName("0 是合法值：表示本轮未触发压缩，与 null 语义不同")
    void zeroMeansNotTriggered() {
        AgentTraceEntity e = new AgentTraceEntity();
        e.setCompressCostMs(0);

        assertThat(e.getCompressCostMs()).isNotNull();
        assertThat(e.getCompressCostMs()).isZero();
    }

    @Test
    @DisplayName("两个耗时互不影响（不同阶段、不同代码产出）")
    void twoCostsAreIndependent() {
        AgentTraceEntity e = new AgentTraceEntity();
        e.setPrepareCostMs(15);
        e.setCompressCostMs(1800);

        // 分开记的意义：若数值异常，能判断该去优化请求线程还是压缩调用。
        // 合并成一列就失去定位能力
        assertThat(e.getPrepareCostMs()).isEqualTo(15);
        assertThat(e.getCompressCostMs()).isEqualTo(1800);
    }
}

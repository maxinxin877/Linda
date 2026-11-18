package com.minicoze.server.conversation.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * done 帧两个首字指标的解析测试。
 *
 * 为什么值得单独测：这两个字段的语义差异是本轮定案的核心
 * （见 docs/74 第三章）——一个代表「答案开始输出」，一个代表「屏幕上有反应」。
 * 解析写错不会报错，只会让统计静默失真：
 *
 * - 若把 firstReasoningMs 缺失时回落成 ttftMs，则历史数据（没有该字段）
 *   会被伪装成「首响应 == 首答案」，恰恰抹掉了我们想区分的那个差值。
 * - 若两个字段解析到同一个 key，推理模型的优势会被完全掩盖。
 */
@DisplayName("AgentRunSummary 首响应指标解析")
class AgentRunSummaryFirstResponseTest {

    @Test
    @DisplayName("两个字段都下发时，必须解析成两个不同的值")
    void parsesBothFieldsIndependently() {
        Map<String, Object> done = new HashMap<>();
        done.put("ttftMs", 4200);
        done.put("firstReasoningMs", 900);

        AgentRunSummary s = AgentRunSummary.from(done);

        assertThat(s.ttftMs()).isEqualTo(4200);
        assertThat(s.firstReasoningMs()).isEqualTo(900);
        // 对照断言：这个差值是「思考了 3.3s」的证据，不能是同一个数
        assertThat(s.firstReasoningMs()).isLessThan(s.ttftMs());
    }

    @Test
    @DisplayName("老版本 Python 不下发该字段时落 null，不得拿 ttftMs 顶替")
    void missingFieldStaysNull() {
        Map<String, Object> done = new HashMap<>();
        done.put("ttftMs", 3000);

        AgentRunSummary s = AgentRunSummary.from(done);

        assertThat(s.ttftMs()).isEqualTo(3000);
        // 🔴 关键：null 表示「未知」。顶替会把两类指标混为一谈，
        // 让历史数据的统计口径被悄悄改写。
        assertThat(s.firstReasoningMs()).isNull();
    }

    @Test
    @DisplayName("字符串形式的数字也能解析（Python 侧可能给字符串）")
    void parsesStringForm() {
        Map<String, Object> done = new HashMap<>();
        done.put("firstReasoningMs", "1234");

        assertThat(AgentRunSummary.from(done).firstReasoningMs()).isEqualTo(1234);
    }

    @Test
    @DisplayName("非法值不抛异常，落 null（统计字段缺失不能拖垮对话）")
    void malformedValueDoesNotThrow() {
        Map<String, Object> done = new HashMap<>();
        done.put("firstReasoningMs", "not-a-number");

        assertThat(AgentRunSummary.from(done).firstReasoningMs()).isNull();
    }

    @Test
    @DisplayName("empty() 两个指标都是 null，不能填 0")
    void emptySummaryHasNoFirstResponse() {
        AgentRunSummary s = AgentRunSummary.empty();

        // 填 0 会让统计把「没有发生」当成「瞬时响应」
        assertThat(s.ttftMs()).isNull();
        assertThat(s.firstReasoningMs()).isNull();
    }
}

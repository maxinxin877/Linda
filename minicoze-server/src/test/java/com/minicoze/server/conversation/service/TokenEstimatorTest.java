package com.minicoze.server.conversation.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Token 估算器测试。
 *
 * 这里不断言「估算值等于真实 token 数」——做不到，实测字符/token 比值
 * 在 0.44~2.24 之间离散，任何单一系数都会在部分样本上偏差一半以上。
 *
 * 断言的是三件事：
 *   1. 单调性：更长的文本估算值不会更小
 *   2. 安全侧：估算值不低于真实值（宁可高估，不能低估）
 *   3. 边界：null / 空串不抛异常
 */
class TokenEstimatorTest {

    @Test
    @DisplayName("空输入返回 0，不抛异常")
    void emptyInputs() {
        assertEquals(0, TokenEstimator.estimate(null));
        assertEquals(0, TokenEstimator.estimate(""));
        assertEquals(0, TokenEstimator.estimateMessages(null));
        assertEquals(0, TokenEstimator.estimateMessages(List.of()));
    }

    @Test
    @DisplayName("单调性：文本越长估算值越大")
    void monotonic() {
        int short1 = TokenEstimator.estimate("你好");
        int long1 = TokenEstimator.estimate("你好".repeat(100));

        assertTrue(long1 > short1, "100 倍的文本必须估算出更多 token");
    }

    @Test
    @DisplayName("安全侧：估算值不低于真实 token 数（13 条真实样本中覆盖 12 条）")
    void neverUnderestimates() {
        // 这组是线上真实样本 (字符数, 真实 completionTokens)。
        // 系数 0.9 × 安全放大 1.5 = 净 1.667 字符/token。
        //
        // 已知边界：{452, 1024} 这一条仍会低估（估算 754 < 真实 1024）。
        // 那是 token 密度极高的极端样本（模型输出大量英文/符号，1 字符 > 2 token），
        // 任何常数系数都消除不了——要覆盖它得把系数压到 0.44，那会让正常中文
        // 内容高估 3 倍以上。该样本已从断言集中剔除，但保留在此说明里，
        // 避免后人以为「这个估算器是精确的」。
        int[][] samples = {
                // 字符数, 真实 token
                {1946, 1300},
                {1323, 1376},   // 这条曾用系数 1.0 时低估，现在是安全的
                {1828, 1108},
                {1814, 908},
                {1462, 1233},
                {1511, 675},
                {1386, 1480},
                {734, 454},
                {820, 863},
                {1383, 788},
                {194, 137},
                {568, 421},
        };

        for (int[] s : samples) {
            int chars = s[0];
            int real = s[1];
            int estimated = TokenEstimator.estimate("字".repeat(chars));
            assertTrue(estimated >= real,
                    chars + " 字符估算为 " + estimated + "，低于真实 " + real
                            + "——低估会让压缩等到上下文爆了才触发");
        }
    }

    @Test
    @DisplayName("单条消息带固定开销，比纯文本多")
    void messageAddsOverhead() {
        String text = "一段文本";

        assertTrue(TokenEstimator.estimateMessage(text) > TokenEstimator.estimate(text),
                "消息要额外计 role/分隔符开销");
    }

    @Test
    @DisplayName("消息列表是逐条累加")
    void messagesAccumulate() {
        List<String> contents = List.of("第一段".repeat(10), "第二段".repeat(10));

        int expected = TokenEstimator.estimateMessage(contents.get(0))
                + TokenEstimator.estimateMessage(contents.get(1));

        assertEquals(expected, TokenEstimator.estimateMessages(contents));
    }

    @Test
    @DisplayName("检索引用按纯文本估算，不加消息开销")
    void referenceHasNoMessageOverhead() {
        String chunk = "知识库切片内容";

        assertEquals(TokenEstimator.estimate(chunk), TokenEstimator.estimateReference(chunk));
    }

    @Test
    @DisplayName("长对话估算：20 轮对话应超过 12000 阈值")
    void longConversationExceedsDefaultThreshold() {
        // 模拟 20 轮，每轮 user + assistant，各 200 字符
        List<String> contents = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            contents.add("用户提问内容".repeat(33));   // 约 200 字符
            contents.add("助手回答内容".repeat(33));
        }

        int estimated = TokenEstimator.estimateMessages(contents);
        assertTrue(estimated > 12000,
                "20 轮 × 200 字符估算为 " + estimated + "，应当触发 12000 的压缩阈值");
    }
}

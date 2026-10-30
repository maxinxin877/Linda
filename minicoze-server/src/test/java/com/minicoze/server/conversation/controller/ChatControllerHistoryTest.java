package com.minicoze.server.conversation.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.common.exception.AgentRuntimeContext;
import com.minicoze.server.conversation.entity.MessageEntity;

/**
 * 历史消息组装测试（2026-10-24）。
 *
 * 防的是两个真实缺陷：
 * - 历史 USER 消息被全过滤掉：旧判据
 *   {@code !"USER".equals(role) || traceId == null}，对 USER 消息求值 =
 *   {@code false || (traceId == null)}。而每条 USER 消息都带 traceId
 *   （prepare 阶段必设）→ 历史里的 USER 消息一条都进不了上下文，
 *   模型只看得到 assistant 的回答，看不到用户问过什么。
 * - 历史顺序是倒的：{@code pageByConversation} 的 SQL 是
 *   {@code ORDER BY seq DESC}（分页给前端看，最新在前），
 *   直接拿去组装上下文 → 模型看到「先答后问」的对话。
 */
class ChatControllerHistoryTest {

    /**
     * 调被测的私有方法 {@code historyOf}。
     *
     * 走反射：{@code historyOf} 是 Controller 内部逻辑，
     * 不值得为测试放宽可见性。
     */
    @SuppressWarnings("unchecked")
    private List<AgentRuntimeContext.AgentMessage> historyOf(
            List<MessageEntity> rows, int turns, String currentTraceId) throws Exception {
        Method m = ChatController.class.getDeclaredMethod(
                "historyOf", Long.class, int.class, String.class);
        m.setAccessible(true);

        // 造一个只桩了 messageService 的 Controller，其余依赖传 null
        Object controller = newChatController();
        // 用反射把 messageService 替换成返回固定数据的桩
        java.lang.reflect.Field f = ChatController.class.getDeclaredField("messageService");
        f.setAccessible(true);
        f.set(controller, new StubMessageService(rows));

        return (List<AgentRuntimeContext.AgentMessage>) m.invoke(
                controller, 1L, turns, currentTraceId);
    }

    /** 造一个 ChatController 实例（依赖全 null，被测方法只碰 messageService） */
    private Object newChatController() throws Exception {
        Constructor<?> ctor = ChatController.class.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object[] args = new Object[ctor.getParameterCount()];
        return ctor.newInstance(args);
    }

    /** 造一条消息 */
    private MessageEntity msg(int seq, String role, String content, String traceId, String status) {
        MessageEntity e = new MessageEntity();
        e.setSeq(seq);
        e.setRole(role);
        e.setContent(content);
        e.setTraceId(traceId);
        e.setStatus(status);
        return e;
    }

    @Test
    @DisplayName("🔴 历史里的 USER 消息必须保留（旧实现把它们全过滤掉了）")
    void userMessagesAreKept() throws Exception {
        List<MessageEntity> rows = List.of(
                msg(1, "USER", "第一个问题", "trace-old-1", "COMPLETED"),
                msg(2, "ASSISTANT", "第一个回答", "trace-old-1", "COMPLETED"),
                msg(3, "USER", "第二个问题", "trace-old-2", "COMPLETED"),
                msg(4, "ASSISTANT", "第二个回答", "trace-old-2", "COMPLETED"));

        var history = historyOf(rows, 10, "trace-current");

        assertEquals(4, history.size(), "历史 USER 与 ASSISTANT 都应保留：" + history);
        assertEquals("USER", history.get(0).role());
        assertEquals("第一个问题", history.get(0).content());
        assertEquals("ASSISTANT", history.get(1).role());
        assertEquals("第二个问题", history.get(2).content());
    }

    @Test
    @DisplayName("🔴 本轮刚落库的两条占位消息要排除（否则与本轮输入重复）")
    void currentRoundMessagesAreExcluded() throws Exception {
        List<MessageEntity> rows = List.of(
                msg(1, "USER", "老问题", "trace-old", "COMPLETED"),
                msg(2, "ASSISTANT", "老回答", "trace-old", "COMPLETED"),
                // 本轮：prepare 刚落库的 user + assistant 占位
                msg(3, "USER", "本轮问题", "trace-current", "COMPLETED"),
                msg(4, "ASSISTANT", "", "trace-current", "STREAMING"));

        var history = historyOf(rows, 10, "trace-current");

        assertEquals(2, history.size(), "只应留下历史的两条：" + history);
        assertEquals("老问题", history.get(0).content());
        assertEquals("老回答", history.get(1).content());
    }

    @Test
    @DisplayName("🔴 轮数 = 2 时按「条数」查（2 轮 = 4 条 + 本轮占位 2 条）")
    void turnsTranslateToMessageLimit() throws Exception {
        StubMessageService.lastRequestedLimit = -1;
        List<MessageEntity> rows = List.of(
                msg(1, "USER", "q1", "t1", "COMPLETED"),
                msg(2, "ASSISTANT", "a1", "t1", "COMPLETED"),
                msg(3, "USER", "q2", "t2", "COMPLETED"),
                msg(4, "ASSISTANT", "a2", "t2", "COMPLETED"));

        historyOf(rows, 2, "trace-current");

        // 🔴 多查 2 条是给本轮刚落库的占位消息（user + assistant）留位置。
        //    不多查的话 limit 会被本轮占满 → 过滤后历史不足，
        //    表现为「配了 1 轮却一条历史都带不上」。
        assertEquals(6, StubMessageService.lastRequestedLimit,
                "2 轮 = 4 条历史 + 本轮 2 条占位");
    }

    @Test
    @DisplayName("🔴 轮数为 0 时不带任何历史，也不查 DB")
    void zeroTurnsSkipsQuery() throws Exception {
        StubMessageService.lastRequestedLimit = -1;
        StubMessageService.callCount = 0;

        var history = historyOf(List.of(), 0, "trace-current");

        assertTrue(history.isEmpty(), "0 轮应返回空历史");
        assertEquals(0, StubMessageService.callCount, "0 轮不该查 DB");
    }

    @Test
    @DisplayName("🔴 配了 1 轮但历史够时，要真的带得上 1 轮（off-by-N 回归）")
    void oneTurnStillCarriesOneRound() throws Exception {
        // 两轮历史 + 本轮两条占位
        List<MessageEntity> rows = List.of(
                msg(1, "USER", "q1", "t1", "COMPLETED"),
                msg(2, "ASSISTANT", "a1", "t1", "COMPLETED"),
                msg(3, "USER", "q2", "t2", "COMPLETED"),
                msg(4, "ASSISTANT", "a2", "t2", "COMPLETED"),
                msg(5, "USER", "本轮问题", "trace-current", "COMPLETED"),
                msg(6, "ASSISTANT", "", "trace-current", "STREAMING"));

        var history = historyOf(rows, 1, "trace-current");

        // 1 轮 = 2 条 = 最近一轮的 q2 + a2
        assertEquals(2, history.size(), "应带最近 1 轮（2 条）：" + history);
        assertEquals("q2", history.get(0).content());
        assertEquals("a2", history.get(1).content());
    }

    @Test
    @DisplayName("🔴 配 2 轮但只有 1 轮历史时，带得上的就是有的那些")
    void turnsExceedAvailableHistory() throws Exception {
        List<MessageEntity> rows = List.of(
                msg(1, "USER", "q1", "t1", "COMPLETED"),
                msg(2, "ASSISTANT", "a1", "t1", "COMPLETED"),
                msg(3, "USER", "本轮问题", "trace-current", "COMPLETED"),
                msg(4, "ASSISTANT", "", "trace-current", "STREAMING"));

        var history = historyOf(rows, 5, "trace-current");

        assertEquals(2, history.size(), "历史只有 1 轮，带 2 条：" + history);
        assertEquals("q1", history.get(0).content());
    }

    @Test
    @DisplayName("🔴 历史顺序必须按时间正序（模型看到「先问后答」）")
    void historyKeepsChronologicalOrder() throws Exception {
        List<MessageEntity> rows = List.of(
                msg(1, "USER", "q1", "t1", "COMPLETED"),
                msg(2, "ASSISTANT", "a1", "t1", "COMPLETED"),
                msg(3, "USER", "q2", "t2", "COMPLETED"),
                msg(4, "ASSISTANT", "a2", "t2", "COMPLETED"));

        var history = historyOf(rows, 10, "trace-current");

        assertEquals("q1", history.get(0).content());
        assertEquals("a1", history.get(1).content());
        assertEquals("q2", history.get(2).content());
        assertEquals("a2", history.get(3).content());
    }

    // ============================================================
    // P2-1：空内容不进上下文（2026-10-29）
    // ============================================================

    @Test
    @DisplayName("🔴 空的 assistant 历史不得发给模型（Python 侧会真的收下它）")
    void blankAssistantIsDropped() throws Exception {
        // 真实成因：上一轮「还没出 token 就点停止」或「Python 直接报错」，
        // assistant 行留下 content=''。而 Python 侧 runtime.py 的规则是
        //     if not content and msg.role != "ASSISTANT": continue
        // ——空 assistant 不在跳过之列，会被真的发给模型：白烧 token 还让模型困惑。
        // 外部链路的 normalize() 早就有这层过滤，主链路此前漏了。
        List<MessageEntity> rows = List.of(
                msg(1, "USER", "q1", "t1", "COMPLETED"),
                msg(2, "ASSISTANT", "", "t1", "FAILED"),
                msg(3, "USER", "q2", "t2", "COMPLETED"),
                msg(4, "ASSISTANT", "a2", "t2", "COMPLETED"));

        var history = historyOf(rows, 10, "trace-current");

        assertEquals(3, history.size(), "空 assistant 应被丢弃：" + history);
        assertTrue(history.stream().noneMatch(m -> m.content() == null || m.content().isBlank()),
                "历史里仍有空内容：" + history);
        assertEquals("q1", history.get(0).content());
        assertEquals("q2", history.get(1).content());
        assertEquals("a2", history.get(2).content());
    }

    @Test
    @DisplayName("🔴 纯空白的 content 也要丢（blank 不只是 empty）")
    void whitespaceOnlyContentIsDropped() throws Exception {
        List<MessageEntity> rows = List.of(
                msg(1, "USER", "q1", "t1", "COMPLETED"),
                msg(2, "ASSISTANT", "   \n\t ", "t1", "COMPLETED"),
                msg(3, "USER", "q2", "t2", "COMPLETED"),
                msg(4, "ASSISTANT", "a2", "t2", "COMPLETED"));

        var history = historyOf(rows, 10, "trace-current");

        assertEquals(3, history.size(), "纯空白也应视为空：" + history);
    }

    @Test
    @DisplayName("content 为 null 时不能 NPE（DB 允许 null，判空必须在过滤里）")
    void nullContentDoesNotThrow() throws Exception {
        List<MessageEntity> rows = List.of(
                msg(1, "USER", "q1", "t1", "COMPLETED"),
                msg(2, "ASSISTANT", null, "t1", "COMPLETED"));

        var history = historyOf(rows, 10, "trace-current");

        assertEquals(1, history.size(), "null 内容应被过滤而不是抛异常：" + history);
    }

    // ============================================================
    // P2-2：字符预算闸（2026-10-29）
    // ============================================================

    @Test
    @DisplayName("🔴 历史总字符超预算 → 从最近往回保留，且截断点落在 USER 上")
    void oversizedHistoryIsTrimmedByChars() throws Exception {
        // 预算 200_000 字符。3 轮 × 10 万字符 = 30 万，必然超预算。
        // 从后往前加：a3(10万) + q3(10万) = 20 万，正好等于预算 → 不 break；
        // 再加 a2 就 30 万 → break，起点落在 q3（USER）上。
        String chunk = "x".repeat(100_000);
        List<MessageEntity> rows = List.of(
                msg(1, "USER", chunk, "t1", "COMPLETED"),
                msg(2, "ASSISTANT", chunk, "t1", "COMPLETED"),
                msg(3, "USER", chunk, "t2", "COMPLETED"),
                msg(4, "ASSISTANT", chunk, "t2", "COMPLETED"),
                msg(5, "USER", chunk, "t3", "COMPLETED"),
                msg(6, "ASSISTANT", chunk, "t3", "COMPLETED"));

        var history = historyOf(rows, 10, "trace-current");

        int total = history.stream().mapToInt(m -> m.content().length()).sum();
        assertTrue(total <= 200_000, "总字符 " + total + " 超了预算 200000");
        // 🔴 截断点必须落在 USER：从中间切会让模型收到「没有提问的助手自说自话」，
        //    语义错乱，部分上游端点直接 400
        assertEquals("USER", history.get(0).role(),
                "截断后第一条不是 USER，模型会收到半轮对话：" + history.get(0).role());
        assertEquals(2, history.size(), "应保留最近 1 整轮（q3 + a3）：" + history.size());
    }

    @Test
    @DisplayName("🔴 单条就超预算时至少留一条（不能返回空历史）")
    void singleOversizedMessageIsKept() throws Exception {
        // 一条就 30 万字符，超了 20 万预算
        String huge = "y".repeat(300_000);
        List<MessageEntity> rows = List.of(
                msg(1, "USER", huge, "t1", "COMPLETED"),
                msg(2, "ASSISTANT", "短回答", "t1", "COMPLETED"));

        var history = historyOf(rows, 10, "trace-current");

        assertTrue(!history.isEmpty(),
                "单条超预算就返回空历史，会让「有历史却不带」更难排查");
        assertEquals("USER", history.get(0).role(), "起点仍应是 USER");
    }

    @Test
    @DisplayName("预算内不截断（别把正常历史误砍）")
    void historyUnderCharBudgetIsUntouched() throws Exception {
        List<MessageEntity> rows = List.of(
                msg(1, "USER", "q1", "t1", "COMPLETED"),
                msg(2, "ASSISTANT", "a1", "t1", "COMPLETED"),
                msg(3, "USER", "q2", "t2", "COMPLETED"),
                msg(4, "ASSISTANT", "a2", "t2", "COMPLETED"));

        var history = historyOf(rows, 10, "trace-current");

        assertEquals(4, history.size(), "远远没到预算却被截断了：" + history);
    }

    /**
     * 只桩 {@code listRecentByConversation} 的 MessageService。
     *
     * 只实现这一个方法，其余抛 UnsupportedOperationException——
     * 被测逻辑只碰它，实现多了就说明生产代码有意外依赖。
     */
    private static final class StubMessageService
            implements com.minicoze.server.conversation.service.MessageService {

        static int lastRequestedLimit = -1;
        static int callCount = 0;

        private final List<MessageEntity> rows;

        StubMessageService(List<MessageEntity> rows) {
            this.rows = rows;
        }

        @Override
        public void insert(MessageEntity message) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean completeAssistant(Long messageId, String content, String model,
                String tokenUsageJson, String status, Integer latencyMs, Integer ttftMs,
                String errorMessage) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean failAssistant(Long messageId, String errorMessage) {
            throw new UnsupportedOperationException();
        }

        /**
         * 中断收尾，被测的历史组装逻辑不碰它。
         *
         * 必须实现（哪怕抛异常）：接口新增抽象方法后，所有手写桩都要跟上，
         * 否则整个测试模块编译不过——这也是「改接口要顺带 grep 所有 implements」的提醒。
         */
        @Override
        public int abortAssistantByTraceId(String traceId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int abortAssistantByTraceId(String traceId, String partialText) {
            throw new UnsupportedOperationException();
        }

        @Override
        public com.minicoze.server.conversation.vo.MessagePageVO pageByConversation(
                Long conversationId, Integer cursor, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<MessageEntity> listRecentByConversation(Long conversationId, int limit) {
            lastRequestedLimit = limit;
            callCount++;
            return rows;
        }

        @Override
        public List<MessageEntity> listByTraceId(String traceId) {
            throw new UnsupportedOperationException();
        }
    }
}

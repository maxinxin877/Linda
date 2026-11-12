-- V2.4.1：会话上下文压缩所需的摘要列（核心 E 对话模块）
--
-- 背景：对话历史此前只有「按轮数 + 按字符」单向截断，丢掉的内容永久消失。
-- 长对话到后面，用户早先交代的关键约束（如「我在做医疗行业，回答要严谨」）
-- 会在第 20 轮时被静默丢弃，模型开始答非所问，而用户无从知道为什么。
--
-- 设计取舍：摘要存 conversation 而不是 message。
-- 理由是语义归属——摘要描述的是「这个会话的早期内容」，不是某一轮某一条消息；
-- 而且需要配套记录「压到第几条」，message 表放不下这个语义。
--
-- summary_until_seq 记录压缩覆盖到哪个 seq（含）。组装上下文时：
-- seq <= summary_until_seq 的部分用 summary 代替，之后的部分照常取原文。
-- 没有这个列，就无法区分「这段摘要对应哪些消息」，每次都要重新压缩。
--
-- 幂等写法：ADD COLUMN IF NOT EXISTS。二期规范要求 —— 一期有过无保护的
-- ALTER TABLE 导致结构不全的库开 Flyway 就报 duplicate column 的先例。

ALTER TABLE conversation
    ADD COLUMN IF NOT EXISTS summary           TEXT,
    ADD COLUMN IF NOT EXISTS summary_until_seq INTEGER,
    ADD COLUMN IF NOT EXISTS summary_at        TIMESTAMP;

COMMENT ON COLUMN conversation.summary IS
    '早期对话的压缩摘要。与 summary_until_seq 配套，为 NULL 表示从未压缩过。';
COMMENT ON COLUMN conversation.summary_until_seq IS
    '摘要覆盖到 message.seq（含）。组装上下文时 <= 该值的消息由 summary 代替。';
COMMENT ON COLUMN conversation.summary_at IS
    '最近一次压缩的时间。用于排查「摘要是什么时候生成的」。';

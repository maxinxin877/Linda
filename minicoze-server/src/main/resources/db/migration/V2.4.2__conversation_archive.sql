-- V2.4.2：会话归档独立成列（核心 E 对话模块）
--
-- 背景：此前「归档」和「移入回收站」共用 deleted_at 一列，两个完全不同的意图
-- 写进了同一个字段。后果是用户点「归档」，会话会直接出现在回收站里 ——
-- 归档是「我还想留着，但先收起来」，回收站是「我不要了」，
-- 混在一起既无法按归档查列表，也让回收站的语义失真。
--
-- 设计：归档写 archived_at，回收站继续写 deleted_at，两者互不干扰。
-- 一条会话理论上可以同时处于两种状态（先归档、后删除），这符合直觉：
-- 删除只是一次状态变更，恢复时应当回到「已归档」而不是「活跃」。
--
-- 为什么不复用 deleted_at 加一个 type 列：那会让所有既有查询都要多一个条件
-- （selectActiveById / selectConversationList / selectRecycleBin 等十余处），
-- 漏一处就是数据错乱。独立列的影响面只有新增的归档查询本身。
--
-- 幂等写法：ADD COLUMN IF NOT EXISTS。一期有过无保护的 ALTER TABLE
-- 导致结构不全的库开 Flyway 就报 duplicate column 的先例。

ALTER TABLE conversation
    ADD COLUMN IF NOT EXISTS archived_at TIMESTAMP;

COMMENT ON COLUMN conversation.archived_at IS
    '归档时间。为 NULL 表示未归档。与 deleted_at 相互独立：归档不进回收站，删除不影响归档标记。';

-- 归档列表的查询路径：固定按 (user_id, agent_id) 过滤，再按 archived_at 倒序。
-- 部分索引只覆盖已归档的行，比全表索引小得多；归档会话通常只占少数。
CREATE INDEX IF NOT EXISTS idx_conversation_archived
    ON conversation (user_id, agent_id, archived_at DESC)
    WHERE archived_at IS NOT NULL;

-- 回填：既有数据库里「已归档」的会话此前被写进了 deleted_at，
-- 无法与「真的删了」区分，因此**不回填**。
-- 老数据的归档标记只能放弃 —— 凭空猜测哪些 deleted_at 是归档会错得更离谱。
-- 修复只对新操作生效：此后点「归档」走 archived_at。

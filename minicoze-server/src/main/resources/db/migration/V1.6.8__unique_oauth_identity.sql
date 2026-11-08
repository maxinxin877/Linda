-- ============================================================================
-- V1.6.8 —— 给 OAuth 身份加唯一约束
--
-- 问题：V1.6.0 建的 idx_user_oauth 只是普通索引，不是唯一索引。
--   findOrCreateOAuthUser 的逻辑是「先按 (provider, oauth_id) 查，查不到就 insert」，
--   这中间没有锁也没有唯一约束兜底。两个请求同时首次登录同一个 Google/GitHub 账号时，
--   两边都查不到、都执行 insert，结果产生**两个指向同一第三方身份的本地账号**。
--   之后这两个账号各自持有自己的会话，用户会看到「同一个 Google 账号登录出了两个不同的我」。
--
--   邮箱维度已有 uk_user_email 保护（V1.6.6），但只在 email 非空时生效；
--   第三方未返回邮箱时（Google 的 email_verified=false、GitHub 未公开邮箱）
--   就完全没有保护，只能靠这一条约束。
--
-- 为什么要先清理重复数据：存量里可能已经有重复行，直接建唯一索引会失败。
--   保留每对 (provider, oauth_id) 里 id 最小的那条（最早创建），
--   其余的行改掉 provider/oauth_id 让它退出这对组合 —— 不删行是因为
--   这些账号可能已有会话、消息、知识库等关联数据，删除会级联影响业务表。
--   改成 'duplicate:<id>' 这个前缀让它们彻底脱离 OAuth 认领逻辑。
--
-- 注意：Flyway 会把脚本里形如美元符加大括号的片段当占位符解析，
-- 即使写在注释里也会因「未定义占位符」直接挡住启动。
-- 本文件刻意不出现任何该形态的文本（这条注释本身就踩过一次）。
-- ============================================================================

-- 第一步：清理存量重复。只处理 provider 与 oauth_id 都非空的行。
WITH ranked AS (
    SELECT id,
           provider,
           oauth_id,
           ROW_NUMBER() OVER (PARTITION BY provider, oauth_id ORDER BY id) AS rn
      FROM "user"
     WHERE provider IS NOT NULL
       AND oauth_id IS NOT NULL
       AND oauth_id <> ''
)
UPDATE "user" u
   SET provider = 'duplicate',
       oauth_id = 'duplicate:' || u.id,
       updated_at = CURRENT_TIMESTAMP
  FROM ranked r
 WHERE u.id = r.id
   AND r.rn > 1;

-- 第二步：把普通索引换成唯一索引。
-- 用部分索引：provider 或 oauth_id 为空的行（纯本地账号）不参与唯一性判定，
-- 否则本地账号（oauth_id IS NULL）数量一多就会互相冲突。
DROP INDEX IF EXISTS idx_user_oauth;

CREATE UNIQUE INDEX IF NOT EXISTS uk_user_oauth_identity
    ON "user" (provider, oauth_id)
    WHERE provider IS NOT NULL
      AND oauth_id IS NOT NULL
      AND oauth_id <> '';

COMMENT ON INDEX uk_user_oauth_identity IS
    '一个第三方身份只绑定一个本地账号；并发首次登录由数据库兜底，避免产生重复账号。NULL/空 oauth_id 的本地账号不受约束';

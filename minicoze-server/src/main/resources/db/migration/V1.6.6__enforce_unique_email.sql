-- V1.6.3__enforce_unique_email.sql
-- 基础 A（用户身份）二期：把「一个邮箱只有一个账号」交给数据库强制
--
-- 今天走不到「同邮箱两行」，原因是一条**只存在于代码里**的约定：
-- 注册（AuthController 传 register(email, email, …)）和第三方建号
-- （findOrCreateOAuthUser 在 email 非空时令 username = email）都让 username 与 email 同值，
-- 而 username 已经是 NOT NULL UNIQUE —— 所以邮箱实际上被它顺带约束住了。
--
-- 问题在于这条性质没有任何东西守着：将来只要支持「修改邮箱」、或者让 username 与 email 解耦
-- （比如允许自定义用户名），重复邮箱立刻可达。而 OAuth 按邮箱认领账号走的正是
-- selectByEmail —— 它是 `LIMIT 1` 且不带 ORDER BY，同邮箱存在多行时命中哪一行由数据库
-- 返回顺序决定，不可复现，表现为「同一个人有时登进 A 账号、有时登进 B 账号」。
--
-- 所以在这里把约定升级为约束：违反时数据库直接拒绝写入，而不是等查询给出随机答案。
--
-- WHERE email IS NOT NULL 是必须的：第三方未返回邮箱的账号 email 为 NULL，
-- PostgreSQL 的唯一索引不约束 NULL 之间的冲突，这类账号可以任意多，不受本次影响。
CREATE UNIQUE INDEX IF NOT EXISTS uk_user_email ON "user" (email) WHERE email IS NOT NULL;

COMMENT ON INDEX uk_user_email IS '一个邮箱只属于一个账号；OAuth 按邮箱认领依赖此唯一性。NULL 邮箱（第三方未返回）不受约束';

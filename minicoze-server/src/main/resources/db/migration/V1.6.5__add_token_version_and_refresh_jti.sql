-- V1.6.2__add_token_version_and_refresh_jti.sql
-- 基础 A（用户身份）二期：令牌吊销与刷新轮换
--
-- token_version：改密时 +1。签发写入 JWT 的 tv 声明，过滤器逐请求比对，
--   使「密码被盗后改密」能真正吊销手上已泄露的令牌（审查报告 P2 3.3）。
-- refresh_jti：只保存最近一次下发的刷新令牌 jti。刷新时校验匹配并写新值，
--   旧刷新令牌第二次使用即失效（审查报告 P2 3.7）。

ALTER TABLE "user" ADD COLUMN IF NOT EXISTS token_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE "user" ADD COLUMN IF NOT EXISTS refresh_jti   VARCHAR(64);

COMMENT ON COLUMN "user".token_version IS '令牌版本号，改密即 +1，与 JWT tv 声明比对以吊销旧令牌';
COMMENT ON COLUMN "user".refresh_jti   IS '当前有效的刷新令牌 jti，用于单次使用轮换';

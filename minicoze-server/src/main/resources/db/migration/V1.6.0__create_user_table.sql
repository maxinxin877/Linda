-- V1.6.0__create_user_table.sql
-- 用户表：存储本地注册与 OAuth 绑定账号
-- 基础 A（用户身份）一期 Flyway 版本前缀：V1.6.x

CREATE TABLE IF NOT EXISTS "user" (
    id          BIGSERIAL PRIMARY KEY,
    username    VARCHAR(128) NOT NULL UNIQUE,
    email       VARCHAR(255),
    password    VARCHAR(255),
    nickname    VARCHAR(128),
    avatar      VARCHAR(512),
    provider    VARCHAR(32) DEFAULT 'local',
    oauth_id    VARCHAR(128),
    created_at  TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_user_email ON "user" (email);
CREATE INDEX IF NOT EXISTS idx_user_oauth ON "user" (provider, oauth_id);

COMMENT ON TABLE "user" IS '系统用户表';
COMMENT ON COLUMN "user".username IS '登录名，本地注册默认使用邮箱';
COMMENT ON COLUMN "user".email IS '邮箱地址';
COMMENT ON COLUMN "user".password IS 'BCrypt 加密后的密码，OAuth 用户可为空';
COMMENT ON COLUMN "user".provider IS '账号来源：local/google/github';
COMMENT ON COLUMN "user".oauth_id IS 'OAuth 提供方的用户唯一标识';

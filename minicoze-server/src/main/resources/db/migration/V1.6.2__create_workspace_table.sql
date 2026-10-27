-- V1.6.2__create_workspace_table.sql
-- 个人空间表：注册时自动为每个用户创建一个 personal 空间
-- 基础 A（用户身份）一期 Flyway 版本前缀：V1.6.x
--
-- 时间列用 TIMESTAMP 而非 TIMESTAMP WITH TIME ZONE：实体与 VO 是 LocalDateTime，
-- timestamptz 会让 JDBC 驱动在查询时抛转换异常（见 V1.6.1 的教训）。

CREATE TABLE IF NOT EXISTS workspace (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT NOT NULL UNIQUE,
    name        VARCHAR(128) NOT NULL,
    description VARCHAR(512),
    type        VARCHAR(32) DEFAULT 'personal' NOT NULL,
    created_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT fk_workspace_user
        FOREIGN KEY (user_id) REFERENCES "user"(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_workspace_user_id ON workspace (user_id);

COMMENT ON TABLE workspace IS '工作空间表：一期每个用户一个 personal 空间';
COMMENT ON COLUMN workspace.user_id IS '所属用户 ID，一对一（唯一约束）';
COMMENT ON COLUMN workspace.name IS '空间名称，默认「{昵称或用户名} 的空间」';
COMMENT ON COLUMN workspace.description IS '空间描述，一期留空';
COMMENT ON COLUMN workspace.type IS '空间类型：personal（个人）/ team（团队，预留）';

-- 补齐本脚本之前已注册、但还没有空间的存量用户。
-- ON CONFLICT 让重复执行无副作用（user_id 上有唯一约束）。
INSERT INTO workspace (user_id, name, type)
SELECT id, COALESCE(NULLIF(nickname, ''), username) || ' 的空间', 'personal'
FROM "user"
ON CONFLICT (user_id) DO NOTHING;

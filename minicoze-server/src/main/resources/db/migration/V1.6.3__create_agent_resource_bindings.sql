-- =====================================================================
-- V1.6.3  核心 A —— Agent 资源绑定表（知识库 / 工作流 / 插件）的补充
-- 负责人：甘家源
--
-- 🔴 本脚本必须幂等，且只做「补齐」不做「重建」：
--    这三张绑定表在合并前已分别由
--      核心 B（V1.1__kb_tables.sql           → agent_kb_binding）
--      核心 C（V1.2__create_workflow_tables.sql → agent_workflow_binding）
--      核心 F（V1.5__create_plugin_tables.sql   → agent_plugin_binding）
--    用 CREATE TABLE IF NOT EXISTS 建好。Flyway 按版本号升序执行，
--    1.1 / 1.2 / 1.5 都早于 1.6.3，所以到这里表一定已存在。
--
--    原来写裸 CREATE TABLE + CREATE INDEX，在已有库上会报
--        ERROR: relation "agent_kb_binding" already exists
--    并让 flywayInitializer 失败 → 整个应用起不来。
--    把 CREATE TABLE 改成 IF NOT EXISTS 还不够：那会变成「什么都不做」，
--    而 A 的实体确实比 B/C/F 的建表语句多要一列（见下），必须显式补。
--
-- 归属约定：绑定表由核心 A 拥有；建表语句暂留 B/C/F 的脚本里不动，
-- 本脚本只补 A 需要而对方没建的列（见 docs 待办「绑定表归属与迁移收敛」）。
-- =====================================================================

-- 1. agent_kb_binding：A 的实体字段（id/agent_id/knowledge_base_id/enabled/
--    top_k/score_threshold/created_at/updated_at/deleted_at）
--    B 的 V1.1 已全部覆盖（且多一个 created_by），无需补列。
CREATE TABLE IF NOT EXISTS agent_kb_binding (
    id BIGINT PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    knowledge_base_id BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    top_k INTEGER,
    score_threshold NUMERIC(5,4),
    created_at TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),
    updated_at TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),
    deleted_at TIMESTAMP(3) WITHOUT TIME ZONE,
    CONSTRAINT ck_agent_kb_top_k CHECK (top_k IS NULL OR top_k > 0),
    CONSTRAINT ck_agent_kb_score CHECK (score_threshold IS NULL OR score_threshold BETWEEN 0 AND 1)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_kb_active
    ON agent_kb_binding(agent_id, knowledge_base_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_agent_kb_agent
    ON agent_kb_binding(agent_id) WHERE deleted_at IS NULL;

-- 2. agent_workflow_binding：A 的实体字段（id/agent_id/workflow_id/enabled/
--    created_at），C 的 V1.2 已覆盖（且多 config_json / updated_at / deleted_at）。
CREATE TABLE IF NOT EXISTS agent_workflow_binding (
    id BIGINT PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    workflow_id BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    config_json JSONB,
    created_at TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),
    updated_at TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),
    deleted_at TIMESTAMP(3) WITHOUT TIME ZONE
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_workflow_active
    ON agent_workflow_binding(agent_id, workflow_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_agent_workflow_agent
    ON agent_workflow_binding(agent_id) WHERE deleted_at IS NULL;

-- 3. agent_plugin_binding：🔴 这里是真的要补列。
--    F 的 V1.5 建表只有 id/agent_id/plugin_id/enabled/时间戳，
--    而核心 A 的 AgentPluginBindingEntity 有 sortOrder（插件展示顺序）。
--    表已存在时 CREATE TABLE IF NOT EXISTS 什么都不做，
--    于是 A 一写插件绑定就报「column sort_order does not exist」。
--    用 ADD COLUMN IF NOT EXISTS 精准补，不重建表、不影响 F 的既有数据。
CREATE TABLE IF NOT EXISTS agent_plugin_binding (
    id BIGINT PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    plugin_id BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order INTEGER NOT NULL DEFAULT 0,
    config_json JSONB,
    created_at TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),
    updated_at TIMESTAMP(3) WITHOUT TIME ZONE NOT NULL DEFAULT LOCALTIMESTAMP(3),
    deleted_at TIMESTAMP(3) WITHOUT TIME ZONE
);
-- 已存在表（F 建的）缺这两列时补上；默认值保证存量行立即可用
ALTER TABLE agent_plugin_binding
    ADD COLUMN IF NOT EXISTS sort_order INTEGER NOT NULL DEFAULT 0;
ALTER TABLE agent_plugin_binding
    ADD COLUMN IF NOT EXISTS config_json JSONB;
CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_plugin_binding_active
    ON agent_plugin_binding(agent_id, plugin_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_agent_plugin_binding_agent
    ON agent_plugin_binding(agent_id) WHERE deleted_at IS NULL;
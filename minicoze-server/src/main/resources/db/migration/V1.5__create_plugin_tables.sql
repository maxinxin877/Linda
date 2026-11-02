-- =============================================================================
-- MiniCoze 核心 F · 插件/工具调用 —— PostgreSQL 建表
-- =============================================================================

-- 1. plugin（插件表）
CREATE TABLE IF NOT EXISTS plugin (
    id           BIGINT        NOT NULL,                   -- 雪花ID，应用层生成
    code         VARCHAR(64)   NOT NULL,                   -- 插件编码，用于工具命名前缀
    name         VARCHAR(50)   NOT NULL,                   -- 插件名
    description  VARCHAR(500),                             -- 描述
    icon         VARCHAR(255),                             -- 图标 URL
    type         VARCHAR(20)   NOT NULL DEFAULT 'builtin', -- 类型
    status       VARCHAR(20)   NOT NULL DEFAULT 'active',  -- 状态
    created_at   TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at   TIMESTAMP WITHOUT TIME ZONE,

    CONSTRAINT pk_plugin        PRIMARY KEY (id),
    CONSTRAINT uk_plugin_code   UNIQUE (code),
    CONSTRAINT ck_plugin_type   CHECK (type   IN ('builtin','http')),
    CONSTRAINT ck_plugin_status CHECK (status IN ('active','disabled'))
);
CREATE INDEX IF NOT EXISTS idx_plugin_code ON plugin(code) WHERE deleted_at IS NULL;

COMMENT ON TABLE  plugin            IS '插件表（容器）';
COMMENT ON COLUMN plugin.code       IS '插件编码，用于工具命名前缀';
COMMENT ON COLUMN plugin.deleted_at IS '软删除标记；NULL=未删除';


-- 2. plugin_tool（工具表）
CREATE TABLE IF NOT EXISTS plugin_tool (
    id            BIGINT        NOT NULL,                   -- 雪花ID
    plugin_id     BIGINT        NOT NULL,                   -- 属于哪个插件
    code          VARCHAR(64)   NOT NULL,                   -- 工具编码
    name          VARCHAR(50)   NOT NULL,                   -- 工具名
    description   VARCHAR(1000) NOT NULL,                   -- 工具描述（给模型看）
    parameters    JSON          NOT NULL,                   -- 输入参数（JSON Schema）
    output_schema JSON,                                     -- 输出参数（JSON Schema）
    status        VARCHAR(20)   NOT NULL DEFAULT 'active',  -- 状态
    created_at    TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at    TIMESTAMP WITHOUT TIME ZONE,

    CONSTRAINT pk_plugin_tool      PRIMARY KEY (id),
    CONSTRAINT uk_tool_plugin_code UNIQUE (plugin_id, code),
    CONSTRAINT ck_tool_status      CHECK (status IN ('active','disabled'))
);
CREATE INDEX IF NOT EXISTS idx_tool_plugin ON plugin_tool(plugin_id) WHERE deleted_at IS NULL;

COMMENT ON TABLE  plugin_tool            IS '工具表（最小可调用单元）';
COMMENT ON COLUMN plugin_tool.parameters IS '输入参数 JSON Schema';


-- 3. agent_plugin_binding（挂载表）
CREATE TABLE IF NOT EXISTS agent_plugin_binding (
    id          BIGINT    NOT NULL,                         -- 雪花ID
    agent_id    BIGINT    NOT NULL,                         -- 哪个 Agent
    plugin_id   BIGINT    NOT NULL,                         -- 哪个插件
    enabled     BOOLEAN   NOT NULL DEFAULT TRUE,            -- 是否启用
    created_at  TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at  TIMESTAMP WITHOUT TIME ZONE,

    CONSTRAINT pk_agent_plugin_binding PRIMARY KEY (id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_plugin
    ON agent_plugin_binding(agent_id, plugin_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_binding_agent
    ON agent_plugin_binding(agent_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_binding_plugin
    ON agent_plugin_binding(plugin_id) WHERE deleted_at IS NULL;

COMMENT ON TABLE  agent_plugin_binding            IS 'Agent-插件多对多绑定表';
COMMENT ON COLUMN agent_plugin_binding.deleted_at IS '软删；解绑=软删，可重挂';


-- 4. plugin_invocation（调用记录表）
CREATE TABLE IF NOT EXISTS plugin_invocation (
    id             BIGINT        NOT NULL,                  -- 雪花ID
    plugin_id      BIGINT        NOT NULL,                  -- 哪个插件
    agent_id       BIGINT        NOT NULL,                  -- 哪个 Agent
    trace_id       VARCHAR(64)   NOT NULL,                  -- 全链路追踪ID
    tool_call_id   VARCHAR(128)  NOT NULL,                  -- 配对 tool_call/tool_result
    message_id     BIGINT,                                  -- 对话消息ID
    tool_code      VARCHAR(64)   NOT NULL,                  -- 哪个工具
    status         VARCHAR(20)   NOT NULL,                  -- 状态
    args_summary   JSON,                                    -- 参数摘要
    output_summary JSON,                                    -- 结果摘要
    error_summary  VARCHAR(1000),                           -- 错误摘要
    duration_ms    INT,                                     -- 耗时（毫秒）
    started_at     TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at    TIMESTAMP WITHOUT TIME ZONE,

    CONSTRAINT pk_plugin_invocation  PRIMARY KEY (id),
    CONSTRAINT ck_invocation_status  CHECK (status IN ('running','success','failed'))
);
CREATE INDEX IF NOT EXISTS idx_invocation_trace
    ON plugin_invocation(trace_id) WHERE trace_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_invocation_plugin_time
    ON plugin_invocation(plugin_id, started_at);

COMMENT ON TABLE  plugin_invocation             IS '插件调用流水表（无软删，定时清理）';
COMMENT ON COLUMN plugin_invocation.trace_id    IS '全链路追踪ID，和 workflow_run.trace_id 一致';
-- =============================================================================
-- MiniCoze 核心 C · 工作流 —— PostgreSQL 建表
-- =============================================================================

-- 1. workflow（工作流表）
CREATE TABLE IF NOT EXISTS workflow (
    id           BIGINT        NOT NULL,                   -- 雪花ID
    code         VARCHAR(64)   NOT NULL,                   -- 工作流编码
    name         VARCHAR(50)   NOT NULL,                   -- 工作流名
    description  VARCHAR(500),
    definition   JSON          NOT NULL,                   -- 画布JSON（nodes + edges）
    status       VARCHAR(20)   NOT NULL DEFAULT 'draft',   -- 状态
    created_at   TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at   TIMESTAMP WITHOUT TIME ZONE,

    CONSTRAINT pk_workflow        PRIMARY KEY (id),
    CONSTRAINT uk_workflow_code   UNIQUE (code),
    CONSTRAINT ck_workflow_status CHECK (status IN ('draft','active','disabled'))
);
CREATE INDEX IF NOT EXISTS idx_workflow_status ON workflow(status) WHERE deleted_at IS NULL;

COMMENT ON TABLE  workflow            IS '工作流定义表';
COMMENT ON COLUMN workflow.code       IS '工作流编码，工具命名前缀 __workflow__{code}';


-- 2. workflow_run（运行记录表，流水日志，无软删）
CREATE TABLE IF NOT EXISTS workflow_run (
    id            BIGINT        NOT NULL,                  -- 雪花ID
    workflow_id   BIGINT        NOT NULL,                  -- 哪个工作流
    trace_id      VARCHAR(64)   NOT NULL,                  -- 全链路追踪ID
    tool_call_id  VARCHAR(128)  NOT NULL,                  -- 配对 tool_call/tool_result
    message_id    BIGINT,                                  -- 对话消息ID
    input         JSON,                                    -- 入参摘要
    output        JSON,                                    -- 输出摘要
    status        VARCHAR(20)   NOT NULL,                  -- 状态
    error_message VARCHAR(1000),
    started_at    TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ended_at      TIMESTAMP WITHOUT TIME ZONE,

    CONSTRAINT pk_workflow_run        PRIMARY KEY (id),
    CONSTRAINT ck_workflow_run_status CHECK (status IN ('running','success','failed'))
);
CREATE INDEX IF NOT EXISTS idx_workflow_run_workflow ON workflow_run(workflow_id);
CREATE INDEX IF NOT EXISTS idx_workflow_run_trace    ON workflow_run(trace_id);
CREATE INDEX IF NOT EXISTS idx_workflow_run_status   ON workflow_run(status);
CREATE INDEX IF NOT EXISTS idx_workflow_run_start    ON workflow_run(workflow_id, started_at);

COMMENT ON TABLE  workflow_run IS '工作流单次运行流水表（无软删，定期清理）';


-- 3. workflow_run_node（节点运行记录表，流水日志，无软删）
CREATE TABLE IF NOT EXISTS workflow_run_node (
    id            BIGINT        NOT NULL,                  -- 雪花ID
    run_id        BIGINT        NOT NULL,                  -- 归属运行
    node_id       VARCHAR(64)   NOT NULL,                  -- 节点ID
    node_type     VARCHAR(20)   NOT NULL,                  -- 节点类型
    input         JSON,
    output        JSON,
    status        VARCHAR(20)   NOT NULL,                  -- 状态
    duration_ms   INT,
    error_message VARCHAR(1000),
    started_at    TIMESTAMP WITHOUT TIME ZONE,
    ended_at      TIMESTAMP WITHOUT TIME ZONE,

    CONSTRAINT pk_workflow_run_node  PRIMARY KEY (id),
    CONSTRAINT ck_node_status        CHECK (status IN ('pending','running','success','failed'))
);
CREATE INDEX IF NOT EXISTS idx_node_run        ON workflow_run_node(run_id);
CREATE INDEX IF NOT EXISTS idx_node_run_status ON workflow_run_node(run_id, status);

COMMENT ON TABLE  workflow_run_node IS '节点运行记录表（无软删，定期清理）';


-- 4. agent_workflow_binding（绑定表）
CREATE TABLE IF NOT EXISTS agent_workflow_binding (
    id          BIGINT        NOT NULL,                    -- 雪花ID
    agent_id    BIGINT        NOT NULL,                    -- 哪个Agent
    workflow_id BIGINT        NOT NULL,                    -- 哪个工作流
    enabled     BOOLEAN       NOT NULL DEFAULT TRUE,       -- 是否启用
    config_json JSON,                                      -- 绑定配置
    created_at  TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at  TIMESTAMP WITHOUT TIME ZONE,               -- 软删；解绑=软删

    CONSTRAINT pk_agent_workflow_binding PRIMARY KEY (id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_workflow
    ON agent_workflow_binding(agent_id, workflow_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_binding_agent
    ON agent_workflow_binding(agent_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_binding_workflow
    ON agent_workflow_binding(workflow_id) WHERE deleted_at IS NULL;

COMMENT ON TABLE  agent_workflow_binding            IS 'Agent-工作流多对多绑定表';
COMMENT ON COLUMN agent_workflow_binding.deleted_at IS '软删；解绑=软删，可重挂';
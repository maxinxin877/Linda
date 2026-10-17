-- MiniCoze MVP 建表脚本（PostgreSQL 16 + pgvector）
-- 执行前先：CREATE EXTENSION IF NOT EXISTS vector;

CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS vector;

-- 通用字段说明：id 主键 / workspace_id 空间隔离 / created_at / updated_at / deleted(软删)

-- ============ 用户与空间 ============
CREATE TABLE sys_user (
    id            BIGSERIAL PRIMARY KEY,
    username      VARCHAR(64)  UNIQUE NOT NULL,
    email         VARCHAR(128) UNIQUE,
    phone         VARCHAR(32),
    password_hash VARCHAR(128) NOT NULL,
    nickname      VARCHAR(64),
    avatar_url    VARCHAR(512),
    status        SMALLINT     NOT NULL DEFAULT 1,
    created_at    TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at    TIMESTAMP    NOT NULL DEFAULT now(),
    deleted       SMALLINT     NOT NULL DEFAULT 0
);

CREATE TABLE workspace (
    id         BIGSERIAL PRIMARY KEY,
    name       VARCHAR(128) NOT NULL,
    owner_id   BIGINT       NOT NULL,
    type       VARCHAR(32)  NOT NULL DEFAULT 'personal',
    created_at TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at TIMESTAMP    NOT NULL DEFAULT now(),
    deleted    SMALLINT     NOT NULL DEFAULT 0
);

CREATE TABLE workspace_member (
    id           BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT      NOT NULL,
    user_id      BIGINT      NOT NULL,
    role         VARCHAR(32) NOT NULL DEFAULT 'member',
    created_at   TIMESTAMP   NOT NULL DEFAULT now()
);

-- ============ 文件资源（公共服务，知识库/头像/附件统一复用） ============
CREATE TABLE file_asset (
    id           BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT       NOT NULL,
    name         VARCHAR(255) NOT NULL,
    object_key   VARCHAR(512) NOT NULL,
    url          VARCHAR(1024),
    size         BIGINT,
    mime         VARCHAR(128),
    file_type    VARCHAR(32)  NOT NULL DEFAULT 'other', -- doc/image/other
    uploader_id  BIGINT,
    created_at   TIMESTAMP    NOT NULL DEFAULT now(),
    deleted      SMALLINT     NOT NULL DEFAULT 0
);
CREATE INDEX idx_file_asset_ws ON file_asset (workspace_id);

-- ============ 模型网关 ============
CREATE TABLE model_provider (
    id           BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT,
    name         VARCHAR(128) NOT NULL,
    protocol     VARCHAR(32)  NOT NULL DEFAULT 'openai',
    base_url     VARCHAR(512) NOT NULL,
    api_key_enc  TEXT,
    model_name   VARCHAR(128) NOT NULL,
    max_tokens   INT          DEFAULT 4096,
    is_default   SMALLINT     NOT NULL DEFAULT 0,
    status       SMALLINT     NOT NULL DEFAULT 1,
    created_at   TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at   TIMESTAMP    NOT NULL DEFAULT now(),
    deleted      SMALLINT     NOT NULL DEFAULT 0
);

-- ============ Agent ============
CREATE TABLE agent (
    id                  BIGSERIAL PRIMARY KEY,
    workspace_id        BIGINT  NOT NULL,
    name                VARCHAR(128) NOT NULL,
    avatar_url          VARCHAR(512),
    description         VARCHAR(1024),
    system_prompt       TEXT,
    model_id            BIGINT,
    temperature         NUMERIC(3, 2) DEFAULT 0.7,
    top_p               NUMERIC(3, 2) DEFAULT 0.9,
    max_iterations      INT          DEFAULT 5,
    memory_window       INT          DEFAULT 10,
    opening_remark      TEXT,
    suggested_questions JSONB,
    variables           JSONB,
    status              VARCHAR(32)  NOT NULL DEFAULT 'draft', -- draft/published
    creator_id          BIGINT,
    created_at          TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP    NOT NULL DEFAULT now(),
    deleted             SMALLINT     NOT NULL DEFAULT 0
);
CREATE INDEX idx_agent_ws ON agent (workspace_id);

CREATE TABLE agent_knowledge (
    id      BIGSERIAL PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    kb_id    BIGINT NOT NULL,
    UNIQUE (agent_id, kb_id)
);

CREATE TABLE agent_tool (
    id       BIGSERIAL PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    tool_id  BIGINT NOT NULL,
    UNIQUE (agent_id, tool_id)
);

-- ============ 知识库 RAG ============
CREATE TABLE knowledge_base (
    id               BIGSERIAL PRIMARY KEY,
    workspace_id     BIGINT       NOT NULL,
    name             VARCHAR(128) NOT NULL,
    description      VARCHAR(1024),
    embedding_model  VARCHAR(128) DEFAULT 'text-embedding-v4',
    chunk_size       INT          DEFAULT 500,
    chunk_overlap    INT          DEFAULT 50,
    retrieval_config JSONB,  -- {topK, threshold, mode: vector|hybrid}
    doc_count        INT          DEFAULT 0,
    creator_id       BIGINT,
    created_at       TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at       TIMESTAMP    NOT NULL DEFAULT now(),
    deleted          SMALLINT     NOT NULL DEFAULT 0
);
CREATE INDEX idx_kb_ws ON knowledge_base (workspace_id);

CREATE TABLE kb_document (
    id           BIGSERIAL PRIMARY KEY,
    kb_id        BIGINT       NOT NULL,
    file_asset_id BIGINT,
    name         VARCHAR(255) NOT NULL,
    char_count   INT,
    chunk_count  INT          DEFAULT 0,
    status       VARCHAR(32)  NOT NULL DEFAULT 'processing', -- processing/ready/failed
    error_msg    TEXT,
    created_at   TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at   TIMESTAMP    NOT NULL DEFAULT now(),
    deleted      SMALLINT     NOT NULL DEFAULT 0
);
CREATE INDEX idx_kb_doc ON kb_document (kb_id);

-- 向量维度按实际 embedding 模型调整（DashScope text-embedding-v4 = 1024）
CREATE TABLE kb_chunk (
    id          BIGSERIAL PRIMARY KEY,
    kb_id       BIGINT  NOT NULL,
    doc_id      BIGINT  NOT NULL,
    seq         INT     NOT NULL,
    content     TEXT    NOT NULL,
    token_count INT,
    embedding   vector(1024),
    created_at  TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_kb_chunk_doc ON kb_chunk (doc_id);
CREATE INDEX idx_kb_chunk_kb  ON kb_chunk (kb_id);
-- 向量索引（数据量 >1w 后创建，HNSW 效果优于 IVFFlat）
-- CREATE INDEX idx_kb_chunk_vec ON kb_chunk USING hnsw (embedding vector_cosine_ops);

-- ============ 工具 ============
CREATE TABLE tool (
    id           BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT,
    name         VARCHAR(128) NOT NULL,
    description  TEXT,
    type         VARCHAR(32)  NOT NULL DEFAULT 'http', -- http/builtin/workflow
    config       JSONB,  -- http: {url, method, headers, body_template, timeout_ms}
    input_schema JSONB,  -- JSON Schema，转成模型 tools 参数
    enabled      SMALLINT NOT NULL DEFAULT 1,
    creator_id   BIGINT,
    created_at   TIMESTAMP NOT NULL DEFAULT now(),
    updated_at   TIMESTAMP NOT NULL DEFAULT now(),
    deleted      SMALLINT  NOT NULL DEFAULT 0
);

-- ============ 工作流 ============
CREATE TABLE workflow (
    id            BIGSERIAL PRIMARY KEY,
    workspace_id  BIGINT  NOT NULL,
    name          VARCHAR(128) NOT NULL,
    description   VARCHAR(1024),
    graph_json    JSONB   NOT NULL, -- {nodes:[], edges:[]}
    input_schema  JSONB,
    output_schema JSONB,
    status        VARCHAR(32) NOT NULL DEFAULT 'draft',
    creator_id    BIGINT,
    created_at    TIMESTAMP   NOT NULL DEFAULT now(),
    updated_at    TIMESTAMP   NOT NULL DEFAULT now(),
    deleted       SMALLINT    NOT NULL DEFAULT 0
);
CREATE INDEX idx_wf_ws ON workflow (workspace_id);

CREATE TABLE workflow_run (
    id          BIGSERIAL PRIMARY KEY,
    workflow_id BIGINT  NOT NULL,
    trigger     VARCHAR(32) DEFAULT 'debug', -- debug/api/agent
    input       JSONB,
    output      JSONB,
    status      VARCHAR(32) NOT NULL DEFAULT 'running', -- running/success/failed
    error_msg   TEXT,
    duration_ms INT,
    created_at  TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_wf_run ON workflow_run (workflow_id);

CREATE TABLE workflow_node_run (
    id          BIGSERIAL PRIMARY KEY,
    run_id      BIGINT  NOT NULL,
    node_id     VARCHAR(64) NOT NULL,
    node_type   VARCHAR(64) NOT NULL,
    input       JSONB,
    output      JSONB,
    status      VARCHAR(32) NOT NULL DEFAULT 'running',
    error_msg   TEXT,
    duration_ms INT,
    created_at  TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_wf_node_run ON workflow_node_run (run_id);

-- ============ 对话 ============
CREATE TABLE conversation (
    id           BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT,
    agent_id     BIGINT,
    user_id      BIGINT,
    api_key_id   BIGINT,
    title        VARCHAR(255),
    channel      VARCHAR(32) NOT NULL DEFAULT 'web', -- web/api
    created_at   TIMESTAMP   NOT NULL DEFAULT now(),
    updated_at   TIMESTAMP   NOT NULL DEFAULT now(),
    deleted      SMALLINT    NOT NULL DEFAULT 0
);
CREATE INDEX idx_conv_agent ON conversation (agent_id);

CREATE TABLE message (
    id              BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT  NOT NULL,
    role            VARCHAR(32) NOT NULL, -- user/assistant/tool/system
    content         TEXT,
    tool_calls      JSONB,
    tool_call_id    VARCHAR(128),
    references      JSONB,  -- 命中的知识库片段，用于前端引用溯源
    workflow_trace  JSONB,  -- 工作流执行轨迹
    prompt_tokens   INT,
    completion_tokens INT,
    latency_ms      INT,
    created_at      TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_msg_conv ON message (conversation_id);

-- ============ 开放 API ============
CREATE TABLE api_key (
    id           BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT       NOT NULL,
    name         VARCHAR(128) NOT NULL,
    key_prefix   VARCHAR(16)  NOT NULL, -- 展示用，如 mk-abc1
    key_hash     VARCHAR(128) NOT NULL, -- 只存哈希，明文只在生成时返回一次
    rate_limit   INT          DEFAULT 60,
    status       SMALLINT     NOT NULL DEFAULT 1,
    last_used_at TIMESTAMP,
    created_at   TIMESTAMP    NOT NULL DEFAULT now(),
    deleted      SMALLINT     NOT NULL DEFAULT 0
);

CREATE TABLE api_call_log (
    id          BIGSERIAL PRIMARY KEY,
    api_key_id  BIGINT,
    endpoint    VARCHAR(255),
    request     JSONB,
    response    JSONB,
    status_code INT,
    tokens      INT,
    duration_ms INT,
    error_msg   TEXT,
    created_at  TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_api_log_key ON api_call_log (api_key_id);
CREATE INDEX idx_api_log_time ON api_call_log (created_at);

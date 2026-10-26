-- =====================================================================
-- V1.1  核心 B —— RAG 知识库模块建表
-- 负责人：林陆川（专属版本号 V1.1，追加脚本用 V1.1.x）
-- 依据：review/12 表设计 v3.5 + review/11 接口文档 v2.2 + review/13 对接方案
--
-- 🔴 版本号纪律：V1.1 为团队分配给核心 B 的专属号，不得占用他人版本号。
-- 已执行脚本禁止修改（Flyway checksum 校验），变更一律新增 V1.1.x。
--
-- 约定：
--   1) 全站软删：可见性 = deleted_at IS NULL；唯一性走部分唯一索引；
--   2) 时间一律 TIMESTAMP WITHOUT TIME ZONE + DEFAULT CURRENT_TIMESTAMP；
--   3) 除 chunk_vector 外不建 ON DELETE 级联：级联清理由业务代码完成；
--   4) 全部无物理外键跨模块（agent_id / file_asset_id 只存引用）。
-- =====================================================================

-- ---------------------------------------------------------------------
-- 2.1 knowledge_base 知识库头
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS knowledge_base (
    id                 BIGINT       PRIMARY KEY,                       -- 雪花，应用生成
    name               VARCHAR(64)  NOT NULL,
    description        TEXT         NOT NULL DEFAULT '',
    embedding_model    VARCHAR(100) NOT NULL,                          -- modelName 快照
    embedding_dim      INT          NOT NULL,                          -- 建库时冻结，建后不可改
    embedding_model_id BIGINT       NULL,                              -- 引用 model_config.id；NULL = 存量只读库
    status             VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',         -- ACTIVE / DISABLED
    document_count     INT          NOT NULL DEFAULT 0,                -- 仅 Job/删文档原子 UPDATE 维护
    created_by         BIGINT       NOT NULL DEFAULT 0,
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at         TIMESTAMP    NULL,
    deleted_by         BIGINT       NULL,
    CONSTRAINT ck_kb_status CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_kb_dim CHECK (embedding_dim > 0),
    CONSTRAINT ck_kb_doc_count CHECK (document_count >= 0)
);

-- 库名大小写不敏感、软删后可复用
CREATE UNIQUE INDEX IF NOT EXISTS uq_kb_name_active ON knowledge_base (lower(name)) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_kb_embedding_model ON knowledge_base (embedding_model_id)
    WHERE embedding_model_id IS NOT NULL AND deleted_at IS NULL;

-- ---------------------------------------------------------------------
-- 2.2 knowledge_document 文档 + 异步状态机
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS knowledge_document (
    id            BIGINT        PRIMARY KEY,
    kb_id         BIGINT        NOT NULL,
    file_asset_id BIGINT        NULL,                                  -- 基础B fileId，纯备注列，无 FK
    file_url      VARCHAR(1024) NULL,                                  -- Job 拉取文件内容的地址（登记时回传）
    original_name VARCHAR(255)  NOT NULL,
    file_type     VARCHAR(16)   NOT NULL,                              -- pdf/md/txt/doc/docx（图片拒绝）
    file_size     BIGINT        NOT NULL DEFAULT 0,
    status        VARCHAR(16)   NOT NULL DEFAULT 'UPLOADED',
    failed_reason TEXT          NULL,
    error_stage   VARCHAR(16)   NULL,                                  -- PARSING / CHUNKING / EMBEDDING
    file_hash     VARCHAR(64)   NULL,                                  -- sha256
    page_count    INT           NOT NULL DEFAULT 0,
    parsed_chars  BIGINT        NOT NULL DEFAULT 0,
    chunk_config  JSONB         NOT NULL DEFAULT '{"strategy":"default","chunkSize":500,"overlap":50}',
    total_chunks  INT           NOT NULL DEFAULT 0,
    total_chars   BIGINT        NOT NULL DEFAULT 0,
    created_by    BIGINT        NOT NULL DEFAULT 0,
    created_at    TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at    TIMESTAMP     NULL,
    deleted_by    BIGINT        NULL,
    CONSTRAINT ck_doc_file_type CHECK (file_type IN ('pdf', 'md', 'txt', 'doc', 'docx')),
    CONSTRAINT ck_doc_status CHECK (status IN ('UPLOADED', 'PARSING', 'CHUNKING', 'EMBEDDING', 'READY', 'FAILED')),
    CONSTRAINT ck_doc_error_stage CHECK (error_stage IS NULL OR error_stage IN ('PARSING', 'CHUNKING', 'EMBEDDING'))
);

CREATE INDEX IF NOT EXISTS idx_doc_kb ON knowledge_document (kb_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_doc_status ON knowledge_document (status) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_doc_hash ON knowledge_document (kb_id, file_hash) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_doc_asset ON knowledge_document (file_asset_id)
    WHERE deleted_at IS NULL AND file_asset_id IS NOT NULL;

-- ---------------------------------------------------------------------
-- 2.3 knowledge_chunk 切片
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS knowledge_chunk (
    id          BIGINT    PRIMARY KEY,
    kb_id       BIGINT    NOT NULL,
    document_id BIGINT    NOT NULL,
    chunk_ord   INT       NOT NULL,
    content     TEXT      NOT NULL,
    char_count  INT       NOT NULL DEFAULT 0,
    token_count INT       NOT NULL DEFAULT 0,
    enabled     BOOLEAN   NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at  TIMESTAMP NULL
);

-- reparse 先物理删旧行；部分唯一索引保证软删旧行不占位
CREATE UNIQUE INDEX IF NOT EXISTS uq_chunk_doc_ord_active ON knowledge_chunk (document_id, chunk_ord) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_chunk_doc ON knowledge_chunk (document_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_chunk_kb ON knowledge_chunk (kb_id) WHERE deleted_at IS NULL;

-- ---------------------------------------------------------------------
-- 2.5 agent_kb_binding Agent 挂库（直接绑 agent_id，无版本体系）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS agent_kb_binding (
    id                BIGINT       PRIMARY KEY,
    agent_id          BIGINT       NOT NULL,
    knowledge_base_id BIGINT       NOT NULL,
    enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    top_k             INT          NULL,
    score_threshold   NUMERIC(4,3) NULL,
    created_by        BIGINT       NULL,
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at        TIMESTAMP    NULL,
    CONSTRAINT ck_bind_topk CHECK (top_k IS NULL OR top_k BETWEEN 1 AND 20),
    CONSTRAINT ck_bind_score CHECK (score_threshold IS NULL OR score_threshold BETWEEN 0 AND 1)
);

-- 解绑 = 软删；部分唯一索引保证同一 (agent, kb) 只有一条有效行
CREATE UNIQUE INDEX IF NOT EXISTS uk_agent_kb_active ON agent_kb_binding (agent_id, knowledge_base_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_bind_agent ON agent_kb_binding (agent_id) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_bind_kb ON agent_kb_binding (knowledge_base_id) WHERE deleted_at IS NULL;

-- ---------------------------------------------------------------------
-- 2.6 retrieve_trace 检索链路追踪（流水表，无软删列）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS retrieve_trace (
    id             BIGINT      PRIMARY KEY,
    trace_id       VARCHAR(32) NOT NULL,                               -- X-Trace-Id，严格 32 位小写 hex
    conversation_id VARCHAR(64) NULL,                                  -- 原样透存，不解析不转 BIGINT
    query_text     TEXT        NOT NULL,
    kb_ids         TEXT        NOT NULL,                               -- JSON 数组字符串，如 "[190001,190002]"
    hit_chunk_ids  TEXT        NOT NULL DEFAULT '[]',
    top_k          INT         NOT NULL,
    min_score      FLOAT       NOT NULL,
    returned_count INT         NOT NULL DEFAULT 0,
    top1_score     FLOAT       NULL,
    agent_id       BIGINT      NULL,
    latency_ms     INT         NOT NULL DEFAULT 0,
    created_at     TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_trace_traceid ON retrieve_trace (trace_id);
CREATE INDEX IF NOT EXISTS idx_trace_conversationid ON retrieve_trace (conversation_id) WHERE conversation_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_trace_createdat ON retrieve_trace (created_at);
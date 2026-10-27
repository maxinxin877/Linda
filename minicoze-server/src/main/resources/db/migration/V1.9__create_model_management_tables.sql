-- =============================================================================
-- V1.9__create_model_management_tables.sql
-- 基础 D（模型配置管理）专属版本前缀：V1.9
-- 依据：飞书《模型管理 · 数据库设计文档》v1.0（2026-10-15）
--       docs/13-模型管理模块接口与数据库开发稿.md（v0.3，§4）
-- 团队强制规范：主键 BIGINT 雪花（应用层生成）／时间列 TIMESTAMP WITHOUT TIME ZONE／
--               枚举 VARCHAR + CHECK／软删除 deleted_at／约束显式命名／不建物理外键
-- 幂等：全部 IF NOT EXISTS + ON CONFLICT DO NOTHING，可重复执行
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1) model_provider —— 模型服务商
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS model_provider (
    id          BIGINT       NOT NULL,
    code        VARCHAR(50)  NOT NULL,
    name        VARCHAR(50)  NOT NULL,
    protocol    VARCHAR(20)  NOT NULL DEFAULT 'openai',
    base_url    VARCHAR(255) NOT NULL,
    icon        VARCHAR(255),
    description VARCHAR(500),
    is_builtin  BOOLEAN      NOT NULL DEFAULT FALSE,
    created_by  BIGINT,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    status      VARCHAR(20)  NOT NULL DEFAULT 'active',
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at  TIMESTAMP,

    CONSTRAINT pk_model_provider PRIMARY KEY (id),
    CONSTRAINT uk_model_provider_code UNIQUE (code),
    CONSTRAINT ck_model_provider_protocol CHECK (protocol IN ('openai')),
    CONSTRAINT ck_model_provider_status   CHECK (status IN ('active', 'disabled'))
);

-- 部分索引：前端下拉只取未删除的行（服务商表行数极少，此索引主要是语义表达）
CREATE INDEX IF NOT EXISTS idx_model_provider_status
    ON model_provider (status) WHERE deleted_at IS NULL;
-- 读接口按创建者过滤（GET /model-providers 只回"内置 + 本人自定义"）
CREATE INDEX IF NOT EXISTS idx_model_provider_owner
    ON model_provider (created_by) WHERE deleted_at IS NULL;

COMMENT ON TABLE  model_provider             IS '模型服务商表：内置 4 家 + 自定义 OpenAI 兼容服务商';
COMMENT ON COLUMN model_provider.code        IS '服务商编码，与 agent_version.model_provider 同值同类型；软删后不可复用';
COMMENT ON COLUMN model_provider.protocol    IS '接入协议，当前仅允许 openai';
COMMENT ON COLUMN model_provider.base_url    IS '默认 API Base URL，如 https://api.deepseek.com/v1';
COMMENT ON COLUMN model_provider.is_builtin  IS '是否系统内置：内置不可删除、不可修改（created_by = 0）';
COMMENT ON COLUMN model_provider.created_by  IS '创建人用户 ID；内置数据固定为 0';
COMMENT ON COLUMN model_provider.deleted_at  IS '软删除标记；NULL = 未删除';

-- -----------------------------------------------------------------------------
-- 2) model_config —— 模型接入配置
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS model_config (
    id                  BIGINT       NOT NULL,
    provider_code       VARCHAR(50)  NOT NULL,
    name                VARCHAR(100) NOT NULL,
    model_name          VARCHAR(100) NOT NULL,
    model_type          VARCHAR(20)  NOT NULL DEFAULT 'chat',
    embedding_dim       INT,
    base_url            VARCHAR(255),
    api_key_cipher      VARCHAR(512) NOT NULL,
    api_key_iv          VARCHAR(64)  NOT NULL,
    api_key_prefix      VARCHAR(8)   NOT NULL,
    api_key_fingerprint VARCHAR(128),
    api_key_updated_at  TIMESTAMP,
    status              VARCHAR(20)  NOT NULL DEFAULT 'active',
    remark              VARCHAR(500),
    created_by          BIGINT,
    created_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at          TIMESTAMP,

    CONSTRAINT pk_model_config PRIMARY KEY (id),
    -- 同一创建人下模型名称唯一；不带 WHERE，软删后名称仍占用
    CONSTRAINT uk_model_config_name UNIQUE (created_by, name),
    CONSTRAINT ck_model_config_status       CHECK (status IN ('active', 'disabled')),
    CONSTRAINT ck_model_config_model_type   CHECK (model_type IN ('chat', 'embedding')),
    -- chat 必须无维度；embedding 必须有维度且 > 0
    CONSTRAINT ck_model_config_embedding_dim CHECK (
        (model_type = 'embedding' AND embedding_dim IS NOT NULL AND embedding_dim > 0)
        OR (model_type = 'chat' AND embedding_dim IS NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_model_config_provider
    ON model_config (provider_code) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_model_config_status
    ON model_config (status) WHERE deleted_at IS NULL;
-- 读接口按创建者过滤（GET /models 只回"本人 + 系统行"）
CREATE INDEX IF NOT EXISTS idx_model_config_owner
    ON model_config (created_by) WHERE deleted_at IS NULL;

COMMENT ON TABLE  model_config                     IS '模型接入配置表：一行 = 一个可用模型（含加密 API Key）';
COMMENT ON COLUMN model_config.provider_code       IS '服务商编码，逻辑关联 model_provider.code，不建物理外键';
COMMENT ON COLUMN model_config.name                IS '展示名；同一 created_by 下唯一，软删后不可复用';
COMMENT ON COLUMN model_config.model_name          IS '实际调用模型标识，如 deepseek-chat；与 agent_version.model_name 同值同类型';
COMMENT ON COLUMN model_config.embedding_dim       IS '向量维度，仅 embedding 类型；必须与核心 B 索引维度一致（当前 1024）';
COMMENT ON COLUMN model_config.base_url            IS '覆盖服务商默认地址；为空时取 model_provider.base_url';
COMMENT ON COLUMN model_config.api_key_cipher      IS 'AES-256-GCM 密文（Base64）；明文永不落库';
COMMENT ON COLUMN model_config.api_key_iv          IS 'GCM 随机 IV（Base64，12 字节 → 16 字符）';
COMMENT ON COLUMN model_config.api_key_prefix      IS '明文前 4 位 + ****，仅用于脱敏展示';
COMMENT ON COLUMN model_config.api_key_fingerprint IS 'SHA-256(明文 + 盐)，仅用于重复 Key 提示，不可逆、不做唯一约束';
COMMENT ON COLUMN model_config.api_key_updated_at  IS '最近一次重置 Key 时间，用于安全审计';
COMMENT ON COLUMN model_config.deleted_at          IS '软删除标记；NULL = 未删除';

-- -----------------------------------------------------------------------------
-- 3) 内置服务商种子数据（id 固定，便于测试与文档引用；created_by = 0 → 只读）
-- -----------------------------------------------------------------------------
INSERT INTO model_provider
    (id, code, name, protocol, base_url, icon, description, is_builtin, created_by, status)
VALUES
    (1900000000000001001, 'deepseek',    'DeepSeek（深度求索）',      'openai',
     'https://api.deepseek.com/v1',                          NULL,
     '深度求索官方 API，OpenAI 兼容',                     TRUE, 0, 'active'),
    (1900000000000001002, 'kimi',        'Kimi（月之暗面）',          'openai',
     'https://api.moonshot.cn/v1',                           NULL,
     '月之暗面 Moonshot API',                              TRUE, 0, 'active'),
    (1900000000000001003, 'qwen',        '通义千问（阿里云百炼）',    'openai',
     'https://dashscope.aliyuncs.com/compatible-mode/v1',    NULL,
     '阿里云百炼 OpenAI 兼容模式',                         TRUE, 0, 'active'),
    (1900000000000001004, 'siliconflow', '硅基流动',                  'openai',
     'https://api.siliconflow.cn/v1',                        NULL,
     '硅基流动 OpenAI 兼容模式',                           TRUE, 0, 'active')
ON CONFLICT (code) DO NOTHING;

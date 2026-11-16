-- =============================================================================
-- V2.9  模型管理二期 —— 模型类型扩展（vision / video）+ 火山引擎内置服务商
-- 版本号说明：基础 D 的一期迁移链是 V1.9（已执行、不再改动、也不追加脚本），
--   二期统一走 V2.9 前缀。V2.9 按数值大于 V1.9 / V1.11，Flyway 正常按序执行，
--   不会再把二期脚本挂到一期的版本号里。
--
-- 为什么新增类型而不是复用 chat：
-- 视觉理解（vision）与视频生成（video）在调用协议、探活方式、可用范围上都与 chat 不同
-- （视频是异步任务接口，连 /chat/completions 根本没有），混在 chat 里会让下游
-- 无法按类型做前置校验，也会把向量模型调 chat 那种"错误信息看不懂"的问题再放大一次。
--
-- 只新增取值、不改历史行：现有 chat / embedding 数据不受影响，
-- 回滚需另写脚本（CHECK 一旦放宽，旧脚本的约束不再成立）。
-- =============================================================================

ALTER TABLE model_config DROP CONSTRAINT IF EXISTS ck_model_config_model_type;
ALTER TABLE model_config ADD CONSTRAINT ck_model_config_model_type
    CHECK (model_type IN ('chat', 'embedding', 'vision', 'video'));

-- 维度约束同步放宽：只有 embedding 允许有 embedding_dim，
-- chat / vision / video 都必须为 NULL（沿用原语义，避免出现"对话模型带向量维度"的脏数据）
ALTER TABLE model_config DROP CONSTRAINT IF EXISTS ck_model_config_embedding_dim;
ALTER TABLE model_config ADD CONSTRAINT ck_model_config_embedding_dim CHECK (
    (model_type = 'embedding' AND embedding_dim IS NOT NULL AND embedding_dim > 0)
    OR (model_type IN ('chat', 'vision', 'video') AND embedding_dim IS NULL)
);

COMMENT ON COLUMN model_config.model_type IS
    '模型类型：chat 对话 / embedding 向量 / vision 视觉理解 / video 视频生成；创建后不可修改（只能删除重建）';

-- -----------------------------------------------------------------------------
-- 火山引擎（方舟）：OpenAI 兼容的对话/视觉接入点，视频生成走 /contents/generations/tasks
-- 异步任务接口（不由 protocol 列表达，故这里仍记 openai）
-- -----------------------------------------------------------------------------
INSERT INTO model_provider
    (id, code, name, protocol, base_url, icon, description, is_builtin, created_by, status)
VALUES
    (1900000000000001005, 'volcengine', '火山引擎（方舟）', 'openai',
     'https://ark.cn-beijing.volces.com/api/v3',              NULL,
     '火山方舟 OpenAI 兼容模式（对话/视觉）；视频生成走异步任务接口，暂不支持一键探活',
     TRUE, 0, 'active')
ON CONFLICT (code) DO NOTHING;
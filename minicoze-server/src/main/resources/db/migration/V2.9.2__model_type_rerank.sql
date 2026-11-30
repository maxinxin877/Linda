-- =============================================================================
-- V2.9.2  模型类型扩展：rerank（重排）
--
-- 背景：知识库的 Rerank 检索增强按「模型管理按 modelConfigId 下发凭据、调用方直连
-- {baseUrl}/rerank」的模式实现，但模型类型只允许 chat/embedding/vision/video，
-- 建不出 rerank 配置，导致 rerankModelId 无处可指。
--
-- 规则与 vision/video 一致：rerank 是「推理类」模型，不需要向量维度，
-- embedding_dim 必须为 NULL（维度是 embedding 的专属契约，核心 B 索引要用）。
--
-- 为什么新增脚本而不是改 V2.9：Flyway 已执行脚本的 checksum 含注释，改一个字符就会
-- 校验失败，只能升版本号。本模块号段为 V2.9.x，故用 V2.9.2。
-- =============================================================================

ALTER TABLE model_config DROP CONSTRAINT IF EXISTS ck_model_config_model_type;
ALTER TABLE model_config ADD CONSTRAINT ck_model_config_model_type
    CHECK (model_type IN ('chat', 'embedding', 'vision', 'video', 'rerank'));

ALTER TABLE model_config DROP CONSTRAINT IF EXISTS ck_model_config_embedding_dim;
ALTER TABLE model_config ADD CONSTRAINT ck_model_config_embedding_dim CHECK (
    (model_type = 'embedding' AND embedding_dim IS NOT NULL AND embedding_dim > 0)
    OR (model_type IN ('chat', 'vision', 'video', 'rerank') AND embedding_dim IS NULL)
);

COMMENT ON COLUMN model_config.model_type IS
    '模型类型：chat 对话 / embedding 向量 / vision 视觉理解 / video 视频生成 / rerank 重排';
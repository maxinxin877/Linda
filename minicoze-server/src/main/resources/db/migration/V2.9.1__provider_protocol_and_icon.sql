-- =============================================================================
-- V2.9.1  模型管理二期 —— 服务商接入 Anthropic 协议 + 图标改存 fileId
-- 版本归属：二期（V2.9 前缀），与一期 V1.9 迁移链完全隔离
--
-- 为什么现在才放开 protocol：一期只接了 OpenAI 兼容协议，CHECK 直接锁死 'openai'。
-- 二期要接 Anthropic（/v1/messages + x-api-key + anthropic-version），
-- 协议差异必须体现在数据上，否则"存了也用不上"。
--
-- 🔴 protocol 仍然是"创建后不可修改"的跨模块契约：agent/model 侧已按 code 匹配，
--    改协议等于换一套调用方式，只能删了重建。
-- =============================================================================

ALTER TABLE model_provider DROP CONSTRAINT IF EXISTS ck_model_provider_protocol;
ALTER TABLE model_provider ADD CONSTRAINT ck_model_provider_protocol
    CHECK (protocol IN ('openai', 'anthropic'));

COMMENT ON COLUMN model_provider.protocol IS
    '接入协议：openai = OpenAI 兼容（/chat/completions）、anthropic = Anthropic Messages（/messages）；创建后不可修改';

-- 图标改为存上传返回的 fileId（桶是私有的，裸 URL 在浏览器里打不开）。
-- 内置服务商继续留空，由前端按 code 内置品牌图标；自定义服务商可存 fileId。
COMMENT ON COLUMN model_provider.icon IS
    '图标文件名标识：为空走前端内置品牌图标；有值时存 /upload 返回的 fileId（数字），前端经 /upload/files/{id}/raw 渲染';
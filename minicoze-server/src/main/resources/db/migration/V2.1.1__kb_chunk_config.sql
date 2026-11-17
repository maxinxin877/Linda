-- =============================================================================
-- V2.1.1  知识库二期 —— 切片配置落库 + 切片页码
-- 版本归属：二期（V2.1 前缀 = 核心 B 知识库），与一期 V1.1 迁移链完全隔离
--
-- 背景：
--   一期的切片参数是写死的（chunkSize=500 / overlap=50），knowledge_document.chunk_config
--   这一列虽已在 V1.1 建好，但实体没映射、登记参数校验完就被丢弃 —— 等于有列无配置。
--   二期要把「切分策略」变成真配置：库级默认 + 文档级覆盖，落到文档行上做快照。
--
-- 为什么用快照而不是「每次实时继承库级默认」：
--   库级默认改了，存量文档的切片不会自动变（切片是已经写死的历史事实）。
--   要换策略必须显式 reparse —— 否则用户会看到「我改了设置，历史文档的切片怎么没动」
--   这种说不清的 behaviour。快照让「这个文档当时是按什么策略切的」可追溯。
--
-- 🔴 幂等：二期脚本一律写成幂等（ADD COLUMN IF NOT EXISTS）。
--    一期的 V1.2.2 是裸 ALTER TABLE，结构不全的库一开 Flyway 就在那里报 duplicate column，
--    根本执行不到这里。
-- =============================================================================

-- 库级默认切片配置：为空表示「不设默认」，新登记文档走全局默认档
ALTER TABLE knowledge_base
    ADD COLUMN IF NOT EXISTS chunk_config JSONB;

COMMENT ON COLUMN knowledge_base.chunk_config IS
    '库级默认切片配置：{strategy,chunkSize,overlap,boundary}；为空表示不设默认，新登记文档走全局默认档';

-- 文档级切片配置快照：登记/reparse 时写入实际生效的那一套配置
-- （knowledge_document.chunk_config 列在 V1.1 已建，此处只补注释与幂等兜底）
ALTER TABLE knowledge_document
    ADD COLUMN IF NOT EXISTS chunk_config JSONB;

COMMENT ON COLUMN knowledge_document.chunk_config IS
    '文档切片配置快照：登记或 reparse 时实际生效的 {strategy,chunkSize,overlap,boundary}；为空按全局默认档处理';

-- 切片页码：PDF 才有意义，其它格式恒为 NULL
ALTER TABLE knowledge_chunk
    ADD COLUMN IF NOT EXISTS page_start INT;

ALTER TABLE knowledge_chunk
    ADD COLUMN IF NOT EXISTS page_end INT;

COMMENT ON COLUMN knowledge_chunk.page_start IS
    '切片起始页（PDF 页码，从 1 开始）；非 PDF 格式为 NULL';

COMMENT ON COLUMN knowledge_chunk.page_end IS
    '切片结束页（PDF 页码，从 1 开始）；非 PDF 格式为 NULL';

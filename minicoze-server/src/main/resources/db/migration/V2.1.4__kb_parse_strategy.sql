-- =============================================================================
-- V2.1.4  PDF 解析策略：记录「这份文档实际用哪种策略解析出来的」
--
-- 为什么单独列而不是塞进 parse_config JSONB：
--   parse_config 是「登记时的配置快照」（意图），而这里的字段是「运行结果」（事实）。
--   两者语义不同：查「哪些文档走了 OCR」应该能直接用 SQL 过滤，不需要解 JSONB。
--
-- 只加可空列：回滚代码后旧代码仍可运行（不读这些列），存量行为不变。
-- =============================================================================

ALTER TABLE knowledge_document
    ADD COLUMN IF NOT EXISTS parse_strategy VARCHAR(16) NULL,
    ADD COLUMN IF NOT EXISTS parse_ms       INT          NULL,
    ADD COLUMN IF NOT EXISTS parse_warnings TEXT         NULL;

COMMENT ON COLUMN knowledge_document.parse_strategy IS
    'PDF 实际解析策略：FAST / STANDARD / OCR / PRECISE；非 PDF 或未解析时为 NULL';
COMMENT ON COLUMN knowledge_document.parse_ms IS
    '解析耗时（毫秒，含检测与策略执行）';
COMMENT ON COLUMN knowledge_document.parse_warnings IS
    '非致命解析提示（质量门/策略降级），一行一条；脱敏后写入，不含正文与密钥';
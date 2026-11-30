-- =============================================================================
-- V2.1.5  parse_strategy 加宽：允许记录"基础策略 + 补扫"的复合值
--
-- 背景：解析结果现在会写复合策略（如 FAST+OCR / STANDARD+OCR+PRECISE），
-- 用于区分"表格增强"与"云端补扫"各自是否发生。
-- V2.1.4 建列时按单值 16 字符设计，STANDARD+OCR+PRECISE 有 20 字符，
-- 写入会因超长失败（PG 不允许静默截断）。
--
-- 只放宽长度，不改默认值/可空性；历史数据不受影响。
-- =============================================================================

ALTER TABLE knowledge_document
    ALTER COLUMN parse_strategy TYPE VARCHAR(64);

COMMENT ON COLUMN knowledge_document.parse_strategy IS
    'PDF 实际解析策略，复合值用 + 连接：FAST / STANDARD / OCR / PRECISE 的组合，'
    '如 FAST+OCR、STANDARD+PRECISE、STANDARD+OCR+PRECISE；非 PDF 或未解析时为 NULL';
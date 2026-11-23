-- 文档附件缓存提取正文
--
-- 为什么落库：50 页 PDF 用 PDFBox 解析约 1~2 秒。对话每轮都要组装上下文，
-- 若不缓存，每轮都重解析一次，首字延迟直接翻倍。存下来之后是 0。
-- 与同一张表上已有的 vision_summary / vision_failed 是同一套思路：
-- 「解析一次，之后复用」，IMAGE 走视觉描述，DOCUMENT 走文本提取。
--
-- 为什么存在这张表而不是 message.metadata：
-- - 同一条消息最多 3 个附件，每个都有各自的提取结果，metadata 放不下这种结构
-- - 附件删除/purge 时会连带清理，而 metadata 是消息级的，粒度不对
--
-- 为什么是 TEXT 而不是 VARCHAR(n)：
-- 提取正文按预算截断后最长约 3600 字符，但原始长度要单独记录（doc_chars），
-- 且将来放宽预算时不该再改表。PG 的 TEXT 走 TOAST，不占行内空间。

ALTER TABLE message_attachment
    ADD COLUMN IF NOT EXISTS doc_text      TEXT,
    ADD COLUMN IF NOT EXISTS doc_chars     INTEGER,
    ADD COLUMN IF NOT EXISTS doc_truncated BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN message_attachment.doc_text IS
    '文档提取正文（已按 token 预算截断）；IMAGE 类型恒为 NULL';
COMMENT ON COLUMN message_attachment.doc_chars IS
    '截断前的原始字符数，用于告知用户「丢了多少」；未解析时为 NULL';
COMMENT ON COLUMN message_attachment.doc_truncated IS
    '正文是否因超出预算被截断；用户据此知道需要追问具体位置';

-- 幂等：multcoze 的迁移一律写成可重复执行（IF NOT EXISTS）。
-- 注意：本脚本一旦在某环境执行过，注释也不能再改 —— Flyway 的 checksum 含注释。
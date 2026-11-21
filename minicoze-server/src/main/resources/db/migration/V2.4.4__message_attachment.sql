-- V2.4.4：消息附件（对话上传图片与文档）
--
-- 背景：对话此前只能发纯文本。用户传图/传文档后，需要一个地方记录
-- 「这条消息带了哪些附件」「附件是什么类型」「视觉模型给了什么描述」。
--
-- 为什么单独建表而不是塞进 message.metadata（JSONB）：
-- - 要按 file_id 反查（删除文件时得知道哪些消息引用过它，否则会留下悬空引用）
-- - 要按 message_id 批量取（渲染历史消息时一次查出该条的所有附件）
-- - vision_summary 可能较长，放进 metadata 会让那条 JSON 变得很大，
--   而该字段只在排查时用得到，不该拖累每次读消息的体积
--
-- 为什么没有 deleted_at：与 message 一样属于流水表，团队规范明确流水表无软删列。
-- 附件记录随消息生命周期走，消息不软删，附件也不软删。

CREATE TABLE IF NOT EXISTS message_attachment (
    id              BIGINT      PRIMARY KEY,
    -- 逻辑关联 message.id：与项目其他表一致，不建物理外键
    -- （会话清理是先删 message 再删本轮记录，物理外键会让顺序变得脆弱）
    message_id      BIGINT      NOT NULL,
    -- 冗余一份 conversation_id：按会话批量查附件时省一次 join
    conversation_id BIGINT      NOT NULL,
    -- 逻辑关联 sys_file.id。存 id 不存 url：
    -- url 可被伪造成任意地址，后端拿服务端凭据去读等于 SSRF
    file_id         BIGINT      NOT NULL,
    -- 用户上传时的原始文件名，前端展示与「模型看到了什么」排查用
    file_name       VARCHAR(255),
    -- IMAGE / DOCUMENT，决定后续处理路径（图片走视觉模型，文档走文本提取）
    kind            VARCHAR(16) NOT NULL,
    -- 视觉模型生成的图片描述。DOCUMENT 为 NULL
    vision_summary  TEXT,
    -- 视觉调用是否失败。排查「模型说没看到图」时，靠它区分
    -- 「视觉调用挂了」还是「描述生成成功但模型没采纳」
    vision_failed   BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMP   NOT NULL,
    CONSTRAINT ck_attachment_kind CHECK (kind IN ('IMAGE', 'DOCUMENT'))
);

COMMENT ON TABLE message_attachment IS '消息附件：用户在本轮对话上传的图片与文档';
COMMENT ON COLUMN message_attachment.kind IS 'IMAGE 走视觉模型转描述；DOCUMENT 走文本提取';
COMMENT ON COLUMN message_attachment.vision_summary IS '图片的视觉描述；DOCUMENT 为 NULL';
COMMENT ON COLUMN message_attachment.vision_failed IS '视觉调用是否失败，用于区分「调用挂了」与「描述未被采纳」';

-- 按消息取附件（渲染历史消息时最常用）
CREATE INDEX IF NOT EXISTS idx_attachment_message ON message_attachment (message_id);

-- 按文件反查引用（删除文件前确认是否还被消息引用）
CREATE INDEX IF NOT EXISTS idx_attachment_file ON message_attachment (file_id);

-- 按会话批量取（会话导出、清理时用）
CREATE INDEX IF NOT EXISTS idx_attachment_conversation ON message_attachment (conversation_id);

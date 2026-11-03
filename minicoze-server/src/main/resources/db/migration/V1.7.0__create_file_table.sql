-- V1.7.0__create_file_table.sql
-- 模块：文件服务
-- 说明：用于记录全站上传到 OSS 的文件元数据

CREATE TABLE IF NOT EXISTS sys_file (
    id BIGINT PRIMARY KEY,
    file_name VARCHAR(255) NOT NULL,
    file_url VARCHAR(500) NOT NULL,
    file_size BIGINT NOT NULL,
    file_type VARCHAR(50) NOT NULL,
    mime_type VARCHAR(100),
    uploader_id VARCHAR(50),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 表注释
COMMENT ON TABLE sys_file IS '文件资源表：存储全站上传文件的元数据（不存文件实体）';

-- 字段注释
COMMENT ON COLUMN sys_file.id IS '主键 ID（雪花算法生成）';
COMMENT ON COLUMN sys_file.file_name IS '原始文件名（例如：产品手册.pdf）';
COMMENT ON COLUMN sys_file.file_url IS '文件在 OSS 上的完整访问 URL';
COMMENT ON COLUMN sys_file.file_size IS '文件大小（字节）';
COMMENT ON COLUMN sys_file.file_type IS '业务分类（avatar-头像 / image-图片 / file-普通文档）';
COMMENT ON COLUMN sys_file.mime_type IS 'MIME 类型（例如：image/png, application/pdf）';
COMMENT ON COLUMN sys_file.uploader_id IS '上传人用户 ID（关联用户表，可为空）';
COMMENT ON COLUMN sys_file.created_at IS '上传时间';
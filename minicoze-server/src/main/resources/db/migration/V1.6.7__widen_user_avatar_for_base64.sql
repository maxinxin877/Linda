-- V1.6.7__widen_user_avatar_for_base64.sql
-- 基础A：头像改为前端压缩后的 base64 data URL 直接存库，不再依赖 OSS 外链。
-- 256x256 JPEG 的 base64 约 1~3 万字符，VARCHAR(512) 装不下。
-- 用 TEXT 而不是继续加宽 varchar：PostgreSQL 里两者底层同为 varlena，性能与占用一致，
-- 真正的上限由应用层 UpdateProfileRequestDTO 的 @Size(max = 200000) 把守。
ALTER TABLE "user" ALTER COLUMN avatar TYPE TEXT;

COMMENT ON COLUMN "user".avatar IS
    '头像：https:// 外链，或 image 类型的 base64 data URL（前端已压缩到 256x256 以内）';

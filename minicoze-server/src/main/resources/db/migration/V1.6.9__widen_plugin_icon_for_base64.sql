-- V1.6.9__widen_plugin_icon_for_base64.sql
-- 基础A：插件图标改为「选本地图片 → 前端 canvas 压成 base64 data URL → 直接存库」，
-- 与个人中心头像（V1.6.7）同一套做法。不再填 OSS / 外链 URL。
-- 256x256 JPEG 的 base64 约 1~3 万字符，VARCHAR(255) 装不下；
-- 超限不会得到干净的参数错误，会撞数据库列宽变成 500，所以必须在这一层放开。
-- 用 TEXT 而不是继续加宽 varchar：PostgreSQL 里两者底层同为 varlena，性能与占用一致。
-- 注意 plugin 表 DDL 属核心F（V1.5），这里只改自己号段的新脚本，不动已执行的 V1.5。
ALTER TABLE plugin ALTER COLUMN icon TYPE TEXT;

COMMENT ON COLUMN plugin.icon IS
    '插件图标：image 类型的 base64 data URL（前端已压缩到 256x256 以内），空串/NULL 时前端回落内置图标';

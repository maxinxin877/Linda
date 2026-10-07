-- minicoze-server/src/main/resources/db/migration/V1__baseline.sql
-- 基线迁移。骨架阶段**不含任何业务表设计**，本文件只用于打通迁移链路（Flyway 会记录 checksum）。
--
-- 团队约定：
--   1) 文件命名 V{版本}__{小写描述}.sql（如 V2__create_agent_table.sql），版本号只增不改；
--   2) 已执行过的脚本**禁止修改**：Flyway 会校验 checksum，改动会导致启动校验失败；
--   3) 业务表由表结构负责人评审 docs/03-数据库DDL.sql 后拆分为 V2、V3… 提交，禁止手工连库改表；
--   4) 本文件仅作占位，后续不要在此追加业务表。

-- 占位语句：确保脚本可执行（无需建表）
SELECT 1;

-- =====================================================================
-- V1.6.4  核心 A —— 三张资源绑定表补 created_by（归属用户）
-- 负责人：甘家源（合并方 朱涛 已改为幂等，原因见下）
--
-- 🔴 本脚本必须幂等：合并 g-jiayuan 时全量测试 62 个用例集体报
--    「ApplicationContext failure threshold exceeded」，看着像断言不符，
--    实则容器根本没起来，真因是这句：
--        ERROR: column "created_by" of relation "agent_kb_binding" already exists
--
--    因为 agent_kb_binding 这张表由核心 B 在 V1.1__kb_tables.sql 创建时
--    **就已经带了 created_by 列**（V1.1:111）。而 agent_plugin_binding /
--    agent_workflow_binding 分别在 F 的 V1.5、C 的 V1.2 里建，两张都没有
--    这一列，所以原来那句裸 ADD COLUMN 在三张表上的命运完全不同：
--      · kb_binding       → 必然报「列已存在」，整个应用起不来
--      · plugin/workflow  → 正常加列
--    裸 ALTER 只在「全新空库、且 A 的迁移先于 B/C/F」时才不炸，
--    而版本号 1.1/1.2/1.5 都早于 1.6.4，这个前提永远不成立。
--
--    与 V1.6.3 同一处理原则：只做「补齐」，已存在就跳过。
--    注意 Flyway checksum 含注释——本脚本尚未在任何环境执行成功过
--    （执行即在第一句失败），故此处修改是安全的；一旦某处执行成功，
--    连注释都不能再动，只能升版本号。
-- =====================================================================

-- 1. agent_kb_binding：V1.1 已建该列（NOT NULL 无默认值？否——V1.1 里是可空 BIGINT），
--    这里纯粹为了「别的环境若没建过」兜底，正常情况是 no-op。
ALTER TABLE agent_kb_binding
    ADD COLUMN IF NOT EXISTS created_by BIGINT;

CREATE INDEX IF NOT EXISTS idx_agent_kb_created_by
    ON agent_kb_binding(created_by)
    WHERE deleted_at IS NULL;

-- 2. agent_plugin_binding：F 的 V1.5 建表未含此列，这里是真正的新增
ALTER TABLE agent_plugin_binding
    ADD COLUMN IF NOT EXISTS created_by BIGINT;

CREATE INDEX IF NOT EXISTS idx_agent_plugin_created_by
    ON agent_plugin_binding(created_by)
    WHERE deleted_at IS NULL;

-- 3. agent_workflow_binding：C 的 V1.2 建表未含此列，同样是真正新增
ALTER TABLE agent_workflow_binding
    ADD COLUMN IF NOT EXISTS created_by BIGINT;

CREATE INDEX IF NOT EXISTS idx_agent_workflow_created_by
    ON agent_workflow_binding(created_by)
    WHERE deleted_at IS NULL;
-- =============================================================================
-- V2.9.3__model_name_soft_delete_unique.sql
-- 模块：基础 D（模型配置管理）　号段：V2.9.x　依据：docs/08 §6.1.2
-- =============================================================================
--
-- 要解决的问题：删除一个模型后，用同一个名字重新创建，永远报 44006「模型名称已存在」，
-- 而列表页按 deleted_at IS NULL 过滤、根本看不到那条记录 —— 用户无法自查。
--
-- 根因：唯一约束与软删除天然冲突。uk_model_config_name 只看 (created_by, name)，
-- 不区分 deleted_at，于是被软删的行仍然占着那个名字。V1.9 当年就是刻意这么设计的
-- （注释写明「软删后不可复用」），但它带来的体验是「列表里查不到，却建不了」。
--
-- 改法：换成部分唯一索引，只约束未删除的行。
-- - 软删后名字立即可复用；
-- - 同时存活的两个同名模型仍然被拦（索引照样生效）；
-- - 约束名一并换掉（加 _active 后缀），避免有人照着旧名 uk_model_config_name 去排查。
--
-- 与应用层口径的绑定（只改一边等于没改）：
-- ModelConfigMapper.xml 的 countNameConflict 同步加了 deleted_at IS NULL。
-- 若只改本脚本不改 SQL，应用层会先抛 44006；若只改 SQL 不改本脚本，
-- 数据库约束会抛 23505 并被 ModelConfigServiceImpl 的 catch 转成同一个 44006。
--
-- 幂等：DROP ... IF EXISTS + CREATE UNIQUE INDEX IF NOT EXISTS，可重复执行。
-- 注意本脚本版本号小于已应用的 2.10.1，靠 application.yml 的 flyway.out-of-order=true 补跑。
-- =============================================================================

ALTER TABLE model_config DROP CONSTRAINT IF EXISTS uk_model_config_name;

CREATE UNIQUE INDEX IF NOT EXISTS uk_model_config_name_active
    ON model_config (created_by, name) WHERE deleted_at IS NULL;

COMMENT ON INDEX uk_model_config_name_active IS
    '同一创建人下存活（deleted_at IS NULL）的模型名唯一；已软删行不参与，名字可复用';
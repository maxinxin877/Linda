-- =====================================================================
-- V1.6.10  用户自建的插件不再标成内置
-- 负责人：基础 A（王凝）
--
-- 背景：PluginServiceImpl.createPlugin 原先不看来源一律写 type = 'builtin'，
--       于是在插件市场点「新建插件」做出来的东西，卡片和详情页都显示
--       「内置插件」。这些插件既不归平台维护、Python 侧也没有对应实现，
--       标成内置是错的，还会让人以为「内置的不敢删」。
--       代码侧改成写 'custom'，前端据此显示「自定义插件」。
--
-- 🔴 为什么必须连 UPDATE 一起跑：type 只在创建那一刻赋值，改代码只影响
--    以后新建的行。存量那几行仍是 builtin，不补这一刀，已经建好的自建插件
--    永远顶着「内置」的标签，删除按钮也永远不出现。
--
-- 为什么用 code 白名单而不是 id：内置那 5 个的 id 在 V1.5.1 / V1.5.3 里是
--    1001 / 1002 / 1004 / 2000000000000000004 / 2000000000000000005，但 id 会因
--    手工补插、删库重建而变，code 才是两份种子脚本共同约定的标识。
--    1.6.10 之前 V1.5.5 已把 plugin.code 里的双下划线改成单下划线，
--    所以这里写 http_request / math_calculator，不是 http__request。
--
-- 白名单和「用户能不能自己起这个 code」是同一个口径：
--    PluginServiceImpl.RESERVED_PLUGIN_CODE_PREFIXES 拦掉了
--    system / weather / search / http / math 打头的自建 code，
--    因此「不在白名单里」必然不是内置插件，两个集合不会重叠。
--
-- ⚠️ 留给以后的一条约束：若核心 F 再往 V1.5.x 段加内置种子，必须把新 code
--    同步补进本脚本的白名单。空库重放时 1.5.x 全部排在 1.6.10 前面，
--    漏补的话那份新种子会被下面的 UPDATE 刷成 custom。
--
-- 与 ck_plugin_type 的先后关系：CHECK 原先只放行 builtin / http，
--    'custom' 会被 PG 以 23514 拒绝。上线顺序必须是先跑本脚本再换代码，
--    反过来的窗口期里新建插件会直接 500。
-- =====================================================================

ALTER TABLE plugin DROP CONSTRAINT ck_plugin_type;

ALTER TABLE plugin
    ADD CONSTRAINT ck_plugin_type CHECK (type IN ('builtin', 'http', 'custom'));

COMMENT ON CONSTRAINT ck_plugin_type ON plugin IS
    'builtin = 平台种子脚本维护的内置插件，不可删；custom = 用户在插件市场自建，可删；http 保留给后来的 HTTP 型插件。';

-- 存量自建插件改标 custom：内置 5 个的 code 之外的一律算自建。
UPDATE plugin
SET type       = 'custom',
    updated_at = CURRENT_TIMESTAMP
WHERE type = 'builtin'
  AND code NOT IN ('weather', 'search', 'system', 'http_request', 'math_calculator');

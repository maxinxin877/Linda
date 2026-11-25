-- =====================================================================
-- 手工修复脚本：plugin_tool.code / plugin.code 里的双下划线残留
-- 负责人：核心 F（插件）
--
-- 为什么放在 db/repair 而不是 db/migration：
--   触发场景是「V1.5.8 之前库里已经有脏数据」——V1.5.8 本身在启动时就会
--   失败，而 Flyway 只按版本号升序执行，任何更高版本号（V2.x）都排在它后面，
--   等不到执行机会。所以只能人工先跑本脚本，再让 V1.5.8 自己跑过。
--   做成迁移反而会掩盖问题：它永远轮不到第一次失败的场景。
--
-- 背景：V1.5.8 的数据清理是按 (plugin_id, code) 精确匹配的 7 条白名单，
--   而它末尾加的 CHECK 约束是全表生效。历史库里的内置工具被复制成别的
--   插件 id（例如 weather__get_weather 挂在 plugin_id=2113812744391868418
--   上），不在白名单里 → 约束创建失败 → Flyway 失败 → 整个应用起不来。
--   报错原文：
--     check constraint "chk_plugin_tool_code_no_separator" of relation
--     "plugin_tool" is violated by some row
--
-- 本脚本只改数据，不加约束：约束留给 V1.5.8 自己加，避免两边都 ADD 时报
--   "constraint already exists"。
--
-- 幂等：每一步都带目标值判断，可重复执行。
-- 使用：docker exec -i minicoze-postgres psql -U minicoze -d minicoze \
--         -v ON_ERROR_STOP=1 -f /path/to/this.sql
-- =====================================================================

-- ① 按「该插件自己的 code + __」剥离前缀
--    覆盖：内置工具被复制到另一个 plugin_id（code 前缀仍是原插件的）
UPDATE plugin_tool t
   SET code = substring(t.code FROM char_length(p.code) + 3)
  FROM plugin p
 WHERE t.plugin_id = p.id
   AND t.code LIKE p.code || '\_\_%';

-- ② 兜底：按最后一个 __ 之后截断
--    覆盖 ① 处理不到的情况（前缀与插件 code 对不上、或历史上改过 code）。
--    只在同插件下不产生重名时才改：uk_tool_plugin_code 是唯一索引，
--    撞上就直接整句报错，反而更难定位。
UPDATE plugin_tool t
   SET code = regexp_replace(t.code, '^.*__', '')
 WHERE t.code LIKE '%\_\_%'
   AND NOT EXISTS (
         SELECT 1
           FROM plugin_tool x
          WHERE x.plugin_id = t.plugin_id
            AND x.id <> t.id
            AND x.code = regexp_replace(t.code, '^.*__', '')
       );

-- ③ 断言：还有残留就带清单报错，别等到加约束时只给一句 "violated by some row"
DO $$
DECLARE
    bad TEXT;
BEGIN
    SELECT string_agg(plugin_id || ':' || code, ', ')
      INTO bad
      FROM plugin_tool
     WHERE code LIKE '%\_\_%';
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION '仍有 tool.code 含双下划线，需人工确认改法: %', bad;
    END IF;
END $$;

-- ④ plugin.code 侧同样有双下划线时一并处理
--    运行时的工具名是 plugin.code + '__' + tool.code，
--    若 plugin.code 自带 __，模型看到的就是 http__request__request 这种
--    重复形态，会返回空 function.name（V1.5.8 注释里记录的故障）。
--    这一步在大多数库上匹配 0 行（V1.5.5 已加过 chk_plugin_code_no_separator），
--    保留是因为本地手工建库时该约束可能没生效。
UPDATE plugin p
   SET code = regexp_replace(p.code, '__.*$', '')
 WHERE p.code LIKE '%\_\_%'
   AND NOT EXISTS (
         SELECT 1 FROM plugin o
          WHERE o.id <> p.id
            AND o.code = regexp_replace(p.code, '__.*$', '')
       );

-- ⑤ 结果清单：tool.code 与 plugin.code 都应为 0 行
SELECT t.plugin_id, p.code AS plugin_code, t.code AS tool_code
  FROM plugin_tool t
  LEFT JOIN plugin p ON p.id = t.plugin_id
 ORDER BY t.plugin_id, t.code;

SELECT p.id, p.code, p.name
  FROM plugin p
 WHERE p.code LIKE '%\_\_%';

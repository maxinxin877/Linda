-- V1.6.1__fix_timestamp_columns.sql
-- 基础 A（用户身份 / 插件工具）一期 Flyway 版本前缀：V1.6.x
-- 修复：创建时间/更新时间列原为 TIMESTAMP WITH TIME ZONE，而 Java 实体与 VO 使用的是
-- java.time.LocalDateTime。PostgreSQL JDBC 驱动无法把带时区的 timestamptz 转换成 LocalDateTime，
-- 于是查询一命中已有数据行就抛 BadSqlGrammarException，接口返回 500。
-- 现象：注册「成功」（查重时结果集为空，不做类型转换），但随后用同一账号登录必失败。
--
-- 处理：把这几列改成不带时区的 TIMESTAMP，与实体类型对齐。
-- 幂等：只处理当前仍是 timestamptz 的列，重复执行无副作用（不会造成二次时区偏移）。

DO $$
DECLARE
    rec RECORD;
BEGIN
    FOR rec IN
        SELECT c.table_name, c.column_name
        FROM information_schema.columns c
        WHERE c.table_schema = 'public'
          AND c.table_name IN ('user', 'plugin', 'plugin_tool', 'agent_tool_binding')
          AND c.column_name IN ('created_at', 'updated_at')
          AND c.data_type = 'timestamp with time zone'
        ORDER BY c.table_name, c.column_name
    LOOP
        EXECUTE format(
            'ALTER TABLE %I ALTER COLUMN %I TYPE TIMESTAMP WITHOUT TIME ZONE USING %I AT TIME ZONE ''Asia/Shanghai''',
            rec.table_name, rec.column_name, rec.column_name
        );
    END LOOP;
END $$;

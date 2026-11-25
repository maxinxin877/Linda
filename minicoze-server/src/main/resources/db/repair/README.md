# db/repair —— 手工修复脚本

这里的 SQL **不参与 Flyway 迁移**，不会被自动执行，只在遇到已知的「库数据脏了、迁移在别人库上跑不过」时人工跑一次。

和 `db/migration` 的区别：

- `db/migration` 只能向前加版本号，已执行的脚本一个字都不能改（checksum 会失败）。
- 有些故障的修复动作必须**排在某个已发布迁移之前**执行才有意义，而 Flyway 只按版本号升序跑，任何新版本号都排在它后面 → 只能人工介入。这类脚本放这里。

## 2026-11-25-normalize-plugin-tool-code.sql

**症状**：后端起不来，Flyway 报

```
Flyway 迁移 V1.5.8__remove_builtin_tool_code_prefix.sql
在创建 chk_plugin_tool_code_no_separator 约束时失败：
SQL State: 23514
原因: plugin_tool.code 仍存在包含 "__" 的记录。
```

**原因**：`V1.5.8` 的数据清理是按 `(plugin_id, code)` 精确匹配的 7 条白名单，而它末尾加的 `CHECK` 约束对全表生效。历史库里同一个内置工具被复制到别的 `plugin_id`（例如 `weather__get_weather` 挂在 `plugin_id=2113812744391868418` 上）就不在白名单里，约束创建失败 → 迁移失败 → 应用起不来。

**用法**（三步，缺一不可）：

```bash
# 1. 清理脏数据
docker exec -i minicoze-postgres psql -U minicoze -d minicoze -v ON_ERROR_STOP=1 \
  < minicoze-server/src/main/resources/db/repair/2026-11-25-normalize-plugin-tool-code.sql

# 2. 如果 flyway_schema_history 里留了失败记录，清掉（PG 下 DDL 会回滚，通常没有）
docker exec -i minicoze-postgres psql -U minicoze -d minicoze \
  -c "SELECT installed_rank, version, script, success FROM flyway_schema_history WHERE success = false;"
docker exec -i minicoze-postgres psql -U minicoze -d minicoze \
  -c "DELETE FROM flyway_schema_history WHERE success = false;"

# 3. 重启后端，让 V1.5.8 自己把约束加上
```

脚本本身幂等，可以重复执行；它**只改数据不加约束**，约束交给 `V1.5.8` 加，避免两边都 `ADD CONSTRAINT` 时报 `already exists`。

**为什么不能写成 V2.x 迁移**：`V1.5.8` 还没成功过时它自己就是阻塞点，新版本号排在它后面永远轮不到；写成迁移只能覆盖「V1.5.8 已成功、数据后来又脏了」这种不存在的场景（约束建好之后脏数据插不进来）。

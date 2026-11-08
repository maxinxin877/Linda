# 内置插件 code 命名改造方案（plugin.code 禁止含 `__`）

> **对接方**：核心 F（插件模块）
> **提出方**：核心 E（朱涛）
> **状态**：待核心 F 确认后执行
> **日期**：2026-11-07

---

## 一、背景：现在出了什么问题

内置插件「计算器」和「HTTP 请求」**在 Agent 对话里永远调不通**，报：

```
HTTP 404 {"code":40400,"message":"该插件下工具不存在"}
```

实测日志（traceId `bf817057c74944bcaba7922744102b02`）：

```
[runtime] 工具执行失败 toolName=math__calculator__math__calculator
  reason=插件执行返回 HTTP 404: {"code":40400,"message":"该插件下工具不存在"}
```

用户在链路追踪页面**看不到这次失败**——因为 404 发生在写 `plugin_invocation` 之前，一条记录都没落库。

### 根因

核心 E（`AgentConfigServiceImpl`）把工具名编码成：

```
${plugin.code} + "__" + ${tool.code}
```

而 `V1.5.1` 插入的两个内置插件，**`plugin.code` 与 `plugin_tool.code` 完全相同**：

| plugin.code | plugin_tool.code | 拼出来的工具名 |
|---|---|---|
| `math__calculator` | `math__calculator` | `math__calculator__math__calculator` |
| `http__request` | `http__request` | `http__request__http__request` |

Python 侧要从工具名反推 `tool.code`，按第一个 `__` 切开得到：

```
calculator__math__calculator   ← 错误
```

核心 F 按 `(plugin_id, code) = (2000000000000000005, 'calculator__math__calculator')` 查询，自然查不到 → 404。

**注意：这不是核心 F 写错了。** 数据完全合法（`plugin_tool` 的唯一约束是 `(plugin_id, code)`，允许与 `plugin.code` 相同），接口行为也正确。问题出在核心 E 的工具名编码方式依赖了一个**从未写进契约、也没有任何约束保证**的隐含假设：

> 「`plugin.code` 不含 `__`」

`math__calculator` 这个 code 从第一天就打破了这个假设。

---

## 二、目标

从**数据源头**消除工具名拼接的歧义：

1. 给 `plugin.code` 加数据库约束，禁止包含 `__`
2. 把现有两个违规的内置插件 code 改成单下划线
3. 同步修改代码里硬编码旧 code 的位置

---

## 三、现状核查（已在本地库实测）

### 3.1 违规数据

```sql
SELECT id, code FROM plugin WHERE code LIKE '%\_\_%';
```

| id | code | name |
|---|---|---|
| 2000000000000000004 | `http__request` | HTTP 请求 |
| 2000000000000000005 | `math__calculator` | 计算器 |

**3 个插件里有 2 个违规。**

### 3.2 `tool.code` 含 `__` 是合法的，不需要改

```sql
SELECT code FROM plugin_tool WHERE code LIKE '%\_\_%';
```

| code | 所属插件 | 说明 |
|---|---|---|
| `system__echo_text` | e2e | 合法，`tool.code` 允许含 `__` |
| `http__request` | http__request | 合法（保持不动） |
| `math__calculator` | math__calculator | 合法（保持不动） |

**约束只能加在 `plugin.code` 上，不能加在 `tool.code` 上。**

### 3.3 数据库外键全部按 id 关联，改 code 安全

| 表 | 关联字段 | 受影响？ |
|---|---|---|
| `agent_plugin_binding` | `plugin_id` | 否 |
| `plugin_invocation` | `plugin_id` | 否 |
| `plugin_tool` | `plugin_id` | 否 |

改 `plugin.code` 不会破坏任何关联关系。

### 3.4 代码硬编码清单（**必须同步改，共 3 个文件 8 行**）

| # | 文件 | 行 | 内容 | 归属 |
|---|---|---|---|---|
| 1 | `minicoze-ai/app/agent/plugin_tools.py` | 127 | `name = "math__calculator"` | 核心 F |
| 2 | 同上 | 150 | `name = "http__request"` | 核心 F |
| 3 | 同上 | 181 | `"math__calculator": CalculatorTool(),` | 核心 F |
| 4 | 同上 | 182 | `"http__request": HttpRequestTool()` | 核心 F |
| 5 | `minicoze-server/.../plugin/service/impl/PluginServiceImpl.java` | 63 | `"http__request",` | 核心 F |
| 6 | 同上 | 64 | `"math__calculator"` | 核心 F |

> `PluginServiceImpl` 的 `BUILT_IN_TOOLS`（L58-65）用于 L122 的白名单校验
> `if (!BUILT_IN_TOOLS.contains(request.getCode()))`。
> **改 code 后不同步这里，内置工具会被判定为非内置工具而拒绝**（报"一期系统暂不支持自定义工具"）。

---

## 四、修改方案

### 4.1 命名对照

只改 `plugin.code`，**`tool.code` 保持不变**：

| 现 `plugin.code` | 新 `plugin.code` | `tool.code`（不变） | 拼接结果 |
|---|---|---|---|
| `http__request` | `http_request` | `http__request` | `http_request__http__request` |
| `math__calculator` | `math_calculator` | `math__calculator` | `math_calculator__math__calculator` |

改完后 Python 剥掉已知前缀，得到正确的 `tool.code`：`http__request` / `math__calculator` ✅

> **为什么不把 `tool.code` 也简化**：`tool.code` 含 `__` 完全合法，而且它是拼接的后一段，不影响解析。动它收益为零、风险更大。

### 4.2 迁移脚本

建议版本号 `V1.5.5`（当前 `V1.5.x` 最新是 `V1.5.4`，`V1.4.x` 是核心 E 的号段，不要混用）。

放到 `minicoze-server/src/main/resources/db/migration/V1.5.5__rename_builtin_plugin_codes.sql`：

```sql
-- =====================================================================
-- V1.5.5  内置插件 code 改名：plugin.code 禁止含 __
-- 负责人：（核心 F）
--
-- 背景：核心 E 把工具名编码为 ${plugin.code}__${tool.code}。
--       math__calculator / http__request 这两个内置插件的 plugin.code
--       含 __，且与 tool.code 完全相同，拼出的工具名如
--       math__calculator__math__calculator 无法正确反推 tool.code，
--       核心 F 按 (plugin_id, code) 查不到工具 → 404「该插件下工具不存在」，
--       且该失败发生在写 plugin_invocation 之前，链路页看不到任何记录。
--
-- 🔴 执行前提（顺序不能乱）：
--    1) 先改代码里硬编码的旧 code：
--       - minicoze-ai/app/agent/plugin_tools.py  L127/L150/L181/L182
--       - PluginServiceImpl.BUILT_IN_TOOLS L63/L64
--    2) 再执行本脚本
--    3) 最后加 CHECK 约束（见下文）
--    代码与数据不同步的窗口期内，这两个内置工具会失效。
--
-- 外键全部按 id 关联（agent_plugin_binding / plugin_invocation / plugin_tool
-- 都是 plugin_id），改 code 不影响任何关联。
-- =====================================================================

UPDATE plugin SET code = 'http_request'    WHERE id = 2000000000000000004;
UPDATE plugin SET code = 'math_calculator' WHERE id = 2000000000000000005;

-- 加约束前先确认没有其它违规数据，否则本语句会直接失败：
--   SELECT id, code FROM plugin WHERE code LIKE '%\_\_%';
ALTER TABLE plugin
    ADD CONSTRAINT chk_plugin_code_no_separator
    CHECK (code NOT LIKE '%\_\_%');
```

### 4.3 代码改动示例

**`minicoze-ai/app/agent/plugin_tools.py`**

```python
# L127
class CalculatorTool(BaseTool):
    name = "math__calculator"          # ← 保持不变（这是 tool.code，允许含 __）

# L150
class HttpRequestTool(BaseTool):
    name = "http__request"             # ← 保持不变

# L181-182 注册表：键必须与"Java 下发的工具名"一致
AVAILABLE_TOOLS = {
    "system__get_current_time": TimeTool(),
    "system__echo_text": EchoTool(),
    "weather__get_weather": WeatherTool(),
    "search__web_search": SearchTool(),
    "math__calculator": CalculatorTool(),
    "http__request": HttpRequestTool(),
}
```

> ⚠️ **重要**：`AVAILABLE_TOOLS` 的键对应 Python 侧 `/ai/tools/{tool_name}/invoke` 这条路
> （`plugin_routes.py` 里 `AVAILABLE_TOOLS.get(tool_name)` 精确匹配）。
>
> 已核查调用链，这条路径传的是**裸 `tool.code`**，与 `plugin.code` 无关：
>
> ```
> PluginServiceImpl.java:208
>   pythonUrl = base + "/ai/tools/" + toolCode + "/invoke";
>                                           ^^^^^^^^
>   toolCode 来自 invokeTool(pluginId, toolCode, ...) 的入参，
>   即路径 /tools/{pluginId}/{toolCode}/invoke 里的 {toolCode}
> ```
>
> 所以 **`AVAILABLE_TOOLS` 的这两个键保持不变**，本次改造不需要动它。
> 请核心 F 复核这一判断（我只看了一层调用，深层调用方请再确认）。

**`PluginServiceImpl.java` L58-65**

```java
private static final List<String> BUILT_IN_TOOLS = Arrays.asList(
        "system__get_current_time",
        "system__echo_text",
        "weather__get_weather",
        "search__web_search",
        "http_request",        // ← 原 "http__request"，必须同步
        "math_calculator"      // ← 原 "math__calculator"，必须同步
);
```

---

## 五、执行顺序（严格按序，不能颠倒）

```
① 改 plugin_tools.py（如需）
② 改 PluginServiceImpl.BUILT_IN_TOOLS
③ 新增并执行 V1.5.5 迁移
④ 回归验证
```

**为什么代码先行**：如果先跑迁移，代码还指着旧 code，中间窗口期内内置工具会全部失效。

---

## 六、验证清单

执行后请逐项确认：

- [ ] `SELECT code FROM plugin;` 返回 `http_request` / `math_calculator` / `e2e`，无 `__`
- [ ] `SELECT count(*) FROM plugin WHERE code LIKE '%\_\_%';` 返回 `0`
- [ ] 约束已生效：`\d plugin` 能看到 `chk_plugin_code_no_separator`
- [ ] 插件市场页能正常展示这两个内置插件
- [ ] Agent 绑定计算器后，对话里能调通（返回 `{"expression": "...", "result": ...}`）
- [ ] 该次调用的 `plugin_invocation` 表有记录且 `status='success'`
- [ ] 链路追踪详情页「插件调用」面板能看到这条记录

---

## 七、风险与回滚

| 风险 | 影响 | 应对 |
|---|---|---|
| 改了 `BUILT_IN_TOOLS` 之外还漏了引用旧 code 的地方 | 部分功能失效 | 全仓库搜 `math__calculator` / `http__request`，注意区分"plugin.code"与"tool.code"两种用途 |
| 迁移时存在其他违规数据 | `ALTER TABLE ... CHECK` 失败，服务起不来 | 执行前先 `SELECT` 全表确认 |
| 代码与数据发布不同步 | 窗口期内工具失效 | 同一批次发布 |
| 前端/文档按旧 code 展示 | 显示不一致 | 前端只按 id 路由，实测不受影响 |

### 回滚

```sql
ALTER TABLE plugin DROP CONSTRAINT chk_plugin_code_no_separator;
UPDATE plugin SET code = 'http__request'    WHERE id = 2000000000000000004;
UPDATE plugin SET code = 'math__calculator' WHERE id = 2000000000000000005;
```

回滚安全：所有外键按 id，改 code 不影响关联。

---

## 八、核心 E 侧已做的兼容（与本方案不冲突）

核心 E 已提交一个**不依赖数据干净**的修复，建议**保留**：

1. `AgentRuntimeContext.AgentTool` 新增 `pluginCode` 字段，Java 组装工具时把 `plugin.code` 一起下发给 Python
2. Python `plugin_tool_code(tool_name, plugin_code)` 优先按已知前缀精确剥离，不再盲切

**保留理由**：

- 约束只能挡住**新写入**，挡不住历史数据或绕过约束的写入
- 若某环境库里有违规数据，`pluginCode` 下发仍能正确解析；只有约束没有 `pluginCode` 时，一旦约束失守就会静默 404，又回到这次的坑
- 两者是互补关系：**约束治未病，`pluginCode` 兜底**

---

## 九、需要核心 F 确认的 3 件事

1. **新 code 命名**：`http_request` / `math_calculator` 是否可接受？还是有其它命名规范要遵循？
2. **`AVAILABLE_TOOLS` 的键是否需要改**：经核查它对应裸 `tool.code`，理论上不需要动，请确认 Python 侧 `/ai/tools` 路径的实际调用方传的是什么。
3. **改 `plugin.code` 是否影响你们其它未合并分支或本地测试数据**：建议先在你们分支搜一遍这两个字符串。

---

## 十、附：为什么不能只改数据、不改核心 E

有人可能会问：既然改数据就能解决，核心 E 那个 `pluginCode` 不是多余？

不是。因为：

- 这次的根因是**契约缺失**，不是数据错误。数据完全符合约束。
- 只要契约里还写着 `plugin.code + "__" + tool.code` 而没有任何约束保护，**下一个人建一个 `xxx__yyy` 的插件就会再踩一次**。
- 加约束 + 下发 `pluginCode`，一个治本、一个兜底，两者都要。

---

**联系方式**：核心 E 朱涛。有任何疑问直接找我，改动我可以配合联调。

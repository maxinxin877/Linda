# 内置插件 code 命名治理方案（消除双前缀，统一 tool.code 契约）

> **对接方**：核心 F（插件模块）
> **提出方**：核心 E（朱涛）
> **状态**：质量问题，非缺陷。待核心 F 确认后决定是否执行
> **初版**：2026-11-07 　**修订**：2026-11-08（按实测数据重写）

---

## 零、先给结论

| 问题 | 答案 |
|---|---|
| 现在影响功能吗？ | **不影响**。6 个插件全部实测调通，`HTTP 200 / success=true` |
| 最初的 404 故障还在吗？ | **已修复**。`V1.5.5` 已执行，`chk_plugin_code_no_separator` 约束实测生效 |
| 那这份文档还要做什么？ | 治理残留问题：`BUILT_IN_TOOLS` 混写、工具名双前缀噪音、`tool.code` 契约不统一。见 §2.5 |
| 改动大吗？ | 1 个迁移（7 条 UPDATE + 2 个 CHECK）+ 2 个文件代码改动 |
| 有风险吗？ | 有，但可回滚。所有外键按 id 关联，改 code 不破坏任何关系 |
| 现在该做吗？ | **不紧急**，不做也不会出故障。建议排进常规迭代。见 §2.4 |

---

## 一、背景：问题是怎么暴露的

### 1.1 历史上的真实故障

用户绑定「计算器」或「HTTP 请求」后，在 Agent 对话里**永远调不通**：

```
HTTP 404 {"code":40400,"message":"该插件下工具不存在"}
```

实测日志（traceId `bf817057c74944bcaba7922744102b02`）：

```
[runtime] 工具执行失败 toolName=math__calculator__math__calculator
  reason=插件执行返回 HTTP 404: {"code":40400,"message":"该插件下工具不存在"}
```

更糟的是：**用户在链路追踪页面看不到这次失败**。因为 404 发生在写
`plugin_invocation` 之前，一条记录都没落库，排查时只能看到一片空白。

### 1.2 根因

核心 E（`AgentConfigServiceImpl:423`）把工具名编码成：

```java
t.pluginCode() + "__" + t.toolCode()
```

Python 侧要从工具名反推回 `tool.code` 才能调核心 F 的
`POST /api/tools/{pluginId}/{toolCode}/invoke`。

如果 `plugin.code` 里**自己就含 `__`**，按第一个 `__` 切就会切错：

```
工具名：math__calculator__math__calculator
按第一个 __ 切 → calculator__math__calculator   ← 错误
```

核心 F 按 `(plugin_id, code)` 查询，自然查不到 → 404。

**这不是核心 F 的 bug。** 数据完全合法（`plugin_tool` 的唯一约束是
`(plugin_id, code)`，允许 code 与 `plugin.code` 相同），接口行为也正确。

问题出在核心 E 的工具名编码方式依赖了一个**从未写进契约、也没有任何约束保证**
的隐含假设：

> 「`plugin.code` 不含 `__`」

### 1.3 当初已经做的兜底

核心 E 已上线一个不依赖数据干净的修复（**建议保留**）：

1. `AgentRuntimeContext.AgentTool` 新增 `pluginCode` 字段，Java 把 `plugin.code`
   一起下发给 Python
2. Python `plugin_tool_code(tool_name, plugin_code)` 优先按**已知前缀精确剥离**，
   不再盲切

```python
prefix = plugin_code + "__"
if tool_name.startswith(prefix):
    return tool_name[len(prefix):]   # 精确剥离，多一层 __ 也能正确剥掉
```

**这个兜底现在生效中**，所以问题暂时不再表现为 404。

---

## 二、为什么现在没坏，以及为什么仍建议改

这是本文档最关键的一节。请务必区分「现在能跑」和「契约干净」——
本次实测证明前者成立，后者不成立。

### 2.1 现状全表（2026-11-08 实测）

```sql
SELECT p.id, p.code AS plugin_code, t.code AS tool_code,
       (p.code || '__' || t.code) AS model_sees
FROM plugin p JOIN plugin_tool t ON t.plugin_id = p.id ORDER BY p.id;
```

| plugin_id | plugin.code | tool.code | 模型看到的工具名 |
|---|---|---|---|
| 1001 | `weather` | `weather__get_weather` | `weather__weather__get_weather` |
| 1002 | `search` | `search__web_search` | `search__search__web_search` |
| 1004 | `system` | `system__get_current_time` | `system__system__get_current_time` |
| 2000000000000000004 | `http_request` | `http__request` | `http_request__http__request` |
| 2000000000000000005 | `math_calculator` | `math__calculator` | `math_calculator__math__calculator` |
| 2117245153099710465 | `e2e` | `system__echo_text` | `e2e__system__echo_text` |

**6 个插件里有 5 个的 `tool.code` 含 `__`，4 个拼接后是双前缀。**

> 注：`http_request` / `math_calculator` 这两个 `plugin.code` 已被改过一次
> （初版方案里的 V1.5.5），现在 `plugin.code` 本身**不含** `__` 了。
> 但 `tool.code` 仍然是 `http__request` / `math__calculator`，所以拼接结果依然是双前缀。

### 2.2 实测：现在确实是通的

四个插件逐一直接调用（`plugin_tool_code` 精确剥离 + 核心 F invoke）：

```
模型看到的名字                          剥出的 tool_code            HTTP   success
----------------------------------------------------------------------------------
system__system__get_current_time      system__get_current_time    200    True
weather__weather__get_weather         weather__get_weather        200    True
math_calculator__math__calculator     math__calculator            200    True
search__search__web_search            search__web_search          200    True
```

真实模型端到端（发布后经 `/v1/agents/{id}/run`）：

```
问：现在几点了？再告诉我北京天气
答：现在是 2026年11月8日 21:16:30
    北京天气：烟霾（Smoky haze），气温 +3°C

system__system__get_current_time   SUCCESS  {"current_time":"2026-11-08 21:16:30"}
weather__weather__get_weather      SUCCESS  {"city":"北京","weather":"Smoky haze","temp":"+3°C"}
```

### 2.3 剥离逻辑实测稳健，但名字仍然是噪音

先说清楚一个**已实测排除**的担心，避免后续讨论跑偏：

> 有人会问：精确剥离剥的是 `plugin.code + "__"`，那新建一个
> `tool.code` 不带前缀的工具（如 `get_time`）时，剥离不就会把真实 code 也剥掉吗？

**实测：不会。** 三种形态全部剥离正确：

```
模型看到的                    真实 tool.code              剥离结果                    是否正确
------------------------------------------------------------------------------------------
system__get_current_time      get_current_time           get_current_time            对
system__system__get_current_time  system__get_current_time  system__get_current_time   对
weather__web_search           web_search                 web_search                  对
```

所以 **`pluginCode` 下发这个兜底本身是稳健的**，不依赖 `tool.code` 的具体形态。
这一点比初版文档的判断要更准确：初版担心的场景实测不成立。

那还剩什么问题？剩下的都是**非功能性但真实存在**的：

**巧合一：降级路径碰巧也对**

未下发 `pluginCode` 时（老版本 Java、或异常分支）退回盲切
`split("__", 1)[1]`：

```
system__system__get_current_time  →  system__get_current_time   ✓ 恰好对
```

因为盲切结果正好等于数据库里的 `tool.code`。换个命名就不成立——
比如 `tool.code` 改成 `get_current_time` 后，盲切得到
`get_current_time`... 也对。真正会错的只有 `plugin.code` 含 `__` 的情况
（这正是初版 V1.5.5 已经修掉的）。

**巧合二：模型能接受这种名字**

`system__system__get_current_time` 这种重复前缀对模型是干扰项。本次实测模型
能正确调用，但这属于概率事件——模型选错工具名时不会有报错，只会得到
「工具不存在」或干脆不调。

### 2.4 不改会有什么影响（按严重度排序）

诚实地说：**当前没有功能性故障**。以下是实际存在但程度不同的隐患。

| # | 影响 | 触发条件 | 严重度 |
|---|---|---|---|
| 1 | 日志被干扰告警刷屏 | 每次调用都打「工具名与 pluginCode 前缀不符」 | 中 |
| 2 | 模型选错工具概率升高 | 双前缀名字对模型是噪音 | 中 |
| 3 | `BUILT_IN_TOOLS` 混写，新增工具易写错 | 新增内置工具时 | 中 |
| 4 | `plugin_tool.code` 无命名约束 | 有人建含 `__` 的 tool.code（当前无害） | 低 |

**`plugin.code` 的约束已经生效**（实测插入被拒）：

```sql
chk_plugin_code_no_separator  CHECK ((code::text !~~ '%\_\_%'::text))
```

所以「`plugin.code` 含 `__` 导致 404」这个**最初的故障已经治本了**，
不会复发。剩下的都是 §2.5 里说的质量问题。

第 1 条实测可见：

```
[tool] 工具名与 pluginCode 前缀不符，退回按分隔符切
```

这条 WARNING 每次调用都会出现，让真正的告警淹没在噪音里。

> **与初版文档的差异**：初版把「新建工具静默 404」列为高严重度。
> 经本次实测，该场景被 `pluginCode` 精确剥离兜住了，**不成立**。
> 而且 `plugin.code` 的 CHECK 约束已经在 V1.5.5 落地并实测生效，
> 最初那个 404 故障已经治本。
>
> 所以本方案的定位从「紧急修复」下调为「常规质量治理」。

### 2.5 那为什么还建议改 `tool.code`

既然功能没坏，改它图什么？三个理由：

1. **消除 `BUILT_IN_TOOLS` 的混写隐患**（见 §4.3）。这个白名单现在把
   `system__get_current_time`（看着像完整名，实为裸 tool.code）和
   `http_request`（裸 code）混在一起。新加内置工具时很容易写错，
   而且**错了不会立刻报错**——只在新增工具时暴露。
2. **工具名可读**。`system__system__get_current_time` 对模型、对日志、
   对人都是噪音。`system__get_current_time` 一眼就懂。
3. **让契约与数据一致**。文档写着「工具名 = `plugin.code + "__" + tool.code`」，
   而实际数据是 `plugin.code + "__" + plugin.code + "__" + 原名`。
   规范和现实不一致，后来人必然踩坑。

**如果你认为收益不足以覆盖风险，可以只做 §2.4 第 1-3 条的治理（即保持
`plugin.code` 不含 `__` 的约束，不改 `tool.code`），本方案不具备强制力。**
这也是我把它定位成「建议」而非「必须」的原因。

---

## 三、改成什么样

### 3.1 目标：两条约束

```
plugin.code  不允许含 "__"      ← 硬约束（已由 V1.5.5 落地）
tool.code    不允许含 "__"      ← 本次建议新增
拼接规则     {plugin.code}__{tool.code}   ← 显式、无歧义
```

改完之后，剥离逻辑变成**唯一确定的**：

```
模型看到：system__get_current_time
剥掉 plugin.code + "__" → get_current_time
```

> ### 关于 `tool.code` 是否必须改
>
> 初版方案说「`tool.code` 含 `__` 是合法的，不需要改」。
> 我一度认为需要改，理由是「精确剥离对不带前缀的新工具会剥错」——
> **该推论已实测推翻**：三种形态的剥离结果全部正确（见 §2.3）。
>
> 所以 **`tool.code` 不是必须改**。改它的理由见 §2.5：
> `BUILT_IN_TOOLS` 混写隐患、可读性、契约一致性。
> 这是一个**质量改进**，不是缺陷修复。

### 3.2 命名对照表

| plugin.code（不变） | tool.code 现名 | tool.code 新名 | 改后模型看到的 |
|---|---|---|---|
| `system` | `system__get_current_time` | `get_current_time` | `system__get_current_time` |
| `system` | `system__echo_text` | `echo_text` | `system__echo_text` |
| `weather` | `weather__get_weather` | `get_weather` | `weather__get_weather` |
| `search` | `search__web_search` | `web_search` | `search__web_search` |
| `math_calculator` | `math__calculator` | `calculator` | `math_calculator__calculator` |
| `http_request` | `http__request` | `request` | `http_request__request` |

**注意第 6 行**：`e2e` 插件的 `tool.code` 是 `system__echo_text`，
去掉 `system__` 后是 `echo_text`。

### 3.3 改完后 `AVAILABLE_TOOLS` 的键

这是**必须同步改**的地方，否则工具全部失效。

Python `chat_routes.AVAILABLE_TOOLS` 的键是**模型看到的完整工具名**：

```python
AVAILABLE_TOOLS = {
    "system__get_current_time": TimeTool(),      # 改后：不变（本来就是对的）
    "system__echo_text": EchoTool(),             # 改后：不变
    "weather__get_weather": WeatherTool(),       # 改后：不变
    "search__web_search": SearchTool(),          # 改后：不变
    "math_calculator__math__calculator": ...,    # 改后：→ "math_calculator__calculator"
    "http_request__http__request": ...,          # 改后：→ "http_request__request"
}
```

> **初版文档的另一处修正**：初版说「`AVAILABLE_TOOLS` 这两个键保持不变，
> 本次改造不需要动它」，理由是「`/ai/tools` 路径传的是裸 `tool.code`」。
>
> 但 `AVAILABLE_TOOLS` 实际被**两处**用到，初版只核查了其中一处：
>
> | 使用处 | 用的是 | 是否受影响 |
> |---|---|---|
> | `plugin_routes.py` 的 `/ai/tools/{tool_name}/invoke` | 裸 `tool.code` | ✅ 初版判断正确 |
> | `chat_routes.py` 的 `AVAILABLE_TOOLS.values()` 组装 function schema | **完整工具名** | ❌ 初版漏了，必须同步改 |
>
> 后者的键如果对不上，模型能"看到"工具但本地执行时会 KeyError 或走到错误分支。

---

## 四、怎么改

### 4.1 执行顺序（严格按序）

```
① 改代码：plugin_tools.py 里 Tool.name 的值 + AVAILABLE_TOOLS 的键
② 改代码：PluginServiceImpl.BUILT_IN_TOOLS
③ 改数据：plugin_tool.code 去掉冗余前缀（V1.5.6）
④ 加约束：plugin_tool.code 禁止含 __
⑤ 全量回归 + 真实对话验证
```

**代码先行、数据后走**：如果先跑迁移，代码还指着旧工具名，中间窗口期内
这两个内置工具会失效。反过来先改代码，旧数据下工具名对不上同样会失效——
所以**两者必须同一批次发布**，顺序只是为了让迁移失败时能单独回滚数据。

### 4.2 迁移脚本

放在 `minicoze-server/src/main/resources/db/migration/`，
版本号由核心 F 决定（建议 `V1.5.6`，`V1.5.5` 已被初版占用）。

```sql
-- =====================================================================
-- V1.5.6  内置插件 tool.code 去除冗余前缀；plugin_tool.code 禁止含 __
-- 负责人：（核心 F）
--
-- 背景：核心 E 把工具名编码为 ${plugin.code}__${tool.code}。
--       现网 plugin_tool.code 大多自带 ${plugin.code}__ 前缀，拼出的名字
--       形如 system__system__get_current_time（双前缀）。
--
--       重要：当前功能是正常的。Python 侧「精确剥掉 plugin.code__」的兜底
--       对 tool.code 的任何形态都成立（2026-11-08 实测三种形态全部正确）。
--       所以本迁移不是修 bug，而是治理：
--         1) 消除 BUILT_IN_TOOLS 白名单的混写（前 4 项写成带前缀的样子，
--            后 2 项是裸 code；新增内置工具时极易写错且不立即报错）
--         2) 工具名去掉重复前缀，减少对模型的干扰
--         3) 让契约「工具名 = plugin.code__tool.code」与实际数据一致
--
-- 注意：plugin.code 上的 chk_plugin_code_no_separator 已由 V1.5.5 加上
--       并实测生效，本脚本不要重复添加。
--
-- 执行前提：
--   1) 本脚本与以下代码改动必须在同一批次发布，否则窗口期内工具失效：
--      - minicoze-ai/app/agent/plugin_tools.py  Tool.name 与 AVAILABLE_TOOLS 键
--      - minicoze-server/.../PluginServiceImpl.java  BUILT_IN_TOOLS
--   2) 执行前先确认影响范围：
--      SELECT plugin_id, code FROM plugin_tool WHERE code LIKE '%\_\_%';
-- =====================================================================

-- 逐条显式 UPDATE（不用正则批量改，便于 review 和回滚）
UPDATE plugin_tool SET code = 'get_current_time'
 WHERE plugin_id = 1004 AND code = 'system__get_current_time';

UPDATE plugin_tool SET code = 'echo_text'
 WHERE plugin_id = 1004 AND code = 'system__echo_text';

UPDATE plugin_tool SET code = 'get_weather'
 WHERE plugin_id = 1001 AND code = 'weather__get_weather';

UPDATE plugin_tool SET code = 'web_search'
 WHERE plugin_id = 1002 AND code = 'search__web_search';

UPDATE plugin_tool SET code = 'calculator'
 WHERE plugin_id = 2000000000000000005 AND code = 'math__calculator';

UPDATE plugin_tool SET code = 'request'
 WHERE plugin_id = 2000000000000000004 AND code = 'http__request';

UPDATE plugin_tool SET code = 'echo_text'
 WHERE plugin_id = 2117245153099710465 AND code = 'system__echo_text';

-- 约束：plugin_tool.code 不允许 __
-- 注意 plugin 表的 chk_plugin_code_no_separator 已由 V1.5.5 添加，此处不要重复
ALTER TABLE plugin_tool
    ADD CONSTRAINT chk_plugin_tool_code_no_separator
    CHECK (code NOT LIKE '%\_\_%');
```

### 4.3 代码改动示例

**`minicoze-ai/app/agent/plugin_tools.py`**

```python
# Tool.name 是「模型看到的完整工具名」，与 AVAILABLE_TOOLS 的键一致
class TimeTool(BaseTool):
    name = "system__get_current_time"        # 不变

class EchoTool(BaseTool):
    name = "system__echo_text"               # 不变

class WeatherTool(BaseTool):
    name = "weather__get_weather"            # 不变

class SearchTool(BaseTool):
    name = "search__web_search"              # 不变

class CalculatorTool(BaseTool):
    name = "math_calculator__calculator"     # 原 math__calculator

class HttpRequestTool(BaseTool):
    name = "http_request__request"           # 原 http__request
```

```python
AVAILABLE_TOOLS = {
    "system__get_current_time": TimeTool(),
    "system__echo_text": EchoTool(),
    "weather__get_weather": WeatherTool(),
    "search__web_search": SearchTool(),
    "math_calculator__calculator": CalculatorTool(),   # 原 math__calculator
    "http_request__request": HttpRequestTool(),        # 原 http__request
}
```

**`PluginServiceImpl.BUILT_IN_TOOLS`**

这个白名单在 `PluginServiceImpl:122` 的用法是：

```java
if (!BUILT_IN_TOOLS.contains(request.getCode()))
    throw new BusinessException(PARAM_INVALID, "一期系统暂不支持自定义工具，仅支持内置工具");
```

`request.getCode()` 是 `CreatePluginToolRequestDTO.code`，即要写进
`plugin_tool.code` 的**裸 tool.code**。所以这个列表存的是裸 code。

**当前列表是混着写的**（这是历史遗留的坑）：

```java
private static final List<String> BUILT_IN_TOOLS = Arrays.asList(
        "system__get_current_time",   // 看着像完整名，其实是 tool.code 恰好长这样
        "system__echo_text",
        "weather__get_weather",
        "search__web_search",
        "http_request",               // 裸 code
        "math_calculator"             // 裸 code
);
```

前 4 个「看起来像 `plugin__tool`」只是因为它们作为 `tool.code` 时恰好带了前缀 ——
这也正是本方案要清理的东西。

`tool.code` 简化后，白名单必须同步：

```java
private static final List<String> BUILT_IN_TOOLS = Arrays.asList(
        "get_current_time",
        "echo_text",
        "get_weather",
        "web_search",
        "request",        // 原 "http_request"
        "calculator"      // 原 "math_calculator"
);
```

**漏改的后果**：新增内置工具时会被判定为「非内置」而拒绝
（报 `一期系统暂不支持自定义工具，仅支持内置工具`）。已存在的工具不受影响，
所以这个坑不会立刻暴露，属于最容易漏改的地方。

### 4.4 剥离逻辑可以简化（可选）

改造完成后，`plugin_tool_code()` 的两条分支会收敛成同一条：

```python
def plugin_tool_code(tool_name: str, plugin_code: Optional[str] = None) -> str:
    if plugin_code:
        prefix = plugin_code + PLUGIN_SEPARATOR
        if tool_name.startswith(prefix):
            return tool_name[len(prefix):]
    # 约束保证两侧都不含 __，盲切与精确剥离结果必然一致
    return tool_name.split(PLUGIN_SEPARATOR, 1)[1]
```

约束生效后，`logger.warning("工具名与 pluginCode 前缀不符")` 这条告警就不会
再出现——它正好可以当作「约束是否被绕过」的探针保留。

---

## 五、验证清单

### 5.1 数据层

```sql
-- 必须返回 0 行
SELECT plugin_id, code FROM plugin_tool WHERE code LIKE '%\_\_%';
SELECT id, code FROM plugin WHERE code LIKE '%\_\_%';

-- 约束已生效
\d plugin
\d plugin_tool
```

### 5.2 调用层（我这边实测用的脚本，可直接复用）

```
模型看到的名字                       剥出的 tool_code        HTTP   success
----------------------------------------------------------------------------
system__get_current_time           get_current_time        200    True
weather__get_weather               get_weather             200    True
math_calculator__calculator        calculator              200    True
search__web_search                 web_search              200    True
```

### 5.3 端到端

```
问：现在几点了？再告诉我北京天气
期望：内容含真实时间与天气，toolCalls 两条 status=SUCCESS
```

### 5.4 回归

- [ ] `SELECT code FROM plugin;` 无 `__`
- [ ] 插件市场页能正常展示 6 个内置插件
- [ ] Agent 绑定计算器后对话能调通，返回 `{"result": ...}`
- [ ] `plugin_invocation` 有记录且 `status='SUCCESS'`
- [ ] 链路追踪详情页「插件调用」面板能看到这条记录
- [ ] 后端全量测试通过（当前基线 788 run / 0 fail / 18 skip）
- [ ] Python 全量测试通过（当前基线 76 passed）

---

## 六、风险与回滚

| 风险 | 影响 | 应对 |
|---|---|---|
| 代码与数据不同步发布 | 窗口期内内置工具全部失效 | 同一批次发布，**先代码后数据** |
| 漏改 `AVAILABLE_TOOLS` 的键 | 模型能看到工具但执行时找不到实现 | 用 §5.2 脚本逐个验证 |
| 漏改 `BUILT_IN_TOOLS` | 内置工具被判定为非内置而拒绝（"一期系统暂不支持自定义工具"） | 全仓搜旧 code 字符串 |
| 迁移时存在未预见的违规数据 | `ALTER TABLE ... CHECK` 失败，服务起不来 | 执行前先 `SELECT` 全表确认 |
| 其它分支有本地测试数据用旧 code | 那边跑不起来 | 通知各分支先搜一遍 |

### 回滚

```sql
ALTER TABLE plugin_tool DROP CONSTRAINT IF EXISTS chk_plugin_tool_code_no_separator;
ALTER TABLE plugin DROP CONSTRAINT IF EXISTS chk_plugin_code_no_separator;

UPDATE plugin_tool SET code = 'system__get_current_time'
 WHERE plugin_id = 1004 AND code = 'get_current_time';
-- ... 其余按 4.2 反向执行
```

**回滚是安全的**：所有外键按 id 关联，改 code 不影响任何关系。

---

## 七、核心 E 侧已做的兼容（保留，不要删）

1. `AgentRuntimeContext.AgentTool` 的 `pluginCode` 字段 + Java 下发
2. Python `plugin_tool_code()` 的精确前缀剥离

**保留理由**：

- 数据库约束只能挡住**新写入**，挡不住历史数据或绕过约束的写入（如直接
  `ALTER TABLE ... DISABLE TRIGGER`、或其它环境的库没跑迁移）
- 约束 + `pluginCode` 是互补关系：**约束治未病，`pluginCode` 兜底**

---

## 八、需要核心 F 确认的 4 件事

1. **是否要改 `tool.code`？**
   不是必须的（功能无影响，剥离逻辑实测稳健）。改的理由是质量：消除
   `BUILT_IN_TOOLS` 混写、让工具名可读。如果你们认为收益不足，**可以只做
   §4.2 里的 CHECK 约束部分，跳过 UPDATE 和代码改动**，方案依然成立。

2. **`BUILT_IN_TOOLS` 混写问题**：已核实它比对的是裸 `tool.code`，但列表里
   前 4 项写成了 `system__get_current_time` 这类带前缀的样子（因为当时
   `tool.code` 恰好长这样）。`tool.code` 简化后必须整体重写，见 §4.3。
   请确认没有其它地方按「完整工具名」语义使用这个常量。

3. **迁移版本号**：建议 `V1.5.6`，`V1.5.5` 已被初版占用。

4. **是否有其它未合并分支 / 本地测试数据**用了旧 code，需要一起改。

---

## 九、附：为什么「加了约束」不等于「问题解决」

初版文档有个说法：「加约束治未病，`pluginCode` 兜底」。

现在 `plugin.code` 的 CHECK 约束确实加了、也实测生效了。但要注意它的边界：

**约束只管 `plugin.code`，管不到 `plugin_tool.code`。**

```sql
-- 已有
chk_plugin_code_no_separator  CHECK (code NOT LIKE '%\_\_%')   -- plugin 表

-- 没有
plugin_tool 表：只有 pk / uk / status 三个约束，code 完全自由
```

所以 `tool.code` 依然可以是任何形状，双前缀依然会拼出来。约束解决的是
「不会再有 `plugin.code` 含 `__`」这个原始故障，不解决「名字难看」。

**这也解释了为什么核心 E 侧的 `pluginCode` 兜底必须保留**：

- 约束挡住 `plugin.code`，但挡不住历史数据（其它环境没跑迁移）
- `pluginCode` 精确剥离对 `tool.code` 的任何形态都成立（§2.3 实测）
- 两者互补，缺任何一个都会回到「某类环境下 404」

---

## 十、时间线

| 日期 | 事件 |
|---|---|
| 2026-11-07 | 初版方案（只改 `plugin.code`），`V1.5.5` 已执行，两个 plugin.code 改名 |
| 2026-11-08 | 实测复核：6 个插件全通，确认当前无功能性故障；推翻「必须改 `tool.code`」的推论；发现 `BUILT_IN_TOOLS` 混写问题；本文档修订 |
| 待定 | 核心 F 确认 §八 的 4 件事后决定是否执行 |

---

**联系方式**：核心 E 朱涛。有任何疑问直接找我，改动我可以配合联调。

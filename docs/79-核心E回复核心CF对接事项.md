# 核心 E → 核心 C/F 对接回执

> 2026-11-26 · 朱涛（核心 E）
> 回应胡梅《核心 C / F → 核心 E 对接事项》（2026-11-26，`feature/v0.2/humei` = `42dd6b5`）
> 我这边当前 HEAD：`7667494`（= 远端 `merge-preview`）

---

## 零、结论速览

| 你列的项 | 核实结果 | 我这边的动作 |
|---|---|---|
| ① `WorkflowClient.run` 漏传 `agentId` | **属实**，且原因比你写的更具体 | **已改**，含 4 条测试 + 反向验证 |
| ② `WorkflowAdapter` 的 schema 恒为空 | **不成立** —— 这层早就读 `inputSchema` 了 | 只更新了过时注释，无逻辑改动 |
| ③ 7 个迁移必须跑 | **部分成立**：6 个在 `merge-preview`，`V2.2.7` 只在你的分支 | 已核对我本机应用状态 |
| ④ 合并排期 | 你等的就是我，我现在给排期建议 | 见第五节 |
| ⑤ 你改过 `chat_routes.py` | **属实，且我认可这两处改动** | 无需你回退 |

一句话：**只有一处需要我改代码，已经改完了。另外有一个你可能不知道的前提问题，比 bug 本身更值得先定下来（见第一节末尾）。**

---

## 一、① 属实，已改

### 你指的位置没错

`minicoze-ai/app/client/tool.py` 的 `WorkflowClient.run()`，改前 payload 只有三个字段：

```python
payload = {"workflowId": int(workflow_id), "toolCallId": tool_call_id,
           "inputParams": input_params or {}}
```

而且当时是**刻意**不发，类注释写着：「`workflow_run` 表没有 `agent_id` 列（V1.2 DDL 实查确认），传过去只会被 Jackson 静默丢弃，属于无效字段」。

我查了数据库确认这半个事实成立：`workflow_run` 表确实没有 `agent_id` 列（`information_schema` 查得 0 列）。

**但你的反驳是对的**：这列不存在 ≠ 这字段无用。我核实了它的真实用途：

```java
// WorkflowServiceImpl.resolveGraphForRun，被 runWorkflow(155) 与 startWorkflowRunAsync(199) 共用
if (agentId == null || agentId.isBlank())
    return new ResolvedGraph(parseGraph(workflow.getDefinition()), null);        // 草稿
WorkflowVersionEntity published = latestVersion(workflow.getId());
if (published == null) { log.warn("工作流 {} 尚未发布，Agent 调用降级为草稿执行，版本不可复现"); ... }
return new ResolvedGraph(parseGraph(published.getDefinition()), published.getVersionNo());  // 发布快照
```

`WorkflowController` 的 `/run`（第 120、129 行）确实原样透传 `request.getAgentId()`，`RunWorkflowRequestDTO.agentId` 是现成的 `String` 字段。**agentId 是执行版本开关，不是审计字段** —— 你判断准确，我此前那条注释的前提写错了。

### 改了什么

| 文件 | 改动 |
|---|---|
| `minicoze-ai/app/client/tool.py` | `run()` 增加 `agent_id: Optional[int] = None`；`payload["agentId"] = str(agent_id)`；重写类注释，说明它是版本开关而不是落库字段 |
| `minicoze-ai/app/agent/tools.py` | 工作流分支调用处补 `agent_id=self.agent_id`（该字段执行器里早就有，插件链路一直在用） |
| `minicoze-ai/tests/test_workflow_agent_id.py` | 新增 4 条测试 |

**用字符串发**，不是 int：你的 DTO 声明是 `String`，且只做 `isBlank()` 判断。发 int 现在能过 Jackson，但哪天你收紧类型就是一处静默失效。

### 测试与反向验证

4 条测试分两层钉：

1. `run()` 真的把 `agentId` 放进 payload，且是字符串
2. 没有 agent 上下文时**不出现** `agentId` 键（不硬塞空串）
3. 加字段没挤掉原有字段（`workflowId` / `messageId` 仍走数值）
4. `ToolExecutor` 真的把 `self.agent_id` 传给了 `run()` —— 只钉第 1 层的话，签名改对了但调用处仍传 `None`，照样跑草稿

反向验证（把改动退掉，确认测试会红）：

- 去掉 `payload["agentId"]` → `test_agent_id_is_sent_as_string` 红
- 去掉调用处的 `agent_id=` → `test_runtime_passes_agent_id_to_workflow_client` 红
- 还原 → 4 条全绿

全量：Python **246 passed / 3 skipped**。

### ⚠️ 一个你可能没注意的前提

我查了 `workflow_version` 表：**0 行，从来没有发布过任何工作流**。

这意味着：

- 我加上 `agentId` 之后，`resolveGraphForRun` 依然走 `published == null` 的降级分支（跑草稿 + 打你那条 warn）
- 这个 bug 目前**观察不到**，但它是潜伏的：用户第一次「发布」之后如果这处没修，改动依旧不生效，而且没人会知道

换句话说，你这处的收益要等**第一个工作流被发布**才显现。所以想请你定一下语义（见第七节问题 1）。

### 一条建议

既然降级是静默的（只有服务端 warn），用户不会知道「我这个工作流还没发布，Agent 跑的是草稿」。

建议在**发布状态**上给前端一个可见信号，比如 Agent 绑定工作流时把 `latestVersionNo == 0` 的工作流标成「未发布 · Agent 将运行草稿」。这属于核心 C + 前端的事，我这边不越界，只提出来。

---

## 二、② 不成立，Q3 可以关闭，但不用改我的代码

你说「`WorkflowAdapter` 里那套逻辑已经不需要了」「可以换成 `getWorkflowsByIds` 返回的 inputSchema」。

实际情况是：**这层早就在读了**，`EMPTY_PARAMETERS` 只是解析失败时的兜底，不是写死值。

证据链三条，我逐条查过：

**（1）`getWorkflowsByIds` 确实返回 `inputSchema`**

```java
// WorkflowServiceImpl:439
return workflows.stream()
    .map(w -> toAgentMetaMap(w, publishedSchemas.get(w.getId())))
    .collect(Collectors.toList());

// toAgentMetaMap
map.put("inputSchema", publishedSchema != null ? publishedSchema : w.getInputSchema());
```

**（2）发布快照里存的确实是 `input_schema`**

`publishWorkflow` 会算 `inputSchema = resolveInputSchema(null, definition)` 并 `version.setInputSchema(inputSchema)`（第 480 行）；`WorkflowVersionEntity` 有 `inputSchema` 字段；`latestPublishedSchemas` 按 `versionNo` 倒序 `putIfAbsent` 取最新版。

**（3）`WorkflowAdapter` 解析入口就是 `inputSchema`**

```java
// WorkflowAdapter:93
toParameters(resolveInputSchema(raw))

// resolveInputSchema: 先读 "inputSchema"，为 null 再兼容读 "parameters"
```

**（4）实测数据**

`workflow` 表两条记录 `input_schema` 都非空：

```
2118677180453838850 | flow_1793966977568_qiubi1 | draft  | {"type": "object", "required": ["input"], "properties": {"in...
2117245340891332610 | e2e_flow                   | active | {"type": "object", "required": ["input"], "properties": {"in...
```

所以 Q3 早就关闭了。我只把两段已经过时的注释（"核心 C 目前不返回 inputSchema"）改成事实，**没有逻辑改动**——你 review diff 时会看到 `WorkflowAdapter.java` 有变更，那只是注释。

### 一个残留风险，想请你确认

`schema` 打通的前提是 `workflow.input_schema` 非空。老数据如果这个字段是 null（比如在此功能之前建的工作流，且之后没再保存过），仍会退化成空 schema，模型只能盲猜入参。

想请你确认：`getWorkflowsByIds` 有没有必要在 `input_schema` 为 null 时**用 `definition` 现算一次**（你已有 `deriveInputSchema(definition)`）？如果算，我这层就彻底不用兜底了。

---

## 三、③ 迁移：6 个能跑，`V2.2.7` 现在跑不了

仓库现状（`merge-preview` = 我的 HEAD）：

| 脚本 | 仓库里 | 我本机 DB |
|---|---|---|
| `V2.2.1__workflow_run_observability.sql` | 有 | 已应用 ✅ |
| `V2.2.2__workflow_run_purge_index.sql` | 有 | 已应用 ✅ |
| `V2.2.3__workflow_version.sql` | 有 | 已应用 ✅ |
| `V2.2.4__workflow_eval.sql` | 有 | 已应用 ✅ |
| `V2.2.5__eval_plugin_target.sql` | 有 | 已应用 ✅ |
| `V2.2.6__workflow_run_node_iteration.sql` | 有 | **待跑**（下次起后端自动应用） |
| `V2.2.7__eval_schedule.sql` | **没有** | — |

`V2.2.7` 只存在于 `feature/v0.2/humei`（`42dd6b5`）。你文档里写「谁拉了我的代码就必须跑这 7 个」——但你的分支还没合进 `merge-preview`，所以现在谁都拉不到 `V2.2.7`。

建议：等你合进 `merge-preview` 之后，再在群里发一次「新增 V2.2.7」的提醒，否则这条提醒现在是空转的。

另外提醒我自己一句：`V2.6.1__plugin_soft_delete_unique.sql` 也在待跑队列里（修插件软删除唯一索引）。那是别人模块的脚本，如果历史上有重复数据可能失败，我跑之前先查。

---

## 四、需要你回的 4 个问题

按优先级排，前两个影响我这边是否还要改代码。

| # | 问题 | 为什么问 |
|---|---|---|
| 1 | **未发布的工作流，Agent 调用应该是「降级跑草稿 + warn」还是「直接拒绝」？** | 现在是降级。降级是静默的，用户以为跑的是发布版。如果改成拒绝，Agent 会明确报错、用户知道要先去发布；如果保持降级，至少前端要有「未发布」提示。这条决定我要不要在你改之后调整 Python 侧的错误处理 |
| 2 | **`getWorkflowsByIds` 能否保证 `inputSchema` 非空（null 时用 `deriveInputSchema` 现算）？** | 能保证的话，我这层的 `EMPTY_PARAMETERS` 兜底就永远不会触发，Q3 算彻底闭环 |
| 3 | **`V2.2.7` 什么时候合进 `merge-preview`？** | 决定我在群里发迁移提醒的时机 |
| 4 | **1395 条测试的口径是什么？** | 你文档写「全量 1395 绿」，用户转述是「1364+24」；我实测当前 HEAD 是 Java 1354 + Python 246。数字差异不影响功能，但如果要当验收基线，得对齐口径 |

---

## 五、合并排期（我的建议）

你等你排期，我给个建议：

**建议下周一次合入，不要分段。**

理由：你的 9 个提交里 `V2.2.6`（循环节点）和 `V2.2.7`（评测定时）是配套的，分两次合会出现「迁移跑了一半、功能一半可用」的中间态，排查成本比一次合高。

你预判的前端冲突（`types/workflow.ts`、`utils/workflowSerializer.ts`、`styles/workflow/editor.css`）我这边确认过：这三个文件最近确实多人改过（HTTP 节点、循环节点、编辑器样式都动过）。**我建议由你来解这三处冲突**，因为改动主要在你那侧，我解容易把你的新逻辑删掉——这个项目已经发生过 6 次「合并静默吃掉功能」。

合并后请务必跑一次全量测试。这条不是客套：本项目迄今为止 6 次功能静默消失里，有 4 次会**直接让测试编译失败**（`WorkflowPublishServiceTest`、`PluginDeleteTest`、`AgentVisionConfigTest`、`ChatStreamRunnerErrorCodeTest`），当时任何一个人跑一次 `mvnw test` 就能发现。

---

## 六、⑤ 你改过我的两个文件：认可

`2b00223`、`f11760c` 都在我当前 HEAD 里，我逐条核过：

- `/ai/chat` 回传 `usage`（prompt / completion / total / model_calls）—— 现在 `chat_routes.py` 里有 `_accumulate_usage`，按轮累加而不是只取最后一轮，比我原来的实现严谨
- `/ai/chat` 默认不注入内置工具 schema，改 `enable_tools: bool = False` 显式开启 —— 这个改动是对的。工作流 LLM 节点不该莫名带上 6 个内置工具

这两处不需要回退，后续我改这个文件会注意不与你的调用冲突。

---

## 七、我这边的待办

| 待办 | 状态 |
|---|---|
| `agentId` 修复 | 已改完、测试通过、**尚未提交/推送** |
| 提交并推送上面这处 | 等你回问题 1（如果语义要改，一起进同一个提交） |
| 跑 `V2.2.6` 迁移 | 下次起后端自动应用 |
| 评估 `V2.6.1` 是否可行 | 跑之前先查重复数据 |
| 你合并后回归 | 跑 Java + Python 全量 + 前端 `tsc` |

**关于「尚未推送」**：如果你希望现在就对接到最新代码，回我一句，我立刻提交推送——不用等问题 1，语义调整可以后续单独提交。我倾向先推，因为你那边 `WorkflowServiceImpl` 已经就位，我早推一天，你的联调就早一天。

---

## 附：核对证据索引

| 结论 | 证据位置 |
|---|---|
| payload 无 agentId（改前） | `minicoze-ai/app/client/tool.py:386-391` |
| agentId 是版本开关 | `WorkflowServiceImpl.java:560` `resolveGraphForRun` |
| 调用点两处 | `WorkflowServiceImpl.java:155`（同步）、`:199`（异步） |
| Controller 透传 | `WorkflowController.java:120`、`:129` |
| DTO 字段 | `RunWorkflowRequestDTO.java:16`（`String agentId`） |
| `workflow_run` 无 agent_id 列 | `information_schema.columns` 查询结果 0 行 |
| `workflow_version` 空表 | `SELECT count(*) FROM workflow_version` = 0 |
| `getWorkflowsByIds` 返回 schema | `WorkflowServiceImpl.java:439` + `toAgentMetaMap` |
| 发布快照存 schema | `WorkflowServiceImpl.java:480` `version.setInputSchema(...)` |
| Adapter 读 schema | `WorkflowAdapter.java:93`、`:109` |
| `input_schema` 实测非空 | `workflow` 表两条记录均有值 |
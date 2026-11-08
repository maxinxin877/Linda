# 核心 C 缺陷反馈：工作流作为工具时没有入参 schema

> 编写时间：2026-11-02
> 反馈人：核心 E（`feature/v0.1/zhutao` @ `4496920`）
> 发现方式：端到端联调，工作流绑定到 Agent 后由模型调用，详见 `docs/40`
> 涉及文件：`workflow` 表结构、`WorkflowServiceImpl`、核心 E 侧 `WorkflowAdapter`
> 我方是否改动：**没有动 `workflow/` 任何文件**

## 一、现象

把工作流绑到 Agent 后，它会被装配成一个工具 `__workflow__{code}` 交给模型。
但它的 `parameters` 恒为 `{"type":"object","properties":{}}` —— 模型没有入参定义可读，
只能无参调用，工作流永远拿不到业务输入。

实测（Agent `2116150092622565378`，工作流 `2117245340891332610` code=`e2e_flow`）：

```json
// SSE tool_call 帧
{"type":"tool_call","data":{"toolName":"__workflow__e2e_flow","arguments":{}}}
// Java 侧落库
workflow_run.input  = {}
workflow_run.output = {}
```

同一个工作流直接调 `POST /api/workflows/run` 带入参是**正常**的：

```bash
POST /api/workflows/run
{"workflowId":"2117245340891332610","agentId":"2116150092622565378",
 "toolCallId":"manual-wf-1","inputParams":{"text":"工作流入参-透传验证"}}
→ {"runId":"2117251340537020418","success":true,"result":{"text":"工作流入参-透传验证"}}
```

所以**引擎和透传都没问题，缺的只是「告诉模型该传什么」**。

## 二、根因

`workflow` 表没有 `input_schema` / `parameters` 列，只有 `definition`（画布 JSON）。
核心 E 的 `WorkflowAdapter` 在装配工具时按 `inputSchema` / `parameters` 两个键名去找，
找不到就退化成空 schema（这是它注释里明确写的兼容策略）：

```java
// WorkflowAdapter
private static final Map<String, Object> EMPTY_PARAMETERS =
        Map.of("type", "object", "properties", Map.of());
```

## 三、建议

**首选**：给 `workflow` 表补一列（需要新 migration，不能改已执行的脚本）：

```sql
ALTER TABLE workflow ADD COLUMN input_schema JSONB;
```

- `POST /workflows`、`PUT /workflows/{id}` 的请求体加 `inputSchema`（可选，缺省 `{}`）；
- `GET /workflows/{id}` 返回它；
- 核心 E 侧 `resolveInputSchema` 已经兼容 `inputSchema` / `parameters` 两种键名，
  **这个字段一出现，我这边零改动就能接上**；
- 校验：必须是 object 类型的 JSON Schema，否则给 `40000`。

**退而求其次**：如果一期不打算加列，至少让工作流的 `description` 里写明
「本工作流无入参」或具体的入参约定，并在前端绑定页展示，避免模型反复试探。

## 四、附带现象：入参为空时模型会重试

`e2e_flow` 无入参 → 模型第一次调完看到 `{}`，会认为「我没传参，得重来」，
于是再调一次。默认 `toolCallLimit=3` 时这会直接吃掉最后一轮预算并触发降级
（`degraded=true`），正文里还会吐出原始的 `<｜｜DSML｜｜tool_calls>` 标记。

- 标记泄漏这一半我已在我们侧修掉（`minicoze-ai/app/agent/text_guard.py`，见 `docs/40` 第九节 P2-7）；
- 但只要入参 schema 还是空的，这种「无意义重试」就还会发生，浪费一次模型调用。

## 五、复现步骤

```bash
# 1. 建一个 start→end 的透传工作流
POST /api/workflows {"code":"e2e_flow", ..., "definition":{...}}
# 2. 绑到 Agent
PUT /api/agents/{agentId}/workflows {"items":[{"workflowId":"<id>","enabled":true}]}
# 3. 对话里让模型调用它
POST /api/conversations/chat {"agentId":"...","content":"调用 __workflow__e2e_flow"}
# 4. 观察：tools 定义里 parameters = {"type":"object","properties":{}}，
#    且 workflow_run.input 恒为 {}
```
# 外部 API / SDK 对话入口 · 接口文档

> **文档定位**：核心 E（对话后端）提供给**核心 D（API/SDK 开放平台）**调用的内部流式对话接口。
> **版本**：v1.0 · 2026-10-27 · 核心 E 朱涛
> **事实来源**：本文每一条都对应到代码——`InternalApiChatController`、`ApiChatServiceImpl`、`ApiChatRequestDTO`、`SseEventPublisherImpl`、`GlobalExceptionHandler`。
> **与设计稿的区别**：设计推演见 `docs/22`；本文只写**代码实际怎么跑**，两者不一致处以本文为准，并在 §8 单列偏差。

---

## 0. 一页速查

| 项 | 值 |
|---|---|
| 方法 / 路径 | `POST /api/internal/agent/sdk-stream` |
| 鉴权 | 内部服务令牌 `X-Service-Token`（**不是 JWT**） |
| 调用方身份 | `X-User-Id` 头，**必填**，由 D 从 `api_key.user_id` 反查后填入 |
| 请求体 | 只有 2 个字段：`agentId` + `messages` |
| 响应 | `text/event-stream`，7 类帧 |
| 会话 | **无会话**。`conversationId` 恒为 `null`，历史每次全量传 |
| 落库 | 只写 `agent_trace` 一行，**不写 conversation / message** |
| Agent 版本 | **强制正式版**，草稿（`isPreview=true`）不可用 |

一句话：**无状态、无会话、历史自带、只记账不存档。**

---

## 1. 鉴权

### 1.1 四个请求头

```http
POST /api/internal/agent/sdk-stream HTTP/1.1
Content-Type: application/json; charset=utf-8
Accept: text/event-stream
X-Service-Token: <AGENT_INTERNAL_TOKEN>     ← 必填，服务间令牌
X-User-Id: 200                               ← 必填，调用方用户 id
X-Trace-Id: a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4 ← 建议传，32 位小写 hex
```

| 头 | 必填 | 说明 |
|---|---|---|
| `X-Service-Token` | ✅ | 与 Python 侧用的是**同一个令牌**，运维零新增密钥。缺失或不匹配 → **HTTP 401** |
| `X-User-Id` | ✅ | 必须是**正整数**。缺失 / 非数字 / ≤ 0 → `code=40000` |
| `X-Trace-Id` | 建议 | 32 位小写十六进制。**非法或缺失会被服务端重新生成**，实际值以 `start` 帧 / 响应头为准 |
| `Accept` | 建议 | `text/event-stream` |

### 1.2 为什么不走 JWT

调用方是**同一进程内的核心 D**（`com.minicoze.server.openapi` 包）。把 `JWT_SECRET` 扩散给对方，等于一旦泄露就能伪造任意用户身份；服务间独立令牌把爆炸半径锁在「内部接口」这一个范围。

### 1.3 🔴 `X-User-Id` 为什么必须是头，不能做成请求体字段

请求体由**外部调用方**完全控制。信它就等于任何人构造一个请求 + 任意 `X-User-Id`，就能以别人的身份消耗 token、在别人名下写 `agent_trace`。头由 D 从 `api_key` 反查后填，D 是可信的。

**这个头不只是落库字段，还参与鉴权**（见 §1.4）。

### 1.4 越权校验

E 侧会比对 `AgentInfo.createdBy`（= `agent.created_by`）与 `X-User-Id`：

| 情况 | 行为 |
|---|---|
| `createdBy` 有值且 **≠** `userId` | 抛 `40300`（无权限） |
| `createdBy` **为 null** | **放行，不校验** |
| Agent 不存在 | 由核心 A 抛 `40400` |

**为什么 null 放行而不是拒绝**：本地 dev 通道没有 Agent 表，`createdBy` 恒为 null。判 null 拒绝会把「上游少一个字段」放大成「所有 Agent 全部不可用」。宁可漏判，不能误杀。

> **给核心 A**：`agent.created_by` 列本来就有、创建 Agent 时也会写当前用户，**但 `AgentInfoProvider.find()` 目前不返回这个字段**。不返回 → E 侧永远拿到 null → 越权校验形同虚设。这是唯一的待办（`docs/22 §6.2`）。

---

## 2. 请求体

### 2.1 结构

```json
{
  "agentId": 100,
  "messages": [
    {"role": "user", "content": "你好"}
  ]
}
```

```java
public record ApiChatRequestDTO(
        @NotNull  Long agentId,
        @NotEmpty @Valid List<ApiChatMessageDTO> messages) { }

public record ApiChatMessageDTO(
        @NotBlank String role,
        @NotBlank String content) { }
```

### 2.2 只收两个字段

**`isPreview` 和 `stream` 都不接收。**

| 字段 | D 文档写法 | 为什么 E 不收 |
|---|---|---|
| `isPreview` | 恒 `false` | 只有一个合法值，它就是**常量不是参数**。收一个恒 false 的布尔值 = 给「传 true 怎么办」留一道必须写分支的口子 |
| `stream` | 恒 `true` | 端点名 `sdk-stream` 已经表达。传 false 是返 40000 还是静默当 true？两种都是坏设计 |

✅ **不影响 D 现有代码**：Spring Boot 默认关闭 `FAIL_ON_UNKNOWN_PROPERTIES`，D 继续传这两个字段会被**静默忽略**，不必协调发版。

⚠️ **单向兼容**：反过来不成立。将来 E 加字段，D 侧必须能容忍未知字段（Jackson 默认可以，换 Gson 需显式配置）。

### 2.3 `messages` 规则（最容易踩的地方）

`role` 取值 `user` / `assistant` / `system`，**大小写不敏感**。

E 会把列表拆成三段：

```
messages[] = [ 历史消息... , 本轮输入（最后一条 user）, 末尾可选的 system ]
```

| 规则 | 说明 |
|---|---|
| **必须至少有一条 `user`** | 否则 `40000` |
| **最后一条 `user` = 本轮输入** | 它会被送去模型，**不出现在历史里** |
| **最后一条 user 之后只允许 `system`** | 出现 `assistant` → `40000`。因为「模型还没看到本轮输入却已有回复」语义无法表达，静默丢弃会让调用方误以为多轮上下文生效了 |
| **`system` 可以传，但不会原样透传** | E 会把它**抽出来合并进 Agent 的 systemPrompt**（Agent 配置在前、调用方在后，`\n\n` 分隔）。多条 system 按序拼接 |
| **`tool` 不支持** | 传 `role=tool` → `40000`。工具历史需要配套 `tool_call_id`，一期不透传 |
| **空内容自动跳过** | `content` 为空白的历史消息被忽略，不报错 |

### 2.4 🔴 `system` 为什么不能原样透传

Python 侧 `_build_messages()` 的逻辑是：**先按 `config.systemPrompt` 追加一条 system，再遍历 `messages`**。

若 E 原样把 system 放进 messages，模型会收到**两条 system**，部分端点直接 **400**。所以 E 必须抽出来合并。

### 2.5 历史长度：E 侧会兜底截断

外部链路不查库，E 侧不掌握会话，无法在查询层裁剪。**调用方传多少条，E 侧收到就多少条**，所以在 `begin()` 里做了两道上限兜底：

| 闸门 | 规则 | 默认 |
|---|---|---|
| **轮数** | 取 Agent 配置的 `history_turns`，按「轮」保留最近的 N 轮 | 未配置 = **10 轮**；上限 100 轮 |
| **绝对条数** | 再厚的 `history_turns` 也不会超过 400 条 | **400 条**（≈ 200 轮） |

**「轮」= 一问一答 = 2 条消息。** 超出部分从**最早的**开始丢弃。

🔴 **截断点一定落在 `user` 上**：若按条数硬切导致窗口以 `assistant` 开头，模型会收到一段「没有提问的助手回复」，语义错乱且部分端点直接 400。所以 E 会**向前让位到最近的 `user`**，实际保留条数可能比上限多 1 条。

```
原始 history（10 条，turns=2 → 上限 4 条）
  U A U A U A U A U A
      └───── 只看末尾 4 条 → A U A U  ← 开头是 A，不能这么切
            └─ 向前让位到 U → U A U A U  ← 实际保留 5 条
```

**调用方的建议**：仍请自行控制长度（D 侧按 `2 × 轮数` 裁剪）。E 的截断是**防炸内存的最后一道闸**，不是业务语义——被 E 悄悄砍掉历史，与调用方自己决定带多少历史，排障时观感完全不同。

⚠️ `history_turns = 0` 表示**明确不带历史**（不是「未配置」），此时 history 全丢，只发本轮输入。

### 2.6 只想说一句话怎么办

只发一条 user，无需任何历史：

```json
{"agentId": 100, "messages": [{"role": "user", "content": "你好"}]}
```

---

## 3. 响应：SSE 帧

### 3.1 字节级细节（照抄即可）

| 项 | 实测值 |
|---|---|
| 行分隔符 | **`\n`（LF）**，不是 `\r\n` |
| 帧分隔 | `data:{...}` 后跟**一个空行**（`\n\n`） |
| `event:` 后 | **无空格**，是 `event:start` 而非 `event: start` |

⚠️ 用 `line.startsWith("event: ")`（带空格）判断会**全部漏掉**。

### 3.2 帧序列

```
start → token* → tool_call → tool_result → reference → done
                 ↘ error（任一阶段失败，替代 done）
```

- `token` 是**增量**，客户端自行拼接
- `reasoning: true` 的 token 是**思维链**，推给用户展示可以，但**绝不能拼进正文**
- `reference` **位置不固定**，不得假设

### 3.3 `start` —— 与主链路唯一的差异

```
event:start
data:{"code":0,"message":"ok","data":{"type":"start","data":{"conversationId":null,"userMessageId":null,"assistantMessageId":null,"assistantSeq":0,"traceId":"a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"}}}
```

🔴 **三个 id 恒为 `null`，`assistantSeq` 恒为 `0`。**

**为什么不发假 ID**：不落 `message` 表就没有真实 `messageId`。生成一个「临时雪花」会让 SDK 使用者以为能拿它回查消息，实际查不到——**比 null 更糟**。

> **SDK 文档需注明**：外部链路的 `messageId` 恒为 `null`，**不可用于消息回溯**。要追溯只能用 `traceId` 查 `agent_trace`。

### 3.4 `token`

```
event:token
data:{"code":0,"message":"ok","data":{"type":"token","data":{"text":"你好"}}}
```

思维链（仅推理模型）：

```
event:token
data:{"code":0,"message":"ok","data":{"type":"token","data":{"text":"让我想想…","reasoning":true}}}
```

### 3.5 `tool_call` / `tool_result`

```
event:tool_call
data:{"code":0,"message":"ok","data":{"type":"tool_call","data":{"toolCallId":"call_001","toolName":"weather__query","arguments":{"city":"广州"}}}}
```

```
event:tool_result
data:{"code":0,"message":"ok","data":{"type":"tool_result","data":{"toolCallId":"call_001","toolName":"weather__query","status":"SUCCESS","output":{"temp":26},"error":null,"durationMs":820}}}
```

| 字段 | 说明 |
|---|---|
| `status` | `SUCCESS` / `FAILED` |
| `output` | 结构随工具而异，可能是对象也可能是字符串 |
| `error` | 失败原因；成功时为 `null`（字段仍在，不省略） |

⚠️ **工具失败 `status="FAILED"` 但流不中断**，模型会基于错误信息继续回答。

工具名格式：插件 = `{pluginCode}__{toolCode}`；工作流 = `__workflow__{workflowCode}`。

### 3.6 `reference`

```
event:reference
data:{"code":0,"message":"ok","data":{"type":"reference","data":{"chunkId":"78123","documentName":"产品手册.pdf","score":0.87}}}
```

⚠️ 字段是 `documentName`，**不是 `docName`**。没有 `snippet` / `index` 字段。

### 3.7 `done`

```
event:done
data:{"code":0,"message":"ok","data":{"type":"done","data":{"model":"deepseek-v4.1-flash","modelId":"1900000000000000001","tokenUsage":"{\"promptTokens\":1520,\"completionTokens\":386,\"totalTokens\":1906}","durationMs":2340,"ttftMs":620,"promptTokens":1520,"completionTokens":386,"totalTokens":1906,"reasoningTokens":0,"llmCallCount":2,"toolCallCount":1,"referenceCount":1,"finishReason":"stop","degraded":false}}}
```

| 字段 | 说明 |
|---|---|
| `tokenUsage` | 🔴 **嵌套 JSON 字符串**，不是对象。**别去解析它**，用下面展平的三个字段 |
| `promptTokens` / `completionTokens` / `totalTokens` | 直接用这三个 |
| `reasoningTokens` | 已含在 `completionTokens` 内，**不要相加** |
| `ttftMs` / `durationMs` | 首字耗时 / 总耗时 |
| `llmCallCount` | 模型调用轮数，多轮 ReAct 会 > 1 |
| `finishReason` | `stop` / `tool_limit` |
| `degraded` | `true` = 因工具轮数触顶而直接作答 |

🔴 **`done` 帧不带 `messageId` / `traceId`**。`traceId` 从 `start` 帧或响应头 `X-Trace-Id` 取。

### 3.8 `error`

```
event:error
data:{"code":50201,"message":"Agent 服务不可用","data":{"type":"error","data":null}}
```

🔴 **`code` 在信封顶层**（`data.code`），`data.data` 恒为 `null`。别写成 `/data/data/code`。

⚠️ 流已开始后出错**只能发 error 帧**——HTTP 状态码此时已提交为 200，改不了。

---

## 4. 错误码

### 4.1 两种失败，形态完全不同（关键）

| 阶段 | 响应形态 | 怎么判断 |
|---|---|---|
| **请求阶段**（鉴权、参数、Agent、越权） | `Result` JSON | body 的 `code`（HTTP 只有 401/403/500 有意义） |
| **流式阶段**（模型报错、超时） | SSE `error` 帧 | 帧内 `code` |

```json
// 请求阶段失败：普通 JSON，不是 SSE（这条是 403，HTTP 也是 403）
{"code":40300,"message":"无权限","data":null,"traceId":"a1b2..."}
```

### 4.2 错误码表

| code | 含义 | HTTP | 触发时机 |
|---|---|---|---|
| `0` | 成功 | 200 | — |
| `40100` | 未认证或令牌无效 | **401** | `X-Service-Token` 缺失/错误 |
| `40000` | 参数校验失败 | **200** | `agentId` 空 / `messages` 空 / 无 user / role 非法 / `X-User-Id` 非法 |
| `40300` | 无权限 | **403** | Agent 不属于该用户 |
| `40400` | 资源不存在 | **200** | Agent 不存在（**由核心 A 抛**） |
| `40401` | 模型配置不存在或已删除 | **200** | Agent 绑定的模型不可用 |
| `40901` | 重复提交 | **200** | 同 `traceId` 已有链路记录 |
| `40903` | Agent 尚未发布 | **200** | 无正式版（**由核心 A 抛**） |
| `50201` | Agent 服务不可用 | SSE 帧 / 502 | 上游异常 |
| `50401` | Agent 服务超时 | SSE 帧 | 链路超时（默认 300s） |
| `50000` | 服务内部错误 | **500** | 未捕获异常 |

### 4.3 🔴 不要靠 HTTP 状态码判断业务结果

**状态码取 `ErrorCode.getHttpStatus()` 逐条映射（方案 A，2026-10-28）**：401xx→401、403xx→403、404xx→404、409xx→409、429xx→429、5xxxx→500/502/504；`400xx` 与 `440xx` 段仍是 **200**。**错误信息始终只在 body 的 `code` 里，判结果只读 `code`。**

| HTTP | 含义 | 谁写的 |
|---|---|---|
| **401** | 令牌缺失/错误（`code=40100`） | `InternalAuthFilter` / `GlobalExceptionHandler` |
| **403** | 无权限（`code=40300`） | `GlobalExceptionHandler` |
| **404** | 业务码 40400/40401（**不是**「路径不存在」） | `GlobalExceptionHandler` |
| **200** | 也可能是业务失败（400xx / 440xx 段） | 正常返回路径 |
| **500** | 未捕获异常（`code=50000`） | `GlobalExceptionHandler` |
| **200** | **其余一切**，包括参数错、越权以外的不存在、重复提交 | `GlobalExceptionHandler` |

**SDK 的正确做法**：先看 HTTP 是否为 401/403/500，其余一律解析 body 的 `code`。

### 4.4 `40901` 幂等语义

`trace_id` 是 `agent_trace` 的主键，天然是幂等键。**同一个 traceId 重复请求会得到 40901**，而不是跑第二次。

- 调用方重试**必须换新 traceId**
- 反过来，若想「同一请求只跑一次」，重试时**保持 traceId 不变**即可——第二次会被 40901 挡住

---

## 5. 完整调用示例

```bash
curl -N --noproxy '*' \
  -X POST 'http://127.0.0.1:8080/api/internal/agent/sdk-stream' \
  -H 'Content-Type: application/json; charset=utf-8' \
  -H 'Accept: text/event-stream' \
  -H 'X-Service-Token: dev-internal-token' \
  -H 'X-User-Id: 200' \
  -H 'X-Trace-Id: a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4' \
  -d '{
        "agentId": 100,
        "messages": [
          {"role": "user", "content": "你好"}
        ]
      }'
```

带历史的第二轮：

```json
{
  "agentId": 100,
  "messages": [
    {"role": "user",      "content": "介绍一下广州"},
    {"role": "assistant", "content": "广州是广东省省会…"},
    {"role": "user",      "content": "那深圳呢？"}
  ]
}
```

带调用方 system 约束：

```json
{
  "agentId": 100,
  "messages": [
    {"role": "system", "content": "回答不超过 50 字，不要用敬语"},
    {"role": "user",   "content": "介绍一下广州"}
  ]
}
```

---

## 6. 与主链路（WEB_UI）的差异

| 维度 | 主链路 `/conversations/chat` | 外部链路 `/internal/agent/sdk-stream` |
|---|---|---|
| 身份来源 | JWT（httpOnly Cookie） | `X-User-Id` 头 |
| 会话 | 有，`conversation_id` 必填 | **无**，恒 `null` |
| 落库 | conversation + message + trace | **只落 agent_trace** |
| `start` 帧 | 三个 id 有真实值 | **三个 id 恒 null** |
| Agent 版本 | 支持 `isPreview` 草稿试聊 | **强制正式版** |
| 历史 | E 侧按 `historyTurns` 查库截断 | **调用方全量传入，E 不截断** |
| 停止 | 有 `stop` 接口 | **无**，靠断开连接 |
| 越权校验 | 不校验（用户操作自己的 Agent） | **校验 `createdBy`** |
| 帧契约 | **完全相同**（仅 `start` 的 3 个 id 值不同） | **完全相同** |

---

## 7. 已知限制

| # | 限制 | 影响 | 谁来解 |
|---|---|---|---|
| 1 | 越权校验**依赖核心 A 返回 `createdBy`** | 不返回则校验失效（全放行） | 核心 A |
| 2 | 历史有兜底截断（§2.5） | 超限时 E 会静默丢弃最早的部分 | 已兜底；调用方宜自行控制 |
| 3 | 不支持 `role=tool` 历史 | 多轮工具上下文无法回放 | 一期不做 |
| 4 | 无停止接口 | 只能靠断开连接停止 | 设计如此 |
| 5 | `messageId` 恒 null | 无法按消息回溯，只能按 `traceId` | 设计如此 |
| 6 | 无心跳帧 | 长耗时（>60s）可能被中间层掐断 | 待评估 |

---

## 8. 🔴 实现现状与设计稿的偏差（**给组员，务必看**）

以下三条是**代码实际行为与 `docs/22` 设计推演的差异**，本文以代码为准。第 1、2 条需要人决策或改动。

### 8.1 ~~业务错误的 HTTP 状态码不一致~~ → ✅ 已按 E1 口径修复（2026-10-27）

**原状**：设计稿与 `ErrorCode` 注释都写「标注了状态码的须同时设置对应 HTTP 状态」，但 `GlobalExceptionHandler.handleBusinessException()` **写死 `HttpStatus.OK`**，`ErrorCode.getHttpStatus()` 在 `main` 目录**零调用点**。结果 `40300` 在 Security 层是真 403、在 Service 层是 200 —— **同一个码两种状态**。

**E1 口径（已落地）**：只有**协议层**错误用真状态码。

| 层 | 码 | HTTP | 谁处理 |
|---|---|---|---|
| 协议层 | `40100` | **401** | `InternalAuthFilter` / `RestAuthenticationEntryPoint` / `GlobalExceptionHandler` |
| 协议层 | `40300` | **403** | `RestAccessDeniedHandler` / `GlobalExceptionHandler` |
| **业务层** | `40000` / `40400` / `40401` / `40901` / `40903` / `440xx` | **200** | `GlobalExceptionHandler` |
| 服务端故障 | `50000` | **500** | `GlobalExceptionHandler` |

**为什么不改成读 `getHttpStatus()`**：那会一次性把 `40400` / `40901` / `440xx` 全变成真 404/409，等于单方面推翻 `docs/api.md` 已定的约定。尤其 `40400` 在本模块承载「资源不属于当前用户」的语义（防枚举他人会话 id），做成真 404 会让前端无法区分「路径不存在」与「无权访问」。

**改动**：`GlobalExceptionHandler.handleBusinessException()` 加 40100/40300 特判（约 8 行），`ErrorCode` 两处注释改成 `httpStatus` **当前不参与响应**，`docs/api.md §0` 同步口径。

**验证**：新增 `GlobalExceptionHandlerStatusTest` 8 个用例（2 个协议层 + 6 个业务层 + `customCode` 构造器不 NPE）。全量 **185 run / 0 fail / 12 skip**。反向验证：退回「一律 200」→ 恰好 2 个协议层用例失败。

> 🔴 **这个偏差能活这么久，是因为全项目原本一条断言 HTTP 状态码的用例都没有。** 现在补上了。

### 8.2 `40400` / `40903` 目前可能抛不出来

`AgentInfoProvider` 的接口注释写着它会抛 `40400`（Agent 不存在）/ `40903`（未发布），但：

- **核心 A 的实现尚未落地**，仓库里没有实现类
- 本地 dev 通道（`DevLlmConfig`）的 lambda **对任何 `agentId` 都返回同一个配置**，不校验存在性
- `ApiChatServiceImpl` 拿到 `agentInfo == null` 时**不抛异常**，而是走「核心 A 未接入」的占位路径继续跑

**影响**：
- **本地/联调阶段**：传一个不存在的 `agentId` **不会报 40400**，会正常返回一个用 dev 配置跑出来的回答。排障时容易误判成「Agent 存在」
- **生产阶段**：依赖核心 A 严格按契约抛。**A 若不抛，外部调用方查不到「Agent 不存在」这个错误**

**待办**：核心 A 实现 `AgentInfoProvider` 时必须抛这两个码；E 侧不宜代抛（会掩盖 A 未接入的事实）。

### 8.3 ~~历史不截断~~ → ✅ 已兜底（2026-10-27）

**原状**：`buildContext()` 是 `messages.addAll(history)`，**完全不截断**。主链路的截断在 `ChatServiceImpl.prepare()` 的 DB 查询里，外部链路没有对应逻辑 → 传多少发多少，是当时唯一能 OOM / 超 token 的入口。

**已修**：`ApiChatServiceImpl.begin()` 增加 `trimHistory()` 两道上限（`history_turns` 轮数 + 400 条绝对上限），截断点对齐到 `user` 边界。详见 §2.5。

**验证**：新增 5 个用例（原样透传 / 按轮截断 / 边界对齐 / turns=0 清空 / 绝对上限），全量 **177 run / 0 fail / 12 skip**。反向验证：删掉 `user` 边界对齐那几行 → `trimAlignsBackwardToUserWhenWindowStartsAtAssistant` 精确失败。

⚠️ **一个踩过的坑值得记**：`historyTurns` 被引入后，`stubAgent()` 里必须补 `when(agentConfigService.historyTurns(any())).thenReturn(10)`。**Mockito 对 `int` 的默认返回值是 0**，而 0 的语义恰好是「明确不带历史」——不补这个桩，所有历史相关用例会**静默清空历史**却仍然"通过"（若断言只看状态码）。

### 8.4 ~~流式期间日志丢了 traceId~~ → ✅ 已修（2026-10-27）

**原状**：`PythonAgentClientServiceImpl.run()` 用 `webClient...subscribe(onNext, onError, onComplete)` 消费 NDJSON 流，**没指定 Scheduler**，三个回调都跑在 `reactor-http-nio-*` 线程上。MDC 与 `TraceIdContext` 都是 ThreadLocal，不跨线程；`TraceMdcTaskDecorator` 只装饰 `traceExecutor` 提交的任务，覆盖不到 Reactor 的事件循环线程。**症状：流式期间全部日志打成 `[traceId=-]`**——恰好是最需要 traceId 的那条链路。

> 注意症状**只在 logback 前缀**。`ApiChatServiceImpl` 打日志用的是显式参数 `prep.traceId()`（不是 MDC 占位符），所以消息体里的 `traceId=xxx` 一直是对的，容易误判成「没问题」。

**修法**：加 `withTrace(traceId, action)` 包裹三个回调——进回调前 `bind`，`finally` 里还原**执行前快照**（不是简单 `clear()`，Reactor 线程会复用）。

**为什么不用别的方案**：`Hooks.onEachOperator` 影响全局所有流、埋雷太深；`contextWrite` 只能传 Reactor Context，读不到 `TraceIdContext` 这个 ThreadLocal。

**验证**：`PythonAgentClientTraceIdTest` 8 用例。反向验证：去掉 `bind` → 恰好 `traceIdVisibleInsideCallback` 失败。

⚠️ **这一节差点写成假报告，坑值得记**：首版测试用 `Mono.just(ClientResponse...)` 造桩，而 `Mono.just` 是**同步发射**的，回调仍在调用线程执行——于是「去掉修复代码」测试**照样 4 个全绿**。必须用 `Mono.fromCallable(...).subscribeOn(Schedulers.boundedElastic())` 才真正切线程。类里留了一条护栏 `callbacksRunOffCallerThread()` 断言回调线程 ≠ 调用线程，就是为了防止这个类日后悄悄退化成假覆盖。

**顺带修掉的一个真缺陷**：`translate()` 的兜底分支原本把**任何未知异常**都判成 `50401`（超时）。504 会把人引去查「下游慢」，而真因可能完全无关。已收窄为只有 `TimeoutException` → `50401`，其余 → `50201`。配套加了 `realTimeoutMapsToGatewayTimeout` 用例守住真超时不被误改。

---

## 附：相关文档

| 文档 | 内容 |
|---|---|
| `docs/22` | 外部链路接入方案（设计推演、与 D 文档的 9 处契约冲突） |
| `docs/23` | 7 类帧的真实字节输出（本文 §3 的来源） |
| `docs/24` | 主链路（WEB_UI）完整接口文档 |
| `docs/17` | 核心 E 开发规约（三段事务、SSE 纪律） |
# miniCoze 接口协议

> ⚠️ **文档定位（2026-10-18）**
>
> 本文档已从「纯占位骨架」升级为**正式接口契约**。分两部分：
>
> | 章节 | 状态 | 说明 |
> | --- | --- | --- |
> | §0 ~ §0.3、§1、§2 | ✅ 现行 | 统一响应、鉴权、健康检查，骨架已实现 |
> | §3 ~ §5 | 🚫 已删除 | 仅作协议风格参考，**不要照此开发** |
> | **§6、§7** | ✅ **定稿契约** | 核心 E 链路 A：对话与会话接口 |
> | **§8** | ✅ **定稿契约** | 链路 B：Java↔Python 内部接口 |
>
> 骨架重构（commit `a7afddb`）已删除的占位接口：
> `GET /api/agents`、`GET /api/agents/{id}`、`GET /api/workflows`、
> `POST /api/chat`、`POST /api/chat/stream`，以及承载它们的
> `com.minicoze.server.dto.ChatRequestDTO`。
>
> 原因：这些接口零业务且包路径已随模块化调整变更；原 `ChatController` 的 SSE 事件名
> `message`/`done` 也与定稿契约的 7 类事件不一致，保留会误导接入方。
>
> **当前后端已实现的对外接口**：
>
> | 方法 | 路径 | 说明 |
> | --- | --- | --- |
> | GET | `/api/health` | 健康检查（免鉴权） |
> | POST | `/api/auth/login` | 占位登录，签发 JWT（免鉴权，不校验口令） |
> | GET | `/api/auth/me` | 当前登录用户，需令牌 |
>
> **核心 E（对话后端链路）待实现接口**见 §6、§7，实现于 `conversation` 模块。

## 接口文档（Knife4j）

- Knife4j UI：`http://<host>:<port>/api/doc.html`（容器内经网关为 `http://localhost:${NGINX_PORT}/api/doc.html`）
- OpenAPI JSON：`/api/v3/api-docs`；分组 JSON：按模块分组（`system`、`auth` 等，定义见 `application.yml` 的 `springdoc.group-configs`）
- 开关：`DOC_ENABLED`（默认 `true`；生产置 `false`，或在 Nginx 放开 `deploy/nginx/nginx.conf` 中注释掉的文档屏蔽规则）
- 注解约定：Controller 用 `@Tag` / `@Operation`，DTO 用 `@Schema`；本阶段只描述占位接口，不含业务字段

## 0. 统一响应结构

所有接口（含失败）统一返回：

```json
{ "code": 0, "message": "ok", "data": null }
```

- **HTTP 状态码口径（方案 A，2026-10-28 拍板）**：状态码统一取团队错误码表第 3 列
  （即 `ErrorCode.getHttpStatus()`），由 `GlobalExceptionHandler` 逐条映射：

  | 码段 | HTTP 状态 | 说明 |
  | --- | --- | --- |
  | `401xx` | 401 | 与 Filter / Security 层一致，否则同码两层不一致 |
  | `403xx` | 403 | 同上 |
  | `404xx` | 404 | `40400` 资源不存在、`40401` 模型配置不存在 |
  | `409xx` | 409 | 状态冲突：重复提交 / 会话已删 / 草稿冲突 / Agent 未发布 |
  | `429xx` | 429 | 限流 |
  | `5xxxx` | 500 / 502 / 504 | 内部错误 / 下游不可用 / 超时 |
  | `400xx`、`440xx` | **200** | 这两个码段在错误码表里第 3 列本就标 200 |

  **body 结构在所有情况下都不变**，仍是 `{code, message, data, traceId}`。
  **判业务结果请只读 body 的 `code`，不要靠 HTTP 状态分流** —— 200 也可能失败，
  404 也可能是业务码 40400 而非「路径不存在」。
- 未捕获系统异常：HTTP 500 + `code 50000`，body 仍为上述统一结构。
- 🔴 **前端必须同时适配**：`minicoze-web/src/utils/request.ts` 的 axios 失败分支要能从
  `error.response.data` 取业务 `code` / `message`。否则业务码返真 4xx 时，前端只能显示
  axios 固定文案「Request failed with status code 404」，后端写的中文提示全部丢失。
- 本阶段固定错误码：`40000` 参数校验失败、`40100` 未认证或令牌无效、`40300` 无权限、`50000` 服务器内部错误。
- 占位数据约定：**列表类接口 `data` 为 `[]`，单对象类接口 `data` 为 `null`，不混用。**
- 本阶段固定错误码：`40000` 参数校验失败、`40100` 未认证或令牌无效、`40300` 无权限、`50000` 服务器内部错误。
- 占位数据约定：**列表类接口 `data` 为 `[]`，单对象类接口 `data` 为 `null`，不混用。**

## 0.1 接口鉴权（JWT）

除白名单外的接口都需要携带令牌：

```
Authorization: Bearer <accessToken>
```

白名单（无需令牌）：`/api/health`、`/api/auth/login`、`/api/doc.html`、`/api/swagger-ui*`、`/api/v3/api-docs/**`，以及骨架期占位接口 `/api/agents/**`、`/api/workflows/**`、`/api/chat/**`（接入真实业务时移除）。

## 0.2 POST /api/auth/login（占位登录）

请求：

```json
{ "username": "demo", "password": "123456" }
```

响应 200：

```json
{
  "code": 0,
  "message": "ok",
  "data": {
    "accessToken": "eyJhbGciOiJIUzI1NiJ9...",
    "tokenType": "Bearer",
    "expiresIn": 7200
  }
}
```

说明：本阶段**不校验口令、不查用户表**；`APP_ENV=prod` 时返回 HTTP 200 + `code 40300` 拒绝签发。

## 0.3 GET /api/auth/me（受保护）

请求头：`Authorization: Bearer <accessToken>`

响应 200：

```json
{ "code": 0, "message": "ok", "data": { "username": "demo", "authorities": ["ROLE_USER"] } }
```

未携带或令牌无效/过期：

```json
{ "code": 40100, "message": "未认证或令牌无效", "data": null }
```

## 1. GET /api/health（前端 → Spring）

请求：无 body

响应 200：

```json
{
  "code": 0,
  "message": "ok",
  "data": { "service": "minicoze-server", "status": "up" }
}
```

## 2. GET /ai/health（Spring → Python，经 Nginx /ai 调试）

响应 200：

```json
{
  "code": 0,
  "message": "ok",
  "data": { "service": "minicoze-ai", "status": "up" }
}
```

## 3. GET /api/agents（列表类占位）

> 🚫 **已删除（commit `a7afddb`）**。本节内容仅作协议风格参考，**不要照此开发**。
> 列表类接口将由核心 A（单 Agent 搭建）在 `agent` 模块实现。

响应 200：

```json
{ "code": 0, "message": "ok", "data": [] }
```

## 4. GET /api/agents/{agentId}（单对象占位）

> 🚫 **已删除（commit `a7afddb`）**。同第 3 节，仅作风格参考。
> 由核心 A 在 `agent` 模块实现。

响应 200：

```json
{ "code": 0, "message": "ok", "data": null }
```

## 5. GET /api/workflows（列表类占位）

> 🚫 **已删除（commit `a7afddb`）**。同第 3 节，仅作风格参考。
> 由核心 C（工作流）在 `workflow` 模块实现。

响应 200：

```json
{ "code": 0, "message": "ok", "data": [] }
```

## 6. POST /api/conversations/chat（链路 A · 核心 E · 定稿契约）

>✅ **这是链路 A 的正式契约**，与旧占位 `POST /api/chat` 无关。
> 实现位置：`conversation` 模块（核心 E），命名遵循
> [`docs/08-后端包结构与命名规范.md`](08-后端包结构与命名规范.md)。

⚠️ **无独立「创建会话」接口（v10 延迟创建）**：点「新建对话」不落库，
`conversationId` 在请求体且**可选**，不传即新会话，服务端在本次请求内创建。

⚠️ **路径不带版本号**：统一 `/api/xxx`，**不要写 `/api/v1/xxx`**。
且`server.servlet.context-path` 已是 `/api`，故 Controller 的
`@RequestMapping("/conversations/chat")` **不能再写 `/api` 前缀**，
否则拼成 `/api/api/conversations/chat` 直接 404。

### 6.1 请求

请求头：

```
Authorization: Bearer <accessToken>
Content-Type: application/json
X-Trace-Id: <32 位小写 hex>
```

`X-Trace-Id` 由**前端生成**（32 位小写 hex，正则 `^[0-9a-f]{32}$`），Java 侧只校验，
缺失或非法则兜底重生成并记 WARN；Python 与 B/C/F 模块**只透传不生成**。
断网重试时**复用同一 traceId**。

请求体：

```json
{
  "conversationId": "1857394857386752000",
  "agentId": "1857394857386752001",
  "content": "你好",
  "variables": {}
}
```

- `conversationId`：**可选**。不传 = 新会话（服务端延迟创建）。
- `variables{}`：变量透传给运行时，由 `AgentRuntimeContext` 带往 Python。
- 🔴 **上下文历史轮数不由前端传**，由 Agent 版本配置决定：
  `agent_version.history_turns`（核心 A 的字段）。
  **「轮」= 一问一答 = 2 条消息**（USER + ASSISTANT）。
  未配置时用服务端默认 10 轮；配 0 表示明确不带历史；上限 100 轮。
- **BIGINT ID 在浏览器侧一律以字符串出现**（避免 JS 大数精度丢失）。
  这是**序列化形态**，不是类型：Java 侧 DTO/VO 的字段类型是 `Long`，
  出参由 `JacksonConfig` 全局转成字符串，入参则由 Jackson 自动把字符串转回 `Long`。
  前端继续按字符串处理即可，形态与之前完全一致。

### 6.2 SSE 响应

响应头：

```
Content-Type: text/event-stream; charset=UTF-8
Cache-Control: no-cache
X-Accel-Buffering: no
```

⚠️ **必须用 POST + fetch + ReadableStream，不要用 `EventSource`**
（`EventSource` 只支持 GET，无法带请求体与自定义头）。
骨架已提供 `minicoze-web/src/utils/sse.ts` 的 `postSSE`，直接复用。

### 6.3 七类事件

| 事件 | 触发时机 | 关键字段 | 来源 |
| --- | --- | --- | --- |
| `start` | 流开始 | `conversationId`、`messageId`、`seq` | **Java 发** |
| `token` | 增量文本 | `text` | Python |
| `tool_call` | 模型请求调工具 | `toolName`、`arguments` | Python |
| `tool_result` | 工具执行完 | `toolName`、`status`、`output` | Python |
| `reference` | 知识库引用 | `chunkId`、`documentName`、`score` | Python |
| `done` | 正常结束 | `finishReason`、各类 token 计数 | Python |
| `error` | 异常 | `code`、`message` | Python |

⚠️ **`start` 帧由 Java 侧下发**，不经 Python：conversationId / messageId / seq 只有落库后才确定。
Python 只发 6 类，Java 侧负责把链路 B 的NDJSON **映射**为链路 A 的 SSE（协议转换发生在 Java）。

⚠️ **推理模型的 `token` 帧带 `reasoning` 标记**：
推理模型（DeepSeek-V4-Pro 等）的正式答案在 `delta.content`，
思考过程在 `delta.reasoning_content`——两个字段。
思考过程也走 `token` 事件，但载荷多一个 `"reasoning": true`：

```
event: token
data: {"code":0,"message":"ok","data":{"text":"让我想想…","reasoning":true}}
```

前端据此**区别渲染**（如灰色小字折叠），**不要把它拼进正文**。
服务端侧也已保证：带 `reasoning` 标记的帧**不会**累加进 `message.content`
（思维链不是正文，用户刷新后看到的应该是干净的答案）。

帧序列示意：

```
event: start
data: {"code":0,"message":"ok","data":{"conversationId":"1857394857386752000","messageId":"1857394857386752010","seq":2,"traceId":"a1b2c3d4e5f60718293a4b5c6d7e8f90"}}

event: token
data: {"code":0,"message":"ok","data":{"delta":"你好"}}

event: tool_call
data: {"code":0,"message":"ok","data":{"toolName":"knowledge_search","arguments":{"query":"..."}}}

event: tool_result
data: {"code":0,"message":"ok","data":{"toolName":"knowledge_search","status":"SUCCESS","output":"..."}}

event: reference
data: {"code":0,"message":"ok","data":{"chunkId":"c-001","documentName":"手册.pdf","score":0.87}}

event: done
data: {"code":0,"message":"ok","data":{"finishReason":"stop","messageId":"1857394857386752010"}}
```

错误帧：

```
event: error
data: {"code":50000,"message":"internal error","data":null}
```

心跳：Java 侧每 15s 发送注释帧 `: ping\n\n`（SSE 注释行，客户端须忽略）。

⚠️ **`reference` 事件顺序不固定**：v10.1 起知识库从「预注入」改为「工具调用」，
`reference` 从「首 token 之前」变为「夹在 `tool_call` / `tool_result` 之间」，
客户端不得假设它出现在固定位置。

⚠️ **无 `content_type` 字段**（v10.2 删除）：大模型统一返回纯文本流，
`delta` 只有字符不携带格式标记。基础 C 统一用 Markdown 渲染器处理。

### 6.4 落库与排序（客户端需知）

- 本次「发送」会写三行：插 user message → 插 assistant 占位（`STREAMING`）→ 流结束后 UPDATE。
- 对话顺序按 `message.seq`（**会话内单调递增**）排序，**不是** `created_at`。
- `seq` 由核心 E 统一分配；删除会话后行不存在（三态：ACTIVE / DELETED / 无行）。

## 7. 会话与消息查询（核心 E 提供）

> 供基础 C（对话页 UI）接入使用，落库与历史展示归基础 C，查询接口由核心 E 提供。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/conversations` | 会话列表（按 `last_trace_id` / 更新时间倒序） |
| GET | `/api/conversations/{conversationId}/messages` | 消息列表，**按 `seq` 升序** |
| DELETE | `/api/conversations/{conversationId}` | 软删（写 `deleted_at`），非物理删除 |
| GET | `/api/traces/{traceId}` | 单次链路明细（替代幂等键的查历史方式）

## 8. Java↔Python 内部链路（路径前缀 /internal，仅容器内网可达）

链路 B 与链路 A 是两套独立协议，**对外不暴露**。

- `POST /internal/agent/run` → 请求体 `AgentRuntimeContext`，响应为 **NDJSON**（一行一个事件）
- Python 只发 6 类事件（`token` / `tool_call` / `tool_result` / `reference` / `done` / `error`），
  `start` 帧由 Java 侧生成后随链路 A 的 SSE 下发（conversationId / messageId / seq 落库后才确定）

调用链：`前端 --SSE--> Spring Boot --NDJSON--> http://ai-service:8000/internal/agent/run`。

### 8.1 模型连接信息按 Agent 动态下发

🔴 `agentConfig` 里带**模型服务商的连接信息**，Python 据此动态请求，**不读固定配置项**：

| 字段 | 来源 | 说明 |
|---|---|---|
| `baseUrl` | `model_config.base_url` ?? `model_provider.base_url` | OpenAI 兼容端点，不含 `/chat/completions`；为空则继承服务商 |
| `apiKey` | `model_config.api_key_cipher` + `api_key_iv` 解密 | **明文**，仅用于拼 `Authorization: Bearer`；⚠️ 禁止进日志/出参 |
| `modelName` | `model_config.model_name` | 实际调用标识，如 `qwen-plus` / `deepseek-chat` |
| `modelId` | `model_config.id` | 落库用（`agent_trace.model_id`） |

解析链：`agent_version.model_config_id` → `model_config` → （必要时）`model_provider`。

理由：不同 Agent 可挂不同服务商（百炼 / DeepSeek / Kimi…），用固定配置项会锁死成一家；
且「静默回落到默认地址」可能打到别的服务商（花错钱 / 泄露 Key），所以缺配置时
Python 直接报「模型服务地址未配置」。

路由约束：
- `AI_SERVICE_URL` 不含任何路径前缀（形如 `http://localhost:8000`），路径由代码内用常量拼接
  （见 `HttpClientConfig.AI_AGENT_RUN_PATH`），严禁出现 `/ai/ai/...` 或 `/api/api/...`
- Nginx 只透出 `location = /ai/health` 这一个精确路径；`/ai/` 下其余路径一律 `return 404`
- 原 `POST /ai/chat`、`POST /ai/chat/stream` 占位接口**已随目录重构删除**，请勿再参照

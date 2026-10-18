# miniCoze 接口协议示例

本文件只描述**占位协议骨架**：本阶段不实现用户、权限、智能体、工作流、插件、知识库、模型接入等业务逻辑，也不含任何数据库表设计。

> ⚠️ **重要变更（2026-10-17，commit `a7afddb`「后端骨架重构」）**
>
> 本文档第 2 ~ 7 节描述的**全部占位接口已随骨架重构删除**，包括：
> `GET /api/agents`、`GET /api/agents/{id}`、`GET /api/workflows`、
> `POST /api/chat`、`POST /api/chat/stream`，
> 以及承载它们的 `com.minicoze.server.dto.ChatRequestDTO`。
>
> 原因：这些接口零业务且包路径已随模块化调整变更（`ChatController` 的 SSE 事件名
> `message`/`done` 也与接口契约的 7 类事件不一致），保留会误导接入方。
>
> **当前后端仅存以下对外接口**：

  | 方法 | 路径 | 说明 |
  | --- | --- | --- |
  | GET | `/api/health` | 健康检查（免鉴权） |
  | POST | `/api/auth/login` | 占位登录，签发 JWT（免鉴权，不校验口令） |
  | GET | `/api/auth/me` | 当前登录用户，需令牌 |

>
> 流式对话接口由核心 E 在 `conversation` 模块实现，契约另见核心 E 的接口文档。
> 下文保留历史内容仅作协议风格参考，**不要照此开发**。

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

- 业务失败：HTTP 200 + `code != 0`。
- 未捕获系统异常：HTTP 500，body 仍为上述统一结构。
- **认证/授权失败（有意例外）**：HTTP 401 + `code 40100`、HTTP 403 + `code 40300`，body 仍是统一结构（协议层错误用状态码表达）。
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

响应 200：

```json
{ "code": 0, "message": "ok", "data": [] }
```

## 4. GET /api/agents/{agentId}（单对象占位）

响应 200：

```json
{ "code": 0, "message": "ok", "data": null }
```

## 5. GET /api/workflows（列表类占位）

响应 200：

```json
{ "code": 0, "message": "ok", "data": [] }
```

## 6. POST /api/chat（同步占位）

请求：

```json
{ "message": "你好", "sessionId": "s-001" }
```

后端承载类：`com.minicoze.server.dto.ChatRequestDTO`（字段 `message`、`sessionId`），命名遵循 [`docs/08-后端包结构与命名规范.md`](08-后端包结构与命名规范.md)。
> ⚠️ 历史内容：该类已随骨架重构删除，现位于 `conversation` 模块由核心 E 重新设计。
前端 TS 类型（`minicoze-web/src/types/api.ts` 的 `ChatRequest`）与 Python 模型（`minicoze-ai/app/schemas/chat.py` 的 `ChatRequest`）属各自模块，不在后端分层规范约束内，字段与本契约保持一致。

响应 200（单对象占位，本阶段固定 null）：

```json
{ "code": 0, "message": "ok", "data": null }
```

## 7. POST /api/chat/stream（SSE 流式占位）

请求：同 POST /api/chat（同样由 `ChatRequestDTO` 承载）

响应头：

```
Content-Type: text/event-stream; charset=UTF-8
Cache-Control: no-cache
X-Accel-Buffering: no
```

响应体帧序列（3 帧 message + 1 帧 done，不调用任何模型）：

```
event: message
data: {"code":0,"message":"ok","data":{"delta":"占位文本 1"}}

event: message
data: {"code":0,"message":"ok","data":{"delta":"占位文本 2"}}

event: message
data: {"code":0,"message":"ok","data":{"delta":"占位文本 3"}}

event: done
data: {"code":0,"message":"ok","data":{"finishReason":"stop"}}

```

错误帧：

```
event: error
data: {"code":50000,"message":"internal error","data":null}

```

心跳：Python 侧真实实现每 15s 发送注释帧 `: ping\n\n`，占位实现不发。

## 8. Java↔Python 内部链路（路径前缀 /internal，仅容器内网可达）

链路 B 与链路 A 是两套独立协议，**对外不暴露**。

- `POST /internal/agent/run` → 请求体 `AgentRuntimeContext`，响应为 **NDJSON**（一行一个事件）
- Python 只发 6 类事件（`token` / `tool_call` / `tool_result` / `reference` / `done` / `error`），
  `start` 帧由 Java 侧生成后随链路 A 的 SSE 下发（conversationId / messageId / seq 落库后才确定）

调用链：`前端 --SSE--> Spring Boot --NDJSON--> http://ai-service:8000/internal/agent/run`。

路由约束：
- `AI_SERVICE_URL` 不含任何路径前缀（形如 `http://localhost:8000`），路径由代码内用常量拼接
  （见 `HttpClientConfig.AI_AGENT_RUN_PATH`），严禁出现 `/ai/ai/...` 或 `/api/api/...`
- Nginx 只透出 `location = /ai/health` 这一个精确路径；`/ai/` 下其余路径一律 `return 404`
- 原 `POST /ai/chat`、`POST /ai/chat/stream` 占位接口**已随目录重构删除**，请勿再参照

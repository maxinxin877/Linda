# 外部 API / SDK 对话链路接入方案

| 项 | 值 |
|---|---|
| 文档编号 | 22 |
| 提出 | 核心 E 朱涛 |
| 对手方 | 核心 D（马均欣，`openapi` + `sdk/java`） |
| 依据 | 飞书《核心D-技术开发文档》v?（2026-10-25）、《核心D-对外接口文档》v1.7（2026-10-17） |
| 代码基线 | `D:\miniCoze`，`minicoze-server`（`conversation` 模块） |
| 状态 | **方案待拍板，未动代码** |

---

## 1. 结论先行

现有 `POST /api/conversations/chat` **不能直接提供给核心 D**。不是加个参数能解决，是四条硬阻塞：

| # | 阻塞 | 性质 |
|---|---|---|
| 1 | **强制落 conversation + message** | 结构冲突，必须新增链路 |
| 2 | **入参是单条 `content`**，D 要 OpenAI 式 `messages[]` 全量历史 | 结构冲突 |
| 3 | **只认 JWT Cookie**，D 走 API Key 域、无用户会话 | 结构冲突 |
| 4 | **`agent_trace.conversation_id` NOT NULL** | DDL 阻塞，改一列即可解 |

**结论：核心 E 新增一条独立链路**（`/internal/` 内部端点），**不复制对话模块**——D 文档 §7.2 第 1 条写了“复制核心对话模块一份”，我们改为**复用现有 Service + 独立装配**，理由见 §4.3。

### 1.1 落库口径（本次拍板，与 D 文档相反）

> **会话与消息不落库，调用链路落库。**

| 表 | 外部链路 | 说明 |
|---|---|---|
| `conversation` | ❌ 不写 | 外部调用无会话概念，不创建、不复用 |
| `message` | ❌ 不写 | 无消息持久化，上下文由调用方每次全量传入 |
| `agent_trace` | ✅ **写** | `trace_source='SDK_API'`，token / 耗时 / 错误码 / 状态全落 |

⚠️ **这条与 D 文档 §7.2 第 11 条「`agent_trace` 不落库」冲突，需 D 更新文档。** D 的判定依据是“`conversation_id` / `user_id` 双 NOT NULL 物理上插不进去”——我们把它改成可空，前提消失。连带 §7.2 第 16 条「本链路 traceId 在核心 E 侧查不到、`/api/v1/traces/{traceId}` 返 40400 属预期行为」也**不再成立**，改为“可查到”。

**保留落库的三条理由**：

1. **成本可算**。外部调用按 Key 计费在二期，没有 `agent_trace` 的 token 数据就只能靠 D 的 `api_call_log`，而 D 的 `/stream` 是纯透传（§10.3 缺口 2 自认“`/stream` 的 token 不落库”）——两边都没有，计费数据缺失。
2. **排障同源**。`plugin_invocation` / `workflow_run` / `retrieve_trace` 三张队友表都以 `trace_id` 关联，E 不落 `agent_trace` 就出现“三张子表有记录、父表查不到”的断链。
3. **`trace_source` 枚举已预留 `SDK_API`**（`V1.4__core_e_conversation.sql` 第 216 行 CHECK 约束），当初就是为这条链路留的，不用加新枚举值。

### 1.2 不做什么

- ❌ **不复制对话模块**。两份代码必然漂移，D 自己也担心（§7.4 专门写了维护约定）。
- ❌ **不做同步 `/run`**。D 侧聚合（§7.2 第 10 条已定），E 只出流。
- ❌ **不做会话历史**。外部每次 `messages[]` 全量传入，E 不拼历史、不查库。
- ❌ **不收恒定值字段**。`isPreview` / `stream` 只有唯一合法值，不进 DTO（§5.5）。
- ❌ **不改前端契约**。`/api/conversations/chat` 一行不动。

---

## 2. 与 D 文档的契约冲突（9 处）

先说一个**认知错位**，不澄清后续全错：

> D 的 §1.3 术语表把“上游”定义为「Python 侧的 Agent 运行服务（核心 E 链路上的 AI Service）」，§2.3 写「核心 E / Python AI 服务」，§7.1 写 `POST http://{core-e-host}:{port}`。
>
> **实际：核心 E 是我们，在 `minicoze-server` 进程内的 `conversation` 包；Python 只是执行器，不产出对外帧。**
>
> 而 D 自己的包路径是 `com.minicoze.server.openapi`——**和我们同一个进程**。所以这条“HTTP 调用”是进程内绕一圈，`{core-e-host}:{port}` 就是它自己。需要 D 明确：接受这一次 HTTP 自调用（简单、保留未来拆服务可能），还是改用 Bean 注入（省一跳，但要重写它已完成的 WebClient 代码）。

### 2.1 帧格式：D 文档与实际差 6 处

D 的 §7.3 写「与核心 E 对前端的 SSE 完全一致」，但示例给的是**裸业务对象**。我们实际发的是**带信封的**：

| 项 | 我们实际发（前端在用） | D 文档以为 | 结论 |
|---|---|---|---|
| 信封 | `{code,message,data:{type,data}}` | 无信封，裸对象 | 🔴 **D 必改**（已拍板：D 适配我们） |
| `token` 字段 | `text` | `delta` | D 改读 `text` |
| `reasoning` 标记 | 有（推理模型思维链） | 未提及 | D 需透传，SDK 可选忽略 |
| `start` 字段 | `conversationId/userMessageId/assistantMessageId/assistantSeq/traceId` | `traceId/messageId/seq/status` | 见 §5.2 |
| `reference` | `chunkId/documentName/score` | `index/docName/chunkId/score/snippet` | D 改读我们的字段名 |
| `error` | `{code,message}` 在 `SseEventVO` 顶层 + `data:null` | `{code,message,traceId}` 在 data 里 | 需统一，见 §5.4 |

⚠️ **D 的 SDK 已发布、SseReader 已实现**，改这 6 处要重走一次评审。这是“让 D 适配信封”的确定代价，需在群里正式宣布帧冻结日（D §7.4 建议过，采纳）。

**为什么不改前端契约**：`text` + 信封是 `docs/api.md` §6.3 的定稿契约，王凝/李想的页面在用。改它 = 前端 + 后端 + 文档三处联动，风险远大于 D 改一个 reader。

### 2.2 入参：D 的 `messages[]` 如何映射

我们的 `AgentRuntimeContext.messages` 是 `List<AgentMessage(role, content, name)>`，role 需大写（`USER/ASSISTANT/SYSTEM/TOOL`）。映射规则：

| D 传入 role | E 侧处理 |
|---|---|
| `user` | → `USER`，进 messages |
| `assistant` | → `ASSISTANT`，进 messages |
| `system` | 🔴 **不进 messages，合并进 `systemPrompt`**（见下） |
| `tool` | → 不支持，返回 40000 |

**`system` 为什么必须合并而非透传**：`AgentRuntimeContext.AgentConfig.systemPrompt` 来自核心 A 的 Agent 版本配置，Python `_build_messages()` 会把它作为**第一条** system 消息。若把外部 `system` 也放进 `messages`，最终发给模型的是**两条 system 消息**，部分 OpenAI 兼容端点直接 400（且报错信息含糊）。

合并规则：`最终 systemPrompt = Agent 配置的 systemPrompt + "\n\n" + 外部传入的 system 内容`。Agent 配置为优先（它是产品定义的行为约束），外部内容追加（它是调用方补充）。**D 文档 §2.1 说“由 D 侧合并”、§7.1 说“原样透传”，自相矛盾**——本次定在 E 侧合并。

### 2.3 `variables` 无入参

D 的请求体没有 `variables`，但 `AgentRuntimeContext` 有这个字段（供 `{{变量名}}` 模板替换）。外部链路传 `Map.of()` 空表。若将来要支持，需 D 加字段。

### 2.3.1 请求体的 `isPreview` / `stream`：E 侧不接收

两者在 D 文档里都只有唯一合法值（`isPreview` 恒 `false`、`stream` 恒 `true`），属**常量而非参数**。E 侧 DTO 不声明这两个字段，`find(agentId, false)` 硬编码。D 继续传也不会报错（Jackson 默认忽略未知字段），详见 §5.5。

### 2.4 幂等与 `40901`

D 每次生成新的 `X-Trace-Id`（§7.2 第 13 条），正常不会撞。但**外部链路落 `agent_trace` 后**，`trace_id` 是主键，撞了会抛 40901。D 文档说 40901 原样透传，一致。

⚠️ 但 D 的 `openapi` 幂等走 `Idempotency-Key`（命中去重返 **200**、不产 40901），与本链路的 40901 是两回事，不要混。

---

## 3. 数据库改动

只改一列。追加 Flyway 脚本 `V1.4.1__agent_trace_allow_null_conversation.sql`（核心 E 的版本前缀是 `V1.4.x`）。

```sql
-- agent_trace.conversation_id 改可空：外部 API/SDK 链路无会话概念
-- 前提：该列原为 NOT NULL，导致核心 D 无法写入 agent_trace，
--       只能依赖自己的 api_call_log。改可空后 E 侧统一留痕。
ALTER TABLE agent_trace ALTER COLUMN conversation_id DROP NOT NULL;

-- 外部链路筛选索引（区分 WEB_UI / SDK_API 两类来源的用量统计）
CREATE INDEX IF NOT EXISTS idx_trace_source_time
    ON agent_trace (trace_source, created_at DESC);
```

**安全性**：

- `agent_trace` 无 `ck_agent_trace_conversation` 之类的 CHECK 约束，改列不触发约束重建；
- 主链路 `WEB_UI` 语义不变——它永远写非空 `conversationId`，`ChatServiceImpl.prepare()` 一行不改；
- 索引 `idx_trace_user_time` 不涉及 `conversation_id`，不受影响；
- `out-of-order: true` 已开（`application.yml` 第 61 行），`V1.4.1` 晚于 `V1.6.1` 创建也能补跑。

**`user_id` 保持 NOT NULL**：外部链路必须拿到 `userId`，来源是 D 的 `X-User-Id` 头（从 `api_key.user_id` 反查，不信任请求体）。**该头是必填，缺失直接 40000 拒绝**，不能用哨兵值兜底——否则 `user_id` 列会出现脏数据，且 D 的 `/usage` 按用户统计会串号。

---

## 4. 代码改动清单

全部落在 `conversation` 模块，**不碰 `openapi/`、`plugin/`、`workflow/`、`knowledge/`**。

### 4.1 新增文件

| 文件 | 职责 |
|---|---|
| `conversation/dto/ApiChatRequestDTO.java` | 外部入参：`agentId` / `messages[]`（**刻意不含 `isPreview` / `stream`**，见 §5.5） |
| `conversation/dto/ApiChatMessageDTO.java` | 单条消息：`role` / `content` |
| `conversation/service/ApiChatService.java` | 外部链路能力接口：`begin` / `finish` / `fail` |
| `conversation/service/impl/ApiChatServiceImpl.java` | 只落 `agent_trace`，不碰 conversation / message |
| `conversation/service/ApiChatPrepare.java` | record，打包 traceId / agentId / userId / agentInfo / systemPrompt |
| `conversation/controller/InternalApiChatController.java` | `POST /internal/agent/sdk-stream` |

### 4.2 复用（零改动）

| 组件 | 用法 |
|---|---|
| `AgentConfigService` | `build()` / `buildContext()` 原样调用，只传空 history |
| `PythonAgentClientService` | `run()` 原样调用 |
| `SseEventPublisher` | 7 类帧原样发，**不新增帧转换类**（已拍板让 D 适配信封） |
| `TraceService` | `initRunning()` / `finish()` 原样调用 |
| `InternalAuthFilter` + `JwtAuthenticationFilter.authenticateInternal()` | 走 `X-Service-Token`，路径前缀 `/internal/` 天然命中 |
| `TraceIdFilter` | 沿用合法的 `X-Trace-Id` |

### 4.3 为什么不复制模块

D 建议“复制对话模块一份”，我否掉。对比：

| | 复制模块 | **复用 + 独立装配（本方案）** |
|---|---|---|
| 代码量 | ~6 个类全量复制 | 4 个新类，其余复用 |
| 帧一致性 | 两份代码，改一处漏一处 | **物理上同一份 `SseEventPublisher`，不可能漂移** |
| 核心 A/B/C/F 装配 | 复制后 `AgentConfigService` 有两份，工具元数据并行逻辑要同步维护 | 一份 |
| 风险 | D §7.4 自己写了“漂移风险”，要约定冻结日 | 只剩入参和落库差异，可控 |

差异只在三处：**入参形态**、**落库范围**、**userId 来源**。这三处用一个新 Service 隔离即可，不动主链路一个字节。对比 `ChatServiceImpl.prepare()`（三表事务 + seq 分配 + 会话归属校验）与外部链路的 `begin()`（单表插入）——本来就不是一回事，硬塞进一个方法反而要加一堆 `if (isExternal)`。

### 4.4 `ApiChatServiceImpl.begin()` 要点

```
单事务（REQUIRES_NEW）：
  ① 校验 agentId / messages 非空
  ② agentInfo = agentInfoProvider.find(agentId, false)   ← 强制正式版
     抛 40400 Agent 不存在 / 40903 未发布
  ③ config = agentConfigService.build(agentInfo, AgentMetaBundle.empty())
  ④ 插 agent_trace：
       trace_id        = 入站 traceId
       conversation_id = null          ← 本方案唯一的结构性差异
       agent_id        = 入参
       user_id         = X-User-Id     ← 必填
       trace_source    = 'SDK_API'     ← 枚举已预留
       status          = 'RUNNING'
       input_text      = 最后一条 user 消息（截断 4000）
       model_id/name   = config 里的值
  ⑤ 撞主键 → 40901
```

**不分配 seq、不插 message、不插 conversation**——这是与 `prepare()` 的核心差别。

⚠️ `AgentInfoProvider.find(agentId, false)` 的第二个参数**硬编码 `false`**，不从入参取——外部链路强制正式版本，`isPreview` 压根不进 DTO（理由见 §5.5）。

### 4.5 流式收尾（必须做对）

现有 `ChatController` 只靠 `DONE` 帧和异常分支收尾，**没有注册 `onCompletion` / `onError` / `onTimeout`**。外部链路客户断开是常态（SDK 超时、进程被杀），若不注册，`agent_trace` 会永久停在 `RUNNING`——D 的 `/usage` 统计和 E 的链路列表都会出现“僵尸链路”。

新链路必须：

```
SseEmitter emitter = new SseEmitter(300_000L);
AtomicBoolean closed = new AtomicBoolean(false);
// 🔴 三个回调必须在 traceExecutor.execute 之前注册
emitter.onCompletion(() -> cleanup(...));
emitter.onError(ex -> cleanup(...));
emitter.onTimeout(() -> cleanup(...));
```

`cleanup` 用 CAS 保证只跑一次，内部调 `traceService.finish(..., FAILED/ABORTED, ...)`。这条纪律主链路缺失，建议一并补（属独立缺陷，见 §8）。

---

## 5. 帧契约（最终版，对外冻结）

外部链路与主链路**同一套帧**，仅 3 个字段值恒为占位。

### 5.1 帧序列

```
start → (reasoning 的 token)* → token* → tool_call → tool_result → reference → done
```

### 5.2 `start`（与主链路唯一差异）

```json
{
  "code": 0, "message": "ok",
  "data": {"type": "start", "data": {
    "conversationId": null,
    "userMessageId": null,
    "assistantMessageId": null,
    "assistantSeq": 0,
    "traceId": "a1b2...f90"
  }}
}
```

🔴 **三个 id 恒为 `null`、`assistantSeq` 恒为 `0`**。回应 D 文档 §7.2 第 18 条（`messageId` 从哪来）：

> **不发假 ID。** 不落 `message` 表就没有真实 `messageId`，生成一个“临时雪花”会让 SDK 使用者以为能拿它回查消息，实际查不到——比 null 更糟。D 侧纯透传不受影响，SDK 文档需注明「外部链路的 `messageId` 恒为 null，不可用于回溯」。

### 5.3 其余帧

| 帧 | 字段（与主链路一致） |
|---|---|
| `token` | `text`；推理模型的思维链额外带 `reasoning: true` |
| `tool_call` | `toolCallId` / `toolName` / `arguments` |
| `tool_result` | `toolCallId` / `toolName` / `status` / `output` / `error` / `durationMs` |
| `reference` | `chunkId` / `documentName` / `score` |
| `done` | `model` / `modelId` / `tokenUsage` / `durationMs` / `ttftMs` / `promptTokens` / `completionTokens` / `totalTokens` / `reasoningTokens` / `llmCallCount` / `toolCallCount` / `referenceCount` / `finishReason` / `degraded` |

⚠️ **`done` 帧不带 `messageId` / `traceId`**（D 文档 §7.3 示例里有）。`traceId` 由 SDK 从 `start` 帧或响应头 `X-Trace-Id` 取，不从 `done` 取。

### 5.4 `error` 帧

```json
{"code": 50201, "message": "Agent 服务不可用", "data": {"type": "error", "data": null}}
```

`code` 在**信封顶层**。D 的 reader 要从 `code` 而非 `data.code` 取。

### 5.5 请求体只留两个字段

**`isPreview` 与 `stream` 都不进 E 的 DTO。** 两者是同一类问题——**只取固定值的字段**。

| 字段 | D 文档的取值 | 为什么不收 |
|---|---|---|
| `isPreview` | 恒 `false`（§7.1：“核心 D 不传 `true`，外部调用方不应使用草稿配置”） | 既然只有一个合法值，它就不是参数，是**常量**。收一个恒为 false 的布尔值等于给“外部调用方传 true 怎么办”留一道要写分支处理的口子 |
| `stream` | 恒 `true`（§7.1：“同步 `/run` 由核心 D 侧聚合，核心 E 不必提供同步接口”） | 接口就是流式的，端点名 `sdk-stream` 已经表达。收一个恒为 true 的布尔值，将来传 false 是返回 40000 还是静默当 true？两种都是坏设计 |

最终 DTO：

```java
public record ApiChatRequestDTO(
        @NotNull Long agentId,
        @NotEmpty @Valid List<ApiChatMessageDTO> messages) {
}
```

`AgentInfoProvider.find(agentId, false)` 的 `false` 在 Service 里硬编码。

#### 为什么删了不会导致 400

Spring Boot 默认 `FAIL_ON_UNKNOWN_PROPERTIES = false`，本项目 `JacksonConfig` 只注册了 `serializerByType`（Long→String），**没有覆盖反序列化默认值**，`application.yml` 也没有 `spring.jackson.deserialization` 配置。

所以：**D 继续传 `isPreview` / `stream`，E 不声明这两个字段，请求照常解析成功，多余字段被静默忽略。** 不需要 D 同步改代码、不需要协调发版窗口。D 什么时候清理它的请求体都行。

⚠️ 反过来说：**这是单向兼容，不能反着用**。将来若 E 要新增请求体字段，D 侧也必须容忍未知字段（D 用 Jackson，默认同样关闭 `FAIL_ON_UNKNOWN_PROPERTIES`，没问题；但若换成 Gson 需显式处理）。

#### 与主链路的边界

主链路的 `ChatRequestDTO.isPreview` **保留不动**。

它不是常量：前端“预览/试聊”是真实功能，`isPreview=true` 时会走草稿版本配置、且 `conversation.is_preview=TRUE` 让会话不出现在列表里（`ConversationMapper` 的列表 SQL 带 `AND is_preview = FALSE`）。这与外部链路的“强制正式版”是两个语义，**不要因为这次改动顺手把主链路的 `isPreview` 也删了**。

---

## 6. 鉴权与安全

**不接受 D 文档 §7.2 第 8 条的“接口开放、不走 JWT 拦截器、只靠内网隔离”。**

理由：`X-User-Id` 是 D 从 `api_key` 反查后放进来的**可伪造头**。若接口本身无鉴权，任何能打到内网的人构造一个请求 + 任意 `X-User-Id`，就能以别人的身份消耗 token、在别人名下写 `agent_trace`。内网隔离是唯一防线，太薄。

**本方案**：

```
POST /api/internal/agent/sdk-stream
Header: X-Service-Token: <AGENT_INTERNAL_TOKEN>    ← 必填，错/缺 401
        X-Trace-Id:     <32 位小写 hex>             ← D 生成
        X-User-Id:      <api_key.user_id>           ← 必填
        Accept:         text/event-stream
```

- 路径前缀 `/internal/` → 命中 `InternalAuthFilter`（常量时间比对 `X-Service-Token`）；
- 同时 `JwtAuthenticationFilter.authenticateInternal()` 会建立 `ROLE_INTERNAL_SERVICE` 身份，通过 `anyRequest().authenticated()`；
- 与 Python 回调 Java 的 `/internal/knowledge/retrieve` 完全同一套机制，无新增配置；
- `X-Api-Key-Id` 仅作日志标记，不参与鉴权（与 D 文档一致）。

**D 侧需要一个配置项**：`AGENT_INTERNAL_TOKEN`。这与 Python 用的是同一个令牌，运维层面零新增密钥。

> 若 D 坚持不复用内部令牌，退路是给它单独签发一个 `/internal/` 白名单令牌——但那是新增一套鉴权，不建议。

### 6.1 越权校验：靠 `AgentInfo.createdBy` 实现（2026-10-27 修订）

D 文档 v1.7 要求 `X-User-Id` 用于“比对 Agent 归属、不匹配返 40300”。**原先做不到**，因为 `AgentInfo` record 的 12 个字段里没有 owner/userId，`agent` 表也不在我们的 Flyway 里（核心 A 的脚本）。

**现决定：`AgentInfo` 增加第 13 个字段 `createdBy`（`Long`，对应 `agent.created_by`）**，落地归属校验。

```java
public record AgentInfo(
        Long versionId,
        String systemPrompt,
        Long modelConfigId,
        String modelProvider,
        String modelName,
        Double temperature,
        Double topP,
        Integer maxTokens,
        Integer historyTurns,
        List<Long> workflows,
        List<Long> kbs,
        List<Long> plugins,
        Long createdBy) {          // ← 新增，放末尾
}
```

**E 侧校验逻辑**（落在外部链路的 `begin()`，主链路不动）：

```java
Long createdBy = info.createdBy();
if (createdBy != null && !createdBy.equals(userId)) {
    throw new BusinessException(ErrorCode.FORBIDDEN);   // 40300
}
```

**三条关键取舍**：

| 项 | 决定 | 原因 |
|---|---|---|
| `createdBy == null` | **放行**，不校验 | 真实环境不会有 null（`agent.created_by` 建表就有、创建时写当前用户），但仍要判——本地 dev 通道没有 Agent 表，契约上不能假设 A 一定读得到。**宁可漏判也不能误杀** |
| 字段位置 | **放末尾** | record 按位置传参。这次实测：插中间会因类型不兼容直接编译失败（能被拦住）。但**将来若有同类型字段**（比如再加一个 `Long ownerId`）位置换了编译器就查不出来，值会静默串位。放末尾是没有歧义的约定 |
| 主链路是否校验 | **不校验** | `WEB_UI` 用户操作的是自己的 Agent，前端已隔离，加校验只是多一次查库比对、不增安全性 |

**还给 D 的收益**：`X-User-Id` 从“只是落库字段”变成**真正参与鉴权**，D 文档 v1.7 那条要求可以闭合了。头必须保留（不再有“可再次撤销”的余地）。

### 6.2 数据来源：`agent.created_by` 本来就有（2026-10-27 核实）

⚠️ **本节是对 §6.1 早期判断的订正**。第一版写“`agent` 表不在我们的 Flyway 里，可能需核心 A 加列”，经与核心 A 核实**不成立**：

| 项 | 实际情况 |
|---|---|
| `agent.created_by` 列 | ✅ **本来就有**，无需新增，无需动 Flyway |
| 创建 Agent 时是否写入 | ✅ **会写入当前用户**，新数据不会为空 |
| 因此谁要改代码 | **只有核心 A 的 `AgentInfoProvider.find()` 要把这个值读出来塞进 DTO**（因为它现在不返回该字段） |

所以原先列的“三件事”收缩成**一件**：

| # | 事项 | 谁做 | 状态 |
|---|---|---|---|
| ~~1~~ | ~~`agent` 表加 `created_by` 列~~ | — | ✅ 本来就有，**不用做** |
| ~~3~~ | ~~创建 Agent 时写入当前用户~~ | — | ✅ 已有逻辑，**不用做** |
| **2** | `AgentInfoProvider.find()` 填充 `createdBy` | 核心 A | 🟡 **唯一待办** |

⚠️ **E 侧仍要判 null**：虽然真实环境有值，但本地 dev 通道（`DevLlmConfig`）没有 Agent 表、填的是 `null`。契约上不能假设上游一定给值，否则本地联调和任何 A 侧异常都会变成“所有 Agent 不可用”。

⚠️ **本期 E 侧只声明契约、不改校验代码**：外部链路（§4 的 `begin()`）尚未开工，`createdBy` 字段先备好，等链路落地时直接用。主链路一个字节不动。

---

## 7. 需他方确认的阻塞项

| # | 事项 | 对方 | 阻塞级别 | E 侧建议 |
|---|---|---|---|---|
| Q1 | `agent_trace.conversation_id` 改可空 | 核心 E 自己 | — | 已定，走 `V1.4.1` |
| ~~Q2~~ | ~~`retrieve_trace.conversation_id` 是否 NOT NULL~~ | ~~核心 B（林陆川）~~ | ✅ **已解决** | 2026-10-26 确认**可为空**，见 §7.1 |
| Q3 | ~~`AgentInfo` 无归属用户，越权校验做不了~~ | ~~核心 A（甘家源）~~ | ✅ **已解决** | 2026-10-27：`AgentInfo` 加 `createdBy`，见 §6.1。**`agent.created_by` 本来就有且创建时写当前用户**（§6.2），A 只需在 `find()` 里读出来 |
| Q4 | `40903`（Agent 未发布）、`40401`（模型配置不可用）不在 D 码表 | 核心 D | 🟡 中 | D 补登记，否则按“未知码→50000”兜底，语义丢失 |
| Q5 | 200 帧上限的归属：E 做还是 D 做 | 核心 D | 🟢 低 | E 做（E 产帧，且能同时补主链路） |
| Q6 | D 的帧 reading 改造（6 处）何时完成 | 核心 D | 🔴 阻塞联调 | 建议定帧冻结日，之后走群内 @ |
| Q7 | D 使用 `/internal/` + `AGENT_INTERNAL_TOKEN` 是否接受 | 核心 D | 🔴 阻塞联调 | 强推，理由见 §6 |

### 7.1 Q2 闭环：`conversation_id` 为空的三段链路全部验证通过

核心 B 确认 `retrieve_trace.conversation_id` **可为空**。端到端核对如下：

| 环节 | 行为 | 结论 |
|---|---|---|
| Java `AgentRuntimeContext.conversationId = null` | Jackson 序列化为 `"conversationId": null`（`default-property-inclusion: always`，字段不省略） | ✅ |
| Python `AgentRuntimeContext.model_validate` | `Optional[int] = None`，显式 `null` 与字段缺失**都得到 `None`**（已实测） | ✅ |
| `runtime._run_knowledge_tool` 透传 | `conversation_id=self.context.conversation_id` → `None` | ✅ |
| `KnowledgeClient.retrieve` 组包 | `if conversation_id:` 是**假值判断**，`None` 时**整个键不出现**在 payload 里（不是发 `null`） | ✅ |
| 核心 B 收包 | 字段缺失 → 按可空处理 | ✅ |

**Python 侧不需要改任何代码。** 关键点是 `if conversation_id:` 让空值变成“字段不存在”而不是“字段值为 null”——对端不管是 `@RequestParam(required=false)` 还是 `Long conversationId` 都天然兼容。

⚠️ **唯一的行为损失**：外部链路的知识库检索流水在核心 B 的 `retrieve_trace` 里 `conversation_id` 为空，只能靠 `trace_id` 关联回 `agent_trace`。这**不影响** `reference` 帧产出，也不影响引用溯源（B 侧 `trace_id` 照常写入），只是少了“按会话聚合检索流水”这一个维度——外部链路本就没有会话，属预期。

---

## 8. 顺带暴露的既有缺陷

写这份方案时核对代码发现的问题，与本方案无因果关系，但**外部链路会放大它们**：

| # | 缺陷 | 位置 | 影响 |
|---|---|---|---|
| 1 | **SSE 心跳未实现**。`docs/api.md` §6.3 写“每 15s 发注释帧”，代码里 `grep heartbeat` 零命中 | `ChatController` | 长思考（推理模型 30s+）时 Nginx/网关可能判空闲断连。D 自己注心跳（§7.2 第 9 条），外部链路不受影响，**主链路受影响** |
| 2 | **200 业务帧上限未实现**。`docs/17` 写了 50402，代码零实现 | 同上 | 工具狂调时无保护 |
| 3 | **`onCompletion` / `onError` / `onTimeout` 未注册** | 同上 | 客户端断连 → `agent_trace` 永停 `RUNNING` |
| 4 | `ErrorCode` 注释说内部通道令牌错误复用 40100，但 `InternalAuthFilter` 实际只写 `Result.fail(UNAUTHORIZED)` 不区分 | `InternalAuthFilter` | 排障时看不出是“令牌错”还是“没带令牌” |
| 5 | Python `app/errors.py` 的 `PARAM_INVALID = 40001`，与 Java 侧 `40000` 不一致（Java 的 `40001` 是“用户名已存在”） | `minicoze-ai` | Python 抛参数错→前端显示“用户名已存在”。外部链路更明显 |

第 3 条外部链路必须修（否则僵尸 trace）。第 1/2/3 条建议一并补主链路，属同一次改动。

---

## 9. 给 D 的答复（可直接粘贴）

```text
核心 E 答复（接口路径 + 契约修正）

一、接口路径
  POST http://{minicoze-server}:{port}/api/internal/agent/sdk-stream
  注：核心 E 与你在同一个 minicoze-server 进程内（你的包是 com.minicoze.server.openapi，
      我们在 com.minicoze.server.conversation）。这是进程内 HTTP 自调用，
      好处是保留未来拆服务的可能，代价是多一跳。若你倾向 Bean 直调可再议。

二、鉴权（对你 v1.7 §7.2 第 8 条的修正）
  不接受“接口开放、只靠内网隔离”。请带：
    X-Service-Token: ${AGENT_INTERNAL_TOKEN}   ← 与 Python 同一令牌，运维零新增
    X-Trace-Id:      <你生成的 32 位 hex>
    X-User-Id:       <从 api_key 反查的 userId>  ← 必填
  X-Api-Key-Id 保留，仅作日志标记，不参与鉴权。

三、落库口径（对你 v1.7 §7.2 第 11、16 条的修正）
  改为「会话/消息不落，agent_trace 落」。
  - conversation_id 我们已改可空，前提消失；
  - trace_source 用你预留的 SDK_API；
  - 连带：本链路 traceId 在我们侧【可以查到】，不再是 40400。
    但 /api/traces/{traceId} 是 JWT 域，外部开发者仍拿不到，对你无影响。
  - 知识库检索链路已确认：retrieve_trace.conversation_id 可空，
    我们和核心 B 都验证过了，reference 帧照常产出，你侧不用关心。

四、帧格式（对你 §7.3 的修正 —— 这条要改你的 SseReader）
  我们实际发的是带信封的，不是裸对象：
    { "code": 0, "message": "ok", "data": { "type": "token", "data": { "text": "你" } } }
  逐帧差异：
    1. 全部帧有 {code,message,data} 信封，业务字段在 data.data 里
    2. token 帧字段是 text，不是 delta
    3. 推理模型思维链：token 帧多一个 reasoning:true，SDK 可忽略但要能解析
    4. reference：chunkId / documentName / score（不是 docName，也没有 index/snippet）
    5. tool_result：toolCallId / toolName / status / output / error / durationMs
    6. error 帧：code 在信封顶层，不是 data.code
  为什么不能我们改：text + 信封是 docs/api.md §6.3 已定稿契约，
  前端在跑。建议定一个帧冻结日，之后改帧走群内 @。

五、messageId / seq（答复你 §7.2 第 18 条）
  恒为 null / 0。不落 message 表就没有真 messageId，
  生成临时雪花会让 SDK 用户误以为能回查，比 null 更糟。
  start 帧：conversationId/userMessageId/assistantMessageId 全 null，assistantSeq=0。
  done 帧：不带 messageId、不带 traceId（traceId 从 start 帧或响应头取）。

六、system 消息
  我们在 E 侧合并：最终 systemPrompt = Agent 配置的 prompt + "\n\n" + 你传的 system。
  不放进 messages —— 会让模型收到两条 system，部分端点直接 400。
  你文档 §2.1 说 D 侧合并、§7.1 说原样透传，请统一为「原样传，E 侧合并」。

七、错误码补充
  请在你的码表补两个我们会抛的：
    40903  Agent 尚未发布，不能正式运行
    40401  模型配置不存在或已删除

  ⚠️【口径订正二 2026-10-28】改为**方案 A：状态码取 `ErrorCode.getHttpStatus()` 逐条映射**。
  40903→409、40401→404、429xx→429、5xxxx→500/502/504；`400xx` 与 `440xx` 段仍是 200。
  body 结构不变，**判结果请只读 body 的 code，不要靠 HTTP 状态分流**。
  详见 docs/api.md §0 与 GlobalExceptionHandler。

八、请求体：E 只收 agentId + messages
  isPreview 和 stream 我们都不接收，理由：两者都只有唯一合法值，是常量不是参数。
  - isPreview 恒 false → Agent 版本在 E 侧硬编码取正式版
  - stream    恒 true  → 端点本身就叫 sdk-stream，只出流
  ⚠️ 你不用改代码：我们 Jackson 默认忽略未知字段，你继续传这两个也不报错。
     什么时候清理都行。但反过来说，将来 E 若新增请求体字段，你侧必须能容忍未知字段
     （Jackson 默认就行）。
  另：variables 我们没有入参，内部传空表。

九、其他
  - 不做同步 /run，你侧聚合
  - 心跳你侧注入，我们不注入（避免双份心跳）
```

---

## 10. 实施顺序

Q2 闭环后，**E 侧代码不再被任何外部依赖卡住**，可与 D 侧并行推进。

```
【E 侧 — 现在就能开工】
① V1.4.1 迁移（conversation_id 可空 + trace_source 索引）
      ↓
② ApiChatService + Controller（只落 agent_trace）
      ↓
③ SSE 收尾三回调（含主链路补齐，防僵尸 trace）
      ↓
④ 本地自测：Python 桩 + curl，验证 7 类帧 + agent_trace 落库正确

【D 侧 — 并行】
⑤ 帧 reading 改造（6 处，Q6）
   改完前联调不了，但 E 侧可用 curl 独立验证

【合流】
⑥ 端到端：D 的真实 SseReader + E 的真实链路
⑦ 补 40901 / 40903 / 40401 / 未知 Agent 四组用例
```

**唯一仍需先对齐的是 Q7**（D 是否接受 `/internal/` + `AGENT_INTERNAL_TOKEN`）。若 D 拒绝，E 侧 ②③ 仍可写，只是路径和鉴权方式要换——不影响 Service 层。

**已解除的阻塞**：~~Q2 检索链路~~（核心 B 确认可空）、~~`isPreview` / `stream` 入参争议~~（E 侧不收，D 无需改代码）。

---

## 附：与 `docs/api.md` 的关系

本文只描述**新增的外部链路**。`/api/conversations/chat`（前端链路）契约不变，`docs/api.md` §6/§7 不需修改。

需追加一节描述 `/internal/agent/sdk-stream`，建议放在 §8（内部链路）之后，编号 §9。
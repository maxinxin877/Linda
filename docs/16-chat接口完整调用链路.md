# chat 接口完整调用链路

> 2026-10-23 · 核心 E 朱涛
> 范围：`POST /api/conversations/chat` 从 HTTP 入口到底层模型调用与流式响应回传。

---

## 0. 全景时序

```
浏览器 (fetch + ReadableStream)
  │  POST /api/conversations/chat
  │  Headers: X-Trace-Id, Cookie: access_token
  ▼
[Java] TraceIdFilter            ← 解析/校验 traceId，写入 TraceIdContext + MDC
[Java] JwtAuthenticationFilter  ← Cookie 或 X-Service-Token → SecurityContext
[Java] InternalAuthFilter      ← 仅 /internal/** 生效
  ▼
ChatController.chat()           ← SSE 入口
  │  ① prepare()  【事务1：落库】  conversation / message×2 / agent_trace
  │  ② sendStart()               ← 首个 SSE 帧，conversationId 首次下发
  │  ③ traceExecutor.execute()   ← 异步线程，脱离请求线程
  ▼
ChatServiceImpl.prepare()
  ├─ ConversationService.insert()          或 requireActiveForUpdate()
  ├─ AgentConfigServiceImpl.build()        ← 模型连接信息
  ├─ SeqAllocatorService.nextSeqs(2)       ← 一次分配 user/assistant 两个 seq
  ├─ MessageService.insert(user)           ← role=USER, status=COMPLETED
  ├─ MessageService.insert(assistant)      ← role=ASSISTANT, status=STREAMING（占位）
  └─ TraceService.initRunning()            ← status=RUNNING，trace_id 为主键
  ▼
ChatController.streamTo()  【异步线程 · 无事务】
  ├─ AgentConfigServiceImpl.buildContext()  ← ★上下文组装（见 §3）
  ├─ PythonAgentClientServiceImpl.run()     ← 链路 B：POST /internal/agent/run
  │     └─ 逐行读 NDJSON → switch 事件类型 → SseEventPublisher
  │           ├─ token     → buffer.append(text) → sendToken()
  │           ├─ tool_call → sendToolCall()
  │           ├─ tool_result → sendToolResult()
  │           ├─ reference → sendReference()
  │           ├─ done      → AgentRunSummary.from() → sendDone() → finish()【事务2】
  │           └─ error     → sendError() → fail()【事务2】
  ▼
[Python] router.py  POST /internal/agent/run
  ├─ request.json()  → 失败 → error 帧（不是 HTTP 400）
  ├─ AgentRunRequest.model_validate() → 失败 → error 帧
  └─ StreamingResponse(application/x-ndjson)
        └─ service.py run_agent()
             ├─ _validate()  ← context/messages 非空
             ├─ asyncio.timeout(timeout)  ← 整体超时
             └─ runtime.py AgentRuntime.run()
                  └─ _run()  ← ReAct 循环
                       ├─ _build_messages()      ← system + 历史 + 本轮
                       ├─ _build_tool_definitions() ← 外部工具 + 内置知识库工具
                       └─ while True:
                            ├─ llm.stream_chat()  ← ★真正的模型调用
                            ├─ 无 tool_calls → DONE 收尾
                            └─ 有 tool_calls → 执行工具 → 回灌 → 下一轮
  ▼
[上游] POST {baseUrl}/chat/completions   （DeepSeek / 百炼 / …，OpenAI 兼容 SSE）
```

---

## 1. HTTP 入口与前置过滤器

| 顺序 | 组件 | 文件 | 职责 |
|---|---|---|---|
| 1 | `TraceIdFilter` | `security/TraceIdFilter.java` | 读 `X-Trace-Id`，校验 `^[0-9a-f]{32}$`，缺失/非法则兜底重生成；写入 `TraceIdContext` + MDC |
| 2 | `JwtAuthenticationFilter` | `security/JwtAuthenticationFilter.java` | 两条通道：Cookie/Header 的用户 JWT → principal=userId；`X-Service-Token` → principal=`service:internal` |
| 3 | `InternalAuthFilter` | `security/InternalAuthFilter.java` | **仅 `/internal/**` 生效**，校验 `X-Service-Token`（常量时间比对 `MessageDigest.isEqual`） |

🔴 `InternalAuthFilter` 用 `getServletPath()` 而非 `getRequestURI()` 判路径——后者含 context-path，`startsWith("/internal/")` 永远 false，内部鉴权被整段跳过。

---

## 2. Java 侧：准备阶段（事务①）

### 2.1 `ChatController.chat()`
**`conversation/controller/ChatController.java:85-105`**

```java
@PostMapping("/chat")
public SseEmitter chat(@RequestBody @Valid ChatRequestDTO req,
                       @RequestHeader(value = TraceConstants.HEADER, required = false) String rawTraceId) {
    Long userId = CurrentUserHolder.requireUserId();      // :88 从 SecurityContext 取
    String traceId = TraceIdContext.get();                 // :90
    SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);   // :92 300s，与 Python timeout 对齐

    ChatPrepare prep = chatService.prepare(req, traceId, userId);   // :95 【事务1】
    ssePublisher.sendStart(emitter, ...);                          // :98 首帧
    traceExecutor.execute(() -> streamTo(emitter, prep, req));      // :102 【异步】
    return emitter;
}
```

| 要点 | 说明 |
|---|---|
| 🔴 准备阶段**同步** | 三张表落库完成才能拿到 conversationId 下发 start 帧；放异步里前端会先收到空连接 |
| 🔴 必须注入 `traceExecutor` | 默认线程池不经过 `TaskDecorator`，异步线程会丢 traceId（`ChatController.java:74`） |
| `@Valid` | 触发 Bean Validation，失败由 `GlobalExceptionHandler` 转 40000 |

### 2.2 `ChatServiceImpl.prepare()`
**`conversation/service/impl/ChatServiceImpl.java:70-177`**

`@Transactional(rollbackFor = Exception.class, propagation = REQUIRES_NEW)`（`:71`）

**入参校验**（`:73-78`）
- `content` 空/空白 → `PARAM_INVALID`(40000)
- `agentId` null → `PARAM_INVALID`
- 截断：`content` → 4000 字（`CONTENT_MAX`），标题 → 30 字（`TITLE_MAX`）

**会话分支**（`:85-110`）

| 分支 | 条件 | 行为 |
|---|---|---|
| A. 新建 | `conversationId == null` | `Ids.nextId()` 生成雪花 ID → 插 `conversation`（标题取首句前 30 字，`isPreview` 落库） |
| B. 已有 | `conversationId != null` | `requireActiveForUpdate()` **锁会话行**（`SELECT ... FOR UPDATE`）→ 校验 agentId 一致，不一致抛 40400（不泄露归属） |

🔴 会话必须**先插**：`agent_trace.conversation_id` 是 NOT NULL，顺序不可换。

**Agent 配置装配**（`:113-114`）→ 见 §3.1

**seq 分配**（`:118-120`）
```java
List<Integer> seqs = seqAllocator.nextSeqs(conversationId, 2);  // 一次分配两个
```
🔴 必须一次分配：分两次各自 `SELECT MAX(seq)`，同事务内会拿到同一个值 → 自撞号。

**消息落库**（`:122-145`）
- user 消息：`role=USER`, `status=COMPLETED`, `content` 截断后
- assistant 占位：`role=ASSISTANT`, `content=""`, `status=STREAMING`
  🔴 占位必须**立即落库**——前端中途刷新也能看到气泡

**链路落库**（`:148-173`）
- `agent_trace`：主键 `trace_id`（VARCHAR(32)），`status=RUNNING`，`model_id`/`model_name` 来自 AgentConfig
- 🔴 `DuplicateKeyException` → 40901（trace_id 是主键，天然幂等键，断网重试复用同 traceId 会撞）

**返回** `ChatPrepare`（`:175-176`）——record，携带后续收尾所需的全部 id。

### 2.3 状态机

| 表 | 状态流转 |
|---|---|
| `conversation` | 插入即 ACTIVE（无独立 status 列，三态靠 `deleted_at`：ACTIVE/DELETED/行不存在） |
| `message` | `STREAMING` → `COMPLETED` / `FAILED` / `ABORTED` |
| `agent_trace` | `RUNNING` → `SUCCEEDED` / `FAILED` / `ABORTED` / `TIMEOUT` |

终态 UPDATE 一律带 `WHERE status='RUNNING'`（防并发覆盖）。

---

## 3. 上下文组装（★核心）

### 3.1 `AgentConfigServiceImpl.build()` — AgentConfig
**`conversation/service/impl/AgentConfigServiceImpl.java:51-82`**

产出 `AgentRuntimeContext.AgentConfig` 10 个字段：

| 字段 | 来源 | 当前值 |
|---|---|---|
| `agentId` | 入参 | ✓ |
| `versionId` | 核心 A | `null`（未接入） |
| `modelId` | `resolved.modelConfigId()` | = `model_config.id` |
| `modelName` / `baseUrl` / `apiKey` | `ModelConnectionProvider.get()` | 基础 D |
| `systemPrompt` | 核心 A | `""`（**未接入**） |
| `temperature` | 核心 A | `0.7` |
| `maxTokens` | 核心 A | `8192`（推理模型思考 token 也占配额） |
| `extra` | `buildExtra()` | `{knowledgeEnabled: false}` |

**`resolveConnection()`（`:107-138`）——三种「拿不到」要分清**：

| 情况 | Provider 行为 | 本类处理 | 用户看到 |
|---|---|---|---|
| 核心 A 未接入 | 无 Bean | `ResolvedModel(null, null)` | 「模型服务地址未配置」 |
| 基础 D 未接入 | 无 Bean | `ResolvedModel(id, null)` | 同上 |
| **模型不可用**（停用/软删） | `get()` 返回 null | **抛 40401** | 「模型配置不存在或已停用」 |

🔴 第三种不能静默降级——混进「还没接」会让人排查找错方向。

### 3.2 `buildContext()` — 完整上下文
**`AgentConfigServiceImpl.java:172-193`**

```java
List<AgentMessage> messages = new ArrayList<>();
if (history != null) messages.addAll(history);          // :179-181 历史
messages.add(new AgentMessage("USER", content, null));  // :182 本轮输入
String traceId = TraceIdContext.get();                  // :185 仅日志兜底
return new AgentRuntimeContext(
    build(agentId, isPreview),      // agentConfig
    messages,                       // messages
    buildTools(agentId),            // tools      ← 当前恒空
    variables == null ? Map.of() : variables,
    conversationId,
    traceId);
```

**历史消息的来源**：`ChatController.historyOf(conversationId, turns, currentTraceId)`

🔴 **轮数由 Agent 版本配置决定**（2026-10-24 改造）：`agent_version.history_turns`（核心 A 的字段）
→ `AgentConfigService.historyTurns(agentId, isPreview)` → `AgentVersionProvider.findHistoryTurns()`。

**「轮」= 一问一答 = 2 条消息**（USER + ASSISTANT）。

```java
int wanted = turns * 2;
// 多查 2 条：给本轮刚落库的 2 条占位留位置
List<MessageEntity> rows = messageService.listRecentByConversation(conversationId, wanted + 2);
// 先排除本轮（traceId 精确相等），再按轮数截断
```

🔴 **两个已修的历史组装缺陷**（改造时发现）：

| 缺陷 | 现象 | 根因 | 修法 |
|---|---|---|---|
| **历史 USER 消息被全过滤** | 模型只看到 assistant 的回答，看不到用户问过什么 | 旧判据 `!"USER".equals(role) \|\| traceId == null`，对 USER 求值 = `false \|\| (traceId == null)`；而每条 USER 消息都带 traceId（prepare 必设）→ 全过滤 | 改成 traceId **精确等于**本轮才排除 |
| **历史顺序是倒的** | 模型看到「先答后问」的对话 | `pageByConversation` 的 SQL 是 `ORDER BY seq DESC`（分页给前端看，最新在前），直接拿去组装上下文 | 新增 `listRecentByConversation`（seq **正序**） |

🔴 **off-by-N**：本轮刚落库的 2 条占位（user + assistant）也占 seq 名额，不多查 2 条的话 limit 会被占满 →
过滤掉本轮后历史不足 → 表现为「配了 1 轮却一条历史都带不上」。所以是「先过滤本轮，再按轮数截断」。

**轮数的边界语义**（`AgentConfigServiceImpl.historyTurns`）：

| `findHistoryTurns` 返回 | 实际轮数 | 说明 |
|---|---|---|
| `null` | 10（默认） | 「字段未配置」≠「不带历史」。核心 A 未接入 / 老行为 NULL 都走这里 |
| `0` | 0 | **合法值**：明确表示「不带历史」 |
| 负数 | 10（默认） | 脏数据，当成未配置（不能当 0，否则多轮能力凭空消失） |
| `> 100` | 100（截断） | 一条脏配置能把整个会话历史塞进 prompt，直接烧掉几万 token |

🔴 默认值取 10 是为了**保持改动前的行为不变**——旧代码硬编码查 20 条消息 = 10 轮。

**工具清单**：`buildTools()`（`:165-170`）当前 `return List.of()`。接入后应从核心 A 的 `agent_plugin_binding` / `agent_workflow_binding` 查绑定，再调核心 F/C 的元数据接口组装。🔴 工作流工具必须带 `refId`（workflow.id）——工具名后缀只是 `code`，核心 C 按 id 查。

**最终报文体**：`AgentRunRequestDTO`（`dto/AgentRunRequestDTO.java`）
```
{ context: {agentConfig, messages[], tools[], variables{}, conversationId, traceId},
  toolCallLimit: null → 默认3, timeoutSeconds: null → 默认300 }
```

---

## 4. Java → Python：链路 B

### 4.1 `PythonAgentClientServiceImpl.run()`
**`conversation/service/impl/PythonAgentClientServiceImpl.java:39-75`**

```java
webClient.post()
    .uri(HttpClientConfig.AI_AGENT_RUN_PATH)   // "/internal/agent/run"
    .contentType(MediaType.APPLICATION_JSON)
    .accept(MediaType.APPLICATION_NDJSON)      // :48 关键
    .bodyValue(request)
    .retrieve()
    .bodyToFlux(String.class)                  // :50 按行切分
    .timeout(timeout)                           // :52
    .doOnNext(line -> dispatch(line, onEvent))  // :53
    .blockLast(timeout);                        // :54 阻塞到流结束
```

🔴 **NDJSON 不是 SSE**：响应是一行一个 JSON，**没有** `event:` / `data:` 前缀。`Content-Type` 必须是 `application/x-ndjson`，写成 `application/json` 会被当整体解析，直接失败。

**异常映射**（`:56-74`）：

| 异常 | 业务码 | 场景 |
|---|---|---|
| `WebClientResponseException` | 50201 | Python 返回非 2xx（4xx 多半是内部令牌不对） |
| `WebClientRequestException` | 50201 | Python 不可达 |
| `RuntimeException`（含超时） | 50401 | 流中断/超时 |

**`dispatch()`（`:78-96`）**：逐行 `readTree` → 取 `type` 与 `data` → `convertValue` 成 `Map` → 回调 `onEvent`。单行解析失败只跳过，不中断。

🔴 `objectMapper` 注入的是 Spring 的 bean，但 `bodyValue` 用的是 WebClient 自带的 codec mapper（**不经过 `JacksonConfig` 的 Long→String 规则**）——所以内部链路的 ID 是数字。

---

## 5. Python 侧：入口与编排

### 5.1 `router.py` — 入口
**`minicoze-ai/app/agent/router.py:38-69`**

| 阶段 | 行号 | 失败处理 |
|---|---|---|
| `request.json()` | :48 | → `_error_stream(40001, "请求体不是合法 JSON")` |
| `AgentRunRequest.model_validate()` | :56 | → `_error_stream(40001, "请求体字段不合法")` |
| 返回 | :69 | `StreamingResponse(media_type="application/x-ndjson", headers={"X-Accel-Buffering": "no"})` |

🔴 **参数错误也走 NDJSON error 帧，不抛 HTTP 400**——Java 是流式消费，抛 400 它只看到「上游返回异常」，拿不到原因。

`_event_stream()`（`:72-91`）逐帧 `yield event.to_line() + "\n"`，🔴 **每帧必须带 `\n`**，漏了 Java 的 `readLine()` 会一直等，表现为「卡住」。

### 5.2 `service.py` — 门面
**`minicoze-ai/app/agent/service.py:41-79`**

- `_validate()`（`:82-95`）：`context` 空 / `messages` 空 → `AgentError(40001)`
  🔴 抛 `AgentError` 而非 `ValueError`——要区分「参数问题(40001)」与「内部故障(50000)」
- `asyncio.timeout(timeout)`（`:70`）包住**整个生成器**
  🔴 不能逐帧 `wait_for`——每次都重置计时，总耗时变成「帧数 × timeout」，等于没超时
- `TimeoutError` → error 帧 `AGENT_TIMEOUT`(50401)（`:73-79`）

### 5.3 `runtime.py` — 上下文组装（★）

**`_build_messages()`（`:220-241`）** —— 拼 OpenAI 格式 messages

```python
system_prompt = self._render_variables(self.config.system_prompt or "")
if system_prompt.strip():
    messages.append({"role": "system", "content": system_prompt})   # :229
for msg in self.context.messages:
    content = self._render_variables(msg.content or "")
    if not content and msg.role != "ASSISTANT":
        continue                                                    # :235 丢弃空消息（省 token）
    entry = {"role": self._normalize_role(msg.role), "content": content}
    if msg.name: entry["name"] = msg.name
    messages.append(entry)
```

| 环节 | 说明 |
|---|---|
| **系统提示词** | 来自 `agent_config.system_prompt`，**当前恒为 `""`**（核心 A 未接入）→ 所以实际不会产生 system 消息 |
| **变量替换** | `_render_variables()`（`:243-252`）把 `{{变量名}}` 替换成 `variables` 里的值 |
| 🔴 未命中占位符 | **原样保留**——替换成空串会让 prompt 出现空洞，模型可能把 `{{current_time}}` 当字面量 |
| **角色归一** | `_normalize_role()`（`:252-272`）`USER`→`user` 等，大写会被百炼拒（400） |
| **消息顺序** | system → 历史 → 本轮输入（历史在 `context.messages` 里已按时间正序） |

**`_build_tool_definitions()`（`:280-324`）** —— 两类来源

1. **Java 传入的外部工具**（`:292-302`）：原样转 OpenAI 格式
   ```json
   {"type":"function","function":{"name":..., "description":..., "parameters":{...}}}
   ```
   `parameters` 缺省填 `{"type":"object","properties":{}}`
2. **内置知识库工具**（`:304-322`）：仅当 `_knowledge_enabled()` 为真才加，名字 `knowledge_search`，参数 `query`(必填) / `topK`

🔴 **知识库工具按需暴露**：没绑知识库时不给模型这个工具——每次检索都是一次花钱的向量库调用 + 一轮模型往返。

`_knowledge_enabled()`（`:326-337`）：优先看 `extra.kbIds` 非空，否则看 `extra.knowledgeEnabled`。

### 5.4 `runtime.py` — ReAct 循环（`:127-216`）

```python
messages = self._build_messages()            # :128
tools = self._build_tool_definitions()       # :129
tool_specs = self._tool_specs()              # :130 按名索引
round_index = 0
while True:
    round_index += 1
    allow_tools = tools if round_index <= self.tool_call_limit else []   # :136 触顶则不带 tools
    degraded = round_index > self.tool_call_limit
    self._llm_call_count += 1                # :146 进循环时加一（不是按 delta 加）
    async for delta in self.llm.stream_chat(messages, model, tools=allow_tools or None,
                                            temperature, max_tokens):
        ...  # :155-175 见下
    if degraded or not tool_calls:            # :183
        yield DONE; return
    messages.append(self._assistant_tool_call_message(tool_calls, assistant_text))  # :203
    for call in tool_calls:
        async for event in self._execute_tool(call, tool_specs, call_id):
            yield event
        messages.append(self._tool_result_message(call, output))   # :216 回灌
```

🔴 **llmCallCount 在进入循环时 +1**（`:146`）——delta 是流式分片，一次调用几十个，按 delta 计数会让「LLM 调用轮数」变成「分片数」，落库后对不上真实成本。

🔴 **触顶降级**（`:136-137`）：超限那一轮**不带 tools**，逼模型用已有信息直接作答；`finishReason` 用 `tool_limit`（不是模型的 `tool_calls`），`degraded=true`。

### 5.5 流式帧处理（`:155-175`）

| 分支 | 行号 | 行为 |
|---|---|---|
| `delta.content` | :155-159 | 首次出现时记 TTFT（`:156-157`）→ 累加 `assistant_text_parts` → yield `TOKEN{text}` |
| `delta.reasoning` | :160-170 | yield `TOKEN{text, reasoning:True}`——**不累加正文** |
| `delta.tool_calls` | :171-172 | `_merge_tool_calls()` 按 `index` 归并分片 |
| `delta.finish_reason` | :173-174 | 记录结束原因 |
| `delta.usage` | :175 | `_accumulate_usage()` 累加 token |

🔴 **思考过程走同一 `token` 事件 + `reasoning:true` 标记**——7 类事件是冻结契约，不新增第 8 类。Java 侧据此不把思维链累加进 `message.content`。

---

## 6. 模型调用

### 6.1 `LlmClient.stream_chat()`
**`minicoze-ai/app/client/llm.py:143-205`**

**配置校验**（`:164-170`）
- `_ensure_configured()`（`:119-129`）：`base_url` 空 → `LLMNotConfiguredError("模型服务地址未配置…")`；`api_key` 空 → `LLMNotConfiguredError("模型 API Key 未配置…")`
- `model` 空 → `LLMNotConfiguredError("模型标识未配置…")`

**请求体**（`:172-191`）
```python
payload = {
    "model": model,
    "messages": messages,
    "stream": True,
    "stream_options": {"include_usage": True},   # 🔴 否则 done 的 token 计数永远是 0
}
if tools:
    payload["tools"] = tools
    payload["temperature"] = 0.0    # 🔴 工具模式必须 0，否则同输入两次调用参数不同 → 反复调同一工具死循环
else:
    payload["temperature"] = temperature or settings.llm_temperature
if max_tokens is not None: payload["max_tokens"] = max_tokens
```

**请求**（`:193-205`）：`POST {base_url}/chat/completions`，`Authorization: Bearer {api_key}`

🔴 `LlmClient` **刻意不继承 `TraceAsyncClient`**——厂商不认识 `X-Trace-Id`，更不能带 `X-Service-Token`（那是给 Java 内部通道的，发给外部厂商等于泄露凭据）。

### 6.2 `_parse_sse()` —— SSE 解析
**`llm.py:206-245`**

- 逐行读，`data:` 前缀才处理，`[DONE]` 结束
- 🔴 **单行解析失败必须跳过**（`:218-221`）——厂商偶尔插空行或 `: keep-alive` 注释行，一行脏行不该让整条流失败
- 🔴 **必须保留 `index`**（`_extract_tool_calls`，`:247-270`）——流式下同一次调用的 id/name/arguments 分多帧到达，没有 index 无法判断分片归属，会拼出乱七八糟的参数
- 读取 `delta.content` / `delta.reasoning_content` / `delta.tool_calls` / `finish_reason` / `usage`

---

## 7. 工具执行

### 7.1 `_execute_tool()`
**`runtime.py:341-376`**

```python
tool_name = call.name or ""
arguments = call.parsed_arguments()      # :346
yield TOOL_CALL {toolCallId, toolName, arguments}   # :348
started = time.monotonic()
try:
    if tool_name == KNOWLEDGE_TOOL_NAME:
        output, references = await self._run_knowledge_tool(arguments)   # :357
        self._reference_count += len(references)
    else:
        output = await self._run_external_tool(tool_name, arguments, tool_specs, call_id)  # :360
except Exception as exc:
    yield TOOL_RESULT {status:"FAILED", output:None, error:str(exc), durationMs}  # :365-372
    return
yield TOOL_RESULT {status:"SUCCESS", output, error:None, durationMs}   # :367
for reference in references: yield REFERENCE reference
```

🔴 **工具失败不中断整轮**（`:362`）——异常被捕获成 FAILED 的 tool_result，模型看到失败信息可以自己换策略。

🔴 **顺序：先 tool_result 再 reference**（`:365-376`）——前端靠这个顺序把「引用」挂在刚结束的那次工具调用下。

### 7.2 参数解析与校验

**`ToolCallDelta.parsed_arguments()`（`llm.py:64-78`）**
```python
if not self.arguments or not self.arguments.strip(): return {}
try: parsed = json.loads(self.arguments)
except (ValueError, TypeError):
    logger.warning("[llm] 工具参数 JSON 解析失败，降级为空参数")
    return {}                                    # 🔴 降级不抛
return parsed if isinstance(parsed, dict) else {}
```
🔴 **解析失败必须降级成空 dict，不能抛**——模型偶尔输出截断的 JSON（流被中断、max_tokens 截断），此时把参数当空交给执行器，由执行器报「参数无效」，比整个对话崩掉好。

### 7.3 三类工具的分流

| 类型 | 判据 | 执行器 | 请求 | 响应取字段 |
|---|---|---|---|---|
| **知识库** | `tool_name == "knowledge_search"` | `knowledge/service.py` → `client/knowledge.py` | `POST /api/knowledge/retrieve` body `{query, kbIds?/agentId?, topK?, conversationId?}` | `data.hits` |
| **工作流** | `tool_name.startswith("__workflow__")` | `client/tool.py:WorkflowClient` | `POST /api/workflows/run` body `{agentId, workflowId, toolCallId, inputParams, messageId?}` | `data.result` |
| **插件** | 其余 | `client/tool.py:PluginClient` | `POST /api/tools/{pluginId}/{toolCode}/invoke` body `{agentId, toolCallId, args}` | `data.data` |

**工作流 ID 的来源**（`runtime.py:470-496`）：唯一来源是 Java 传入的 `refId`（= `workflow.id`）。🔴 工具名后缀只是 `workflow.code`——不是 id，核心 C 按 id 查。缺失直接报错，不猜。

**插件 ID 的来源**：同样只有 `refId`（= `plugin.id`）。2026-10-25 核心 F 把 invoke 路径改成两级 `/tools/{pluginId}/{toolCode}/invoke`，`pluginId` 是雪花主键无法从工具名（只含 `plugin.code`/`tool.code`）推导，只能靠 Java 组装工具时下发。顺带关掉旧接口按裸 `code` 查表的歧义（两个插件各有一个 `echo` 会命中多行）。

**插件/工作流的 ID 类型**：`agentId`/`workflowId`/`messageId` 是 BIGINT，用**数值**下发（内部链路不过浏览器，无 JS 精度问题）。

**信封校验**（`tool.py:117-145`）：`code` 键不存在 → 抛「契约破坏」；`code != 0` → 抛业务失败。
🔴 缺 `code` 必须抛——放行则 `data` 恒 None → **工具结果 100% 静默丢失**，模型收到空对象却看不到 error。

**知识库降级**（`knowledge/service.py:42-50`）：检索失败**不抛**，返回 `{chunks: [], available: False}`——知识库是锦上添花，检索不到不该让整个对话失败。

---

## 8. 流式响应回传

### 8.1 Java 侧事件分发
**`ChatController.streamTo()`（`:128-164`）**

```java
switch (event.type()) {
    case TOKEN -> {                               // :130
        String text = str(event.data(), "text");
        boolean reasoning = isReasoning(event.data());
        if (!reasoning) buffer.append(text);      // :139-141 思维链不累加
        ssePublisher.sendToken(emitter, text, reasoning);
    }
    case TOOL_CALL    -> ssePublisher.sendToolCall(...);     // :144
    case TOOL_RESULT  -> ssePublisher.sendToolResult(...);   // :147
    case REFERENCE    -> ssePublisher.sendReference(...);     // :148
    case DONE -> {                                 // :149
        summary[0] = AgentRunSummary.from(event.data());
        ssePublisher.sendDone(emitter, event.data());
        chatService.finish(prep, buffer.toString(), summary[0]);  // :153 【事务2】
    }
    case ERROR -> {                                // :155
        ssePublisher.sendError(emitter, UPSTREAM_ERROR, ...);
        chatService.fail(prep, buffer.toString(), ...);          // :158 【事务2】
    }
}
```

🔴 **token 内存聚合**（`:110` `StringBuilder buffer`）——绝不逐帧落库，逐 token 写库会把一次流式变成上千次写操作。

🔴 **工具事件只转发不落库**（`:145-147`）——「先落对方表、再推 SSE」由核心 F/C 实现。

### 8.2 SSE 帧格式
**`vo/SseEventVO.java`**
```json
{"code":0,"message":"ok","data":{"type":"token","data":{"text":"你好"}}}
```
⚠️ **两层 `data`**：外层是统一信封，内层才是事件载荷。

### 8.3 终态收尾（事务②）

**`ChatServiceImpl.finish()`（`:180-204`）**
```java
boolean won = messageService.completeAssistant(..., MessageStatus.COMPLETED, ...);
if (!won) { log.info("...已被中断抢先收尾，放弃写终态"); return; }   // :192-195
traceService.finish(prep.traceId(), TraceStatus.SUCCEEDED, ...);
conversationService.touch(prep.conversationId(), prep.traceId());
```
🔴 `completeAssistant` 带 `WHERE status='STREAMING'`，返回 false 说明被中断接口抢先写过——**必须放弃本次写入**，否则用户点停止的结果会被 SUCCEEDED 覆盖。

**`ChatServiceImpl.fail()`（`:207-221`）**：同结构，状态 FAILED。**部分内容也落库**——用户能看到「已经生成到一半」比什么都没有强。

### 8.4 中断分支
**`ChatController.stop()`（`:187-193`）→ `ChatServiceImpl.abort()`（`:223-233`）**
- 🔴 必须带 `traceId`：一个会话可能有多条并发链路，只给 conversationId 无法确定停哪一条
- `traceService.abort(traceId, userId)` 抢链路终态，返回 true 说明中断生效

---

## 9. 三条分支的差异

| 维度 | 普通对话 | 流式（唯一形态） | 工具调用 |
|---|---|---|---|
| 触发条件 | `tool_calls` 为空 | 恒为流式 | 模型返回 `tool_calls` |
| 循环轮数 | 1 轮 | N 轮 ReAct | ≥2 轮 |
| `temperature` | `0.7`（AgentConfig） | 同左 | **强制 0.0** |
| `tools` 传参 | 不传 | 同左 | 传 |
| 事件序列 | start→token*→done | start→token*→done | start→token*→tool_call→tool_result→(reference)→token*→done |
| 落库内容 | 正文 | 正文 | 正文（**不含思维链**） |
| 计数器 | `llmCallCount=1` | 同左 | `llmCallCount=N`，`toolCallCount` 累加 |

**其他分支**：
- **预览态**（`isPreview=true`）：取草稿版配置，绕过「未发布 40903」；会话 `is_preview=true` 不进列表但按 id 可访问
- **触顶降级**：`round > toolCallLimit` → 不带 tools，`finishReason=tool_limit`，`degraded=true`
- **中断**：`abort` 抢终态 → `completeAssistant` 返回 false → 放弃写终态
- **超时**：`asyncio.timeout` → error 帧 50401；Java 侧 `WebClient` 超时 → 50401

---

## 10. 关键数据结构

| 结构 | 位置 | 要点 |
|---|---|---|
| `ChatRequestDTO` | `conversation/dto/ChatRequestDTO.java` | `conversationId`/`agentId` 是 **Long**（BIGINT），`@NotNull` 不用 `@NotBlank` |
| `ChatPrepare` | `conversation/service/ChatPrepare.java` | record，携带 id 集合 |
| `AgentRuntimeContext` | `common/model/AgentRuntimeContext.java` | 跨进程契约 record：`agentConfig, messages[], tools[], variables{}, conversationId, traceId` |
| `AgentTool` | 同上 | `name, description, parameters, refId(Long)` |
| `AgentRunRequestDTO` | `conversation/dto/AgentRunRequestDTO.java` | `context + toolCallLimit + timeoutSeconds` |
| `AgentStreamEvent` | `common/model/AgentStreamEvent.java` | `{type, data}` |
| `AgentRunSummary` | `conversation/service/AgentRunSummary.java` | done 帧提取，**字段名必须与 Python 对齐**，少一个就落 null |
| `LlmDelta` | `app/client/llm.py` | `content / reasoning / tool_calls / finish_reason / usage` |
| `ToolCallDelta` | 同上 | **必须带 `index`** 做分片归并 |

---

## 11. 配置项与环境依赖

### Java 侧
```yaml
# application.yml
server.servlet.context-path: /api          # 🔴 Controller 绝不能再写 /api
minicoze.ai.base-url: ${AI_SERVICE_URL:http://localhost:8000}
minicoze.internal.token: ${AGENT_INTERNAL_TOKEN:}   # 🔴 未配置 = 启动失败
minicoze.security.enabled: ${AUTH_ENABLED:true}
minicoze.jwt.secret: ${JWT_SECRET:...}      # ≥32 字节
minicoze.dev.llm.*: ${DEV_LLM_*}            # 临时通道，队友接入后关掉
```

### Python 侧
```python
# app/core/config.py
java_base_url: "http://minicoze-server:8080"   # 本机直启要改 localhost
java_context_path: "/api"
agent_internal_token: ""                       # 🔴 与 Java 侧同值，空则回调 401
llm_timeout_seconds: 120.0
llm_temperature: 0.7                          # 兜底值
llm_max_tokens: 4096                          # 兜底值
```

### 环境变量
| 变量 | 用途 | 缺失后果 |
|---|---|---|
| `AGENT_INTERNAL_TOKEN` | Java↔Python 服务间令牌 | Java **启动失败**；Python 回调 401 |
| `AI_SERVICE_URL` | Java 找 Python | 50201 |
| `JAVA_BASE_URL` | Python 找 Java | 回调失败 |
| `DEV_LLM_*` | 临时模型通道 | 空连接 → 「模型服务地址未配置」 |
| `JWT_SECRET` | 签发令牌 | ≥32 字节否则启动失败 |

---

## 12. 异常与错误处理汇总

| 位置 | 触发 | 业务码 | 处理 |
|---|---|---|---|
| `GlobalExceptionHandler` | `@Valid` 失败 | 40000 | HTTP 状态随 `ErrorCode` |
| `prepare()` | content/agentId 空 | 40000 | 抛 `BusinessException` |
| `prepare()` | agentId 与会话不符 | 40400 | 不泄露归属 |
| `prepare()` | traceId 重复 | 40901 | `DuplicateKeyException` → 转换 |
| `resolveConnection()` | 模型停用/软删 | 40401 | 抛 `BusinessException` |
| Python `router.py` | JSON 非法/字段不合法 | 40001 | **error 帧**，不抛 HTTP 400 |
| `service.py` | context/messages 空 | 40001 | error 帧 |
| `service.py` | 整体超时 | 50401 | error 帧 |
| `llm.py` | baseUrl/apiKey/modelName 缺 | 50000 | `LLMNotConfiguredError` |
| `llm.py` | 上游非 2xx / 网络错 | 50000 | `LLMError` |
| `runtime.py` | 工具执行异常 | — | FAILED 的 tool_result，**不中断整轮** |
| `tool.py` | 缺 `code` 键 | — | 抛「契约破坏」 |
| `knowledge/service.py` | 检索失败 | — | 降级 `{available: False}` |
| `PythonAgentClientServiceImpl` | Python 非 2xx | 50201 | `BusinessException` |
| 同上 | Python 不可达 | 50201 | `BusinessException` |
| 同上 | 流中断/超时 | 50401 | `BusinessException` |
| `ChatController.streamTo` | `BusinessException` | 原码 | sendError + fail() |
| 同上 | 其他异常 | 50000 | sendError + fail() |

---

## 13. 🔴 易踩的坑清单

1. **`context-path=/api`** → Controller 的 `@RequestMapping` 绝不能再写 `/api`（变 `/api/api/...`）
2. **过滤器判路径用 `getServletPath()`** —— `getRequestURI()` 含 context-path，鉴权被整段跳过
3. **seq 必须一次分配多个** —— 分两次各自 `SELECT MAX` 同事务内自撞号
4. **并发有序靠锁会话行** —— `requireActiveForUpdate`，不能锁 message（`SELECT MAX ... FOR UPDATE` 是聚合，PG 报错）
5. **assistant 占位立即落库** —— 否则前端刷新看不到气泡
6. **`agent_trace` 必须最后插** —— `conversation_id` NOT NULL
7. **三段事务铁律** —— 准备同事务、流式期间无事务、终态同事务
8. **`trace_id` 是主键** —— 天然幂等键，重复即 40901
9. **NDJSON 不是 SSE** —— `Content-Type` 必须是 `application/x-ndjson`
10. **每帧必须带 `\n`** —— 漏了 Java `readLine()` 一直等，表现为「卡住」
11. **参数错误也要走 error 帧** —— 抛 HTTP 400 时 Java 拿不到原因
12. **整体超时用 `asyncio.timeout`** —— 逐帧 `wait_for` 等于没超时
13. **`llmCallCount` 进循环时 +1** —— 按 delta 计数会变成分片数
14. **tool_calls 必须带 `index`** —— 否则分片归并错乱
15. **工具参数 JSON 解析失败降级空 dict** —— 抛异常会让整个对话崩掉
16. **工具模式 temperature 必须 0** —— 否则反复调同一工具死循环
17. **缺 `code` 键必须抛** —— 放行则工具结果 100% 静默丢失
18. **思维链不进正文** —— 否则落库是「思考过程 + 答案」的拼接体
19. **`ObjectProvider.getIfAvailable()`** —— 两个 Provider 实现并存会抛 `NoUniqueBeanDefinitionException`
20. **`@ConditionalOnMissingBean` 在用户 `@Configuration` 里不生效** —— 会让应用起不来
21. **Filter 不声明为 Bean** —— 会跑两遍
22. **耗时类字段不能用 `Long`** —— 会被序列化成字符串 `'0'`

# 37 · miniCoze 项目全景与 DSH 迁移指南

> 2026-10-30 · 朱涛（核心 E）
> 目的：把散落在 27 份 `docs/` 与 15 份记忆日志里的项目事实**收敛成一份可直接交接的全景资料**，
> 并给出迁移到 DeepSeek Harness（DSH）开发的落地方案。
>
> 读法：第 1~2 章看全局，第 3~7 章是改代码前必须知道的契约，第 8 章是迁移方案，第 9 章是坑。

---

## 一、先说清楚：这次「迁移」到底迁什么

**DSH 不是模型，也不是框架，是一个 agent 运行时。**

它基于 Cordis 插件内核（"everything is a plugin"），用 `npx @deepseek-ai/dsh web` 启动，
本质是给模型配上工具、会话、沙箱和 agent loop 的**执行环境**。

所以：

| 误解 | 事实 |
|---|---|
| 要把 Java/Python 改写成 TypeScript | ❌ 不迁代码。技术栈一行不动 |
| DSH 会替代 Spring Boot | ❌ DSH 只替代「开发者/agent 的工作方式」 |
| 迁移 = 重构 | ❌ 迁移 = 换开发工具链 + 把项目知识固化成 DSH 能读的格式 |

**真正要迁的三件事**：

1. **工作目录**：让 DSH 以 `D:/miniCoze` 为 workspace 启动，agent 能直接读写仓库。
2. **项目知识**：把下面 3~7 章的内容固化成 `AGENTS.md`，让它每个会话自动加载 —— 这是迁移的**核心价值**，
   不做这步，换任何工具 agent 都会反复犯同样的错。
3. **验证命令**：把「怎么证明改对了」写死成可执行命令，不靠 agent 自由发挥。

**已完成的**：根目录 `AGENTS.md` 已落地（约 5KB，控制在上下文可承受范围）。
**待做的**：见第八章 8.4 的分阶段清单。

---

## 二、项目全景

### 2.1 一句话定位

miniCoze —— 类 Coze 的 AI 应用平台（monorepo）。用户建 Agent、绑模型、绑知识库/插件/工作流，
在对话页流式聊天，后端把整条推理链路落库并支持 trace 追溯。

### 2.2 三端架构

```
┌──────────────┐   SSE(7类事件)   ┌──────────────────┐  POST /internal/agent/run  ┌──────────────┐
│ minicoze-web │ ───────────────► │ minicoze-server  │ ─────────────────────────► │ minicoze-ai  │
│ React 18     │ ◄─────────────── │ Spring Boot 3.3  │ ◄───────────────────────── │ FastAPI      │
│ :3000        │                  │ :8080 /api       │      NDJSON 流式响应        │ :8000        │
└──────────────┘                  └────────┬─────────┘                            └──────┬───────┘
                                           │                                             │
                                    ┌──────▼──────┐                          ┌───────────▼──────────┐
                                    │ PostgreSQL  │                          │ 外部 LLM（DeepSeek） │
                                    │ + pgvector  │                          │ 插件 / 工作流 / 知识库 │
                                    └─────────────┘                          └──────────────────────┘
```

**为什么 Java 不直接调模型**：模型连接信息是**按 Agent 动态下发**的（每个 Agent 绑自己的 model_config），
且需要在流式过程中做工具编排（ReAct）。把编排放 Python，Java 只负责**协议转换 + 状态机 + 落库**。

**关键设计：Python 无状态**。每轮对话由 Java 传完整上下文（`AgentRuntimeContext`），Python 不查库、不存会话。
好处是 Python 侧可以脱库单测；代价是上下文组装责任全在 Java。

### 2.3 技术栈与版本锁定（不许随手升）

| 层 | 技术 | 锁定版本 | 陷阱 |
|---|---|---|---|
| 前端 | React | **18.3.1**（不要 19） | — |
| | antd / vite / ts | 5.21.6 / 5.4.9 / 5.6.3 | vite dev 端口是 **3000**，不是 5173 |
| 后端 | Spring Boot | 3.3.4 | — |
| | Java | 17 | — |
| | MyBatis-Plus | `mybatis-plus-spring-boot3-starter` 3.5.7 | 🔴 **禁用** `mybatis-plus-boot-starter`（boot2 版） |
| | Knife4j / springdoc | 4.5.0 / **2.3.0** | 🔴 springdoc 升到 2.4.0+ 会 `NoSuchMethodError`（`groupConfigs` List→Set） |
| | JJWT | 0.13.0 | 算法**显式固定 HS256** |
| | Testcontainers | 1.21.4 | 默认 1.19.8 连不上 Docker Desktop 29 的新 npipe |
| AI | Python / FastAPI | 3.12 / 0.115.6 | venv 路径见 §7 |
| | httpx | 0.27.2 | **必须 `trust_env=False`** |
| 数据库 | PostgreSQL | `pgvector/pgvector:pg16` | 🔴 不是普通 `postgres:16-alpine` |
| 迁移 | Flyway | 由 Boot 管版本 + `flyway-database-postgresql` | 缺后者报 Unsupported Database |

### 2.4 端口与路径前缀（严格一致，禁止 `/api/api`）

| 环节 | 配置 | 结果 |
|---|---|---|
| 前端 baseURL | `VITE_API_BASE_URL=/api` | 请求 `/api/health` |
| Vite dev proxy | `/api` → `localhost:8080`，**不 rewrite** | 后端收到 `/api/health` |
| Spring Boot | `context-path=/api` + Controller `/health` | 对外 `/api/health` |
| Nginx `/api/` | `proxy_pass http://backend:8080;`（**结尾无 `/`**） | 保留前缀 |
| Spring → Python | `AI_SERVICE_URL=http://ai-service:8000`（不含 `/ai`） | 代码内拼 `/internal/agent/run` |
| Nginx `/ai/` | 只透出 `location = /ai/health` | 其余 404 |

🔴 **因为 `context-path=/api`，Controller 上的 `@RequestMapping` 绝不能再写 `/api`**。
过滤器判路径用 `getServletPath()`（不含 context-path），用 `getRequestURI()` 会多出 `/api` 前缀导致匹配失败。

### 2.5 团队分工与模块边界

| 角色 | 负责人 | 负责模块 | 我能碰吗 |
|---|---|---|---|
| 核心 A | 甘家源 | `agent/`（Agent 定义/版本/发布快照） | ❌ 只调 Service |
| 核心 B | 林陆川 | `knowledge/`（RAG 检索） | ❌ 只调 HTTP |
| 核心 C | 胡梅 | `workflow/` | ❌ 只调 HTTP |
| 核心 D | 马均欣 | `openapi/`（对外 API + SDK） | ❌ |
| 基础 D | 陈睿 | 模型管理 + trace | ❌ |
| **核心 E** | **朱涛（我）** | **`conversation/`（对话链路）** | ✅ |
| 核心 F | 胡梅 | `plugin/`（插件执行） | ❌ 只调 HTTP |
| 前端 | 王凝 | `minicoze-web/` | ⚠️ 改动需对齐 |

🔴 **核心 D 两人别混**：**核心 D = openapi = 马均欣（SDK）**；**基础 D = 模型 + trace = 陈睿**。

**模块归属判定三问**：
1. 这个包在 `plugin/` `workflow/` `knowledge/` `agent/` 里吗？→ 不碰。
2. 需要对方能力吗？→ 走**本模块定义的端口接口**，实现放本模块 `adapter/` 包。
3. 判不准？→ **先问用户**，别猜。

---

## 三、核心链路（改对话一定先看懂这章）

### 3.1 契约三件套

```java
// Java → Python 的唯一入参
AgentRuntimeContext {
    AgentConfig agentConfig;      // 模型连接信息、系统提示、工具列表、知识库开关
    List<Message> messages;       // 已按轮数截断的历史 + 本轮
    List<AgentTool> tools;        // Java 组装好传入，Python 不查绑定表
    Map<String,Object> variables;
    Long conversationId;
}

// Python → Java 的流式事件（7 类，见 §3.5）
AgentStreamEvent { type, data }

// 所有 REST 响应统一信封
Result { int code; String message; T data; String traceId; }
```

🔴 **`AgentTool.refId` 必带**（插件 = `plugin.id`，工作流 = `workflow.id`），
**无法从工具名推导**。少了它 Python 拼不出调用路径。

### 3.2 一次对话的完整时序

```
1. 前端 POST /api/conversations/chat  (X-Trace-Id, body 带可选 conversationId)
2. Java  prepare() 阶段 —— 【事务 1】
     ├─ 无 conversationId → 建会话（延迟创建，没有独立「创建会话」接口）
     ├─ requireActiveForUpdate(conversationId)  ← SELECT ... FOR UPDATE 锁会话行
     ├─ nextSeqs(conversationId, 2)             ← 一次分配 user + assistant 两个 seq
     ├─ insert user message (COMPLETED)
     ├─ insert assistant message (STREAMING)    ← 占位，前端据此先建气泡
     └─ insert agent_trace (RUNNING)            ← 必须最后，因 conversation_id NOT NULL
   ❗ prepare() 内绝不查工具（锁内等外部调用 = 长时间持锁）
3. Java  commit 事务 1，返回 SseEmitter，先发 start 帧
4. Java  streamTo() 阶段 —— 【无事务】
     ├─ 三路并行（traceExecutor，get(timeout) 不用 join，独立 try 不用 allOf）
     │    ├─ 查 AgentConfig
     │    ├─ 查工具列表
     │    └─ （可选）知识库预检索
     ├─ POST /internal/agent/run → Python 返回 NDJSON
     └─ 逐帧读 → 映射成 SSE 7 类事件 → 推前端
5. Java  finish()/fail() 阶段 —— 【事务 2】
     ├─ update assistant message (COMPLETED/FAILED/ABORTED) + content + latency + ttft
     └─ update agent_trace (SUCCEEDED/FAILED/ABORTED/TIMEOUT)
        UPDATE ... WHERE status='RUNNING'   ← 终态更新必须带这个条件，防覆盖
```

**三段事务铁律**：
1. 准备阶段同事务（顺序不可换，因 `agent_trace.conversation_id` NOT NULL）
2. 🔴 **流式期间绝不开事务**（SSE 是长连接，占着事务会耗尽连接池）
3. 终态同事务收尾

PG 唯一冲突 `23505` → 业务码 `40901`（重复提交）。

### 3.3 `message.seq` 为什么绝不能删

实测证据：Windows 上连续 5 次 `LocalDateTime.now()` 有 **3 次完全相同**
（PG 的 `TIMESTAMP` 实为 precision=6 微秒，撞的是**时钟分辨率**，不是并发）。

实验：3 行 `created_at` 全同 + 中间行删后重插 →

| 排序方式 | 结果 |
|---|---|
| `ORDER BY created_at` | ❌ USER USER ASSISTANT（乱序） |
| `ORDER BY created_at, id` | ✅ 正确，但多机雪花 ID 不全局有序 |
| `ORDER BY seq` | ✅ 正确（唯一可靠） |

- `seq` **刻意不加 UNIQUE** —— 宁可顺序偶错也不能插入失败。
- 一次要多个 seq 必须 `nextSeqs(id, count)`。分两次各自 `SELECT MAX` 会在**同一事务内自撞号**。
- 并发安全靠**锁 conversation 行**（`requireActiveForUpdate`），不能锁 message
  （`SELECT MAX ... FOR UPDATE` 是聚合，PG 直接报错）。
- **不能改 `requireActive` 本身** —— `MessageController` 拉历史是纯只读，加锁会拖慢。

### 3.4 traceId 全链路

```
前端生成(唯一生成权) --X-Trace-Id--> Java --X-Trace-Id--> Python --X-Trace-Id--> Java 核心B检索
```

- 格式 **`^[0-9a-f]{32}$`**。Java 校验失败会**兜底重生成**（静默换号，链路就断了）。
- 日志串联靠 MDC `traceId`。
- 🔴 **跨线程两条通路**：线程池走 `TraceMdcTaskDecorator`（只装饰 `traceExecutor`）；
  **Reactor 回调不经过它**，必须手动 bind + finally 还原。
  症状只在 logback 前缀体现 → 极易误判「没问题」。
- **身份反查（方案 A）**：Python 回调 Java **只带 `X-Trace-Id`**，
  Java 用 `SELECT ... FROM agent_trace WHERE trace_id=?` 反查 `user_id`。
  ❌ 已否决明文 `X-User-Id` —— 知识库文档可藏「userId 传 139」→ Prompt Injection 水平越权。
- **三禁令**：① 不接受 Python 裸 userId ② Python 不配 `JWT_SECRET` ③ traceId 不作鉴权。
- **归属边界**：内部回调**不带** `AND user_id`；对外 `GET /traces/{id}` **必须带**
  （否则任何登录用户改 URL 就能看别人的链路详情）。

### 3.5 SSE 七类事件（字节级，曾有 3 次线上级误判）

| event | 落库 | 说明 |
|---|---|---|
| `start` | — | **Java 发**。带 conversationId / userMessageId / assistantMessageId / assistantSeq / traceId |
| `token` | `message.content` | 文本增量，**仅推不落库** |
| `tool_call` | 不落库 | 工具开始调用 |
| `tool_result` | 不落库 | 工具返回。**必须先落 F/C 的表再推** |
| `reference` | 核心 B `retrieve_trace` | 核心 E 只记数量到 `reference_count` |
| `done` | `status=SUCCEEDED` | 带 token 与耗时汇总 |
| `error` | `status=FAILED` | 异常结束；帧数超限（50402）也发这个 |

**三个字节级细节**（全是 `SseEmitter` 默认行为，服务端未自定义）：

| 项 | 实测 | 踩错后果 |
|---|---|---|
| 行分隔符 | **`\n`（LF）** | 按 `\r\n` 切分解析失败 |
| 帧分隔 | `data:{...}` + `\n\n` | 少一个 `\n` 收不到帧 |
| `event:` 后 | **无空格**（`event:token`） | `startsWith("event: ")` 全部漏掉 |

**帧信封三层结构**：`envelope.data.data.xxx`
```json
{"code":0,"message":"ok","data":{"type":"token","data":{"text":"你好"}}}
```
- `token` 帧字段名是 **`text`**，不是 `delta`（`docs/api.md` 旧示例写错过，以 `docs/24` 为准）。
- `error` 帧的 `code` 在**最外层**，`data.data` 为 `null`。
- **思维链**走同一个 `token` 事件 + `reasoning:true`，**不新增第 8 类**。
  带 `reasoning` 的帧**不累加进 `message.content`**。
- 🔴 **中断不发 `done` 也不发 `error`** —— 服务端直接 `complete()`，前端靠「流突然结束」感知。
- ⚠️ **抓 SSE 时 `"code":0` 会锁死解析**：`start` 帧就有 0，必须取**非 0** 那个。

### 3.6 ReAct 循环（Python 侧）

```
llmCallCount 进循环时 +1（按 delta 计数会翻倍）
  ├─ 有 tool_calls → 执行工具 → 推 tool_call/tool_result → 继续
  ├─ 触顶那轮 → 不再执行工具，直接收尾，finishReason=tool_limit + degraded=true
  └─ 无 tool_calls → 推 done
时序：必须先 tool_result 再 reference
```

- `toolCallLimit=3`、`timeoutSeconds=300`、整体超时用 `asyncio.timeout`（**不是逐帧 `wait_for`**）。
- 推理模型的思考 token **也占 `max_tokens`**（8192），走 `delta.reasoning_content`。

---

## 四、数据模型

### 4.1 核心 E 三张表

| 表 | 要点 |
|---|---|
| `conversation` | 9 字段。三态：ACTIVE / DELETED（`deleted_at`）/ 行不存在 |
| `message` | 15 字段（**不是 16**）。**无 `deleted_at`**。含 `trace_id` / `seq` / `status` / `latency_ms` / `ttft_ms` / `agent_version_id` |
| `agent_trace` | 主键 `trace_id VARCHAR(32)`。**无 `deleted_at`** |

### 4.2 状态机

```
agent_trace : RUNNING ──► SUCCEEDED / FAILED / ABORTED / TIMEOUT
message     : STREAMING ──► COMPLETED / FAILED / ABORTED
conversation: ACTIVE ──► DELETED ──► (恢复) ACTIVE  |  (彻底删) 行消失
```

### 4.3 数据库规范

- BIGINT 雪花主键，**应用层生成**。
- `TIMESTAMP` 不写精度；`updated_at` **代码维护**（不用触发器）。
- 软删统一 `deleted_at`（流水表无此列）；普通索引带 `WHERE deleted_at IS NULL`。
- 🔴 **禁 `ON DELETE CASCADE`**；🔴 **禁物理外键**。
- 枚举用 `VARCHAR + CHECK`（不用 PG enum）。BIGINT 出参序列化为**字符串**。
- 时区必须固定三处：`ALTER DATABASE ... SET timezone='Asia/Shanghai'`、
  数据源 `options=-c timezone=Asia/Shanghai`、`spring.jackson.time-zone`。

### 4.4 Flyway 版本号分配（一人一号，禁占他人号）

| 号 | 归属 | | 号 | 归属 |
|---|---|---|---|---|
| V0 | 基线（`SELECT 1`） | | **V1.4** | **核心 E（已用）** |
| V1.0~V1.3 | 核心 A/B/C/D | | V1.5 | 核心 F |
| V1.6~V1.9 | 基础 A/B/C/D | | 追加 | `V1.4.1` |

🔴 **已执行脚本连注释都不能改** —— checksum 含注释。只能升版本号或 `repair`。
`spring.flyway.out-of-order: true` 是**团队级配置，改动要群里同步**。

---

## 五、接口清单

### 5.1 核心 E 拥有（已实现）

```
GET    /api/conversations                    列表（带 is_preview=FALSE 过滤）
GET    /api/conversations/{id}               详情（刻意不过滤 is_preview）
PATCH  /api/conversations/{id}               重命名
POST   /api/conversations/{id}/archive       归档
POST   /api/conversations/{id}/restore       恢复
DELETE /api/conversations/{id}               彻底删除（物理）
GET    /api/conversations/{id}/messages      历史分页
POST   /api/conversations/chat               流式对话（conversationId 在 body、可选）
POST   /api/conversations/chat/stop          中断
GET    /api/traces                           链路列表
GET    /api/traces/{traceId}                 链路详情（必须校验 user_id）
```

**没有「创建会话」接口** —— 延迟创建，第一轮对话时由 `chat` 建。
**路径不带版本号**（不要 `/v1/`）。

### 5.2 队友提供（核心 E 只调用，绝不实现）

```
POST /api/tools/{pluginId}/{toolCode}/invoke    插件执行（核心 F）
POST /api/workflows/run                        工作流运行（核心 C）
POST /api/knowledge/retrieve                   知识库检索（核心 B）
```

### 5.3 错误码（真实取值）

| 码 | 含义 | | 码 | 含义 |
|---|---|---|---|---|
| 40000 | 参数错误（⚠️ 契约写 40001，**breaking，待同步**） | | 40900 | 会话已软删 / 已中断 |
| 40100 | 未认证 | | 40901 | 重复提交（PG 23505） |
| 40300 | 无权限 | | 40903 | Agent 未发布 |
| 40400 | 资源不存在 | | 42900 | 频率限制 |
| 40401 | 模型配置不可用 | | 50000 / 50201 / 50401 | 内部 / 下游 / 超时 |

HTTP 状态码口径：**2026-10-28 已拍板（方案 A）** —— 按 `ErrorCode.getHttpStatus()` 逐条映射，
不再「一律 200」。400xx / 440xx 段仍是 200。

### 5.4 认证

- JWT 存 **httpOnly Cookie**，**响应体里没有 token**。测试脚本别去 JSON 里找 token。
- 注册时 username 被 email 覆盖 → **登录用邮箱**；注册需 `email` + `confirmPassword`。
- 双通道：`Authorization` JWT **或** `X-Service-Token`（内部服务身份，此时 `created_by` 记 0）。
- SSE 必须覆写 `shouldNotFilterAsyncDispatch()` 返 **`false`** —— 否则异步二次派发时
  SecurityContext 已清空，被判未认证（现象：帧推完了但浏览器满屏 ERROR、连接异常中断）。**最高频坑。**

### 5.5 模型连接解析链

```
model_config.base_url  ??  model_provider.base_url
api_key_cipher + api_key_iv  →  AES-256-GCM 解密
model_config.model_name
```

**三种 null 必须分清**：

| 情况 | 处理 |
|---|---|
| 核心 A 未接入 | 空连接占位 → Python 报「模型服务地址未配置」 |
| 基础 D 未接入 | 空连接占位 |
| **模型不可用**（不存在/停用/软删） | **抛 40401** |

注入用 `ObjectProvider` + `getIfAvailable()`。
⚠️ `@ConditionalOnMissingBean` 在用户 `@Configuration` 里**不生效** —— 会让应用起不来。

---

## 六、代码规范

### 6.1 包结构

```
com.minicoze.server
├── common/     基础层：constant / model（子包白名单），exception 按需
├── config/     全局配置
├── security/   JWT + 内部令牌过滤器
├── system/     健康检查等
└── <模块>/     auth agent knowledge workflow openapi conversation plugin modelmanagement
                └── controller / service(+impl) / mapper / entity / dto / vo / adapter / util
```

**命名**：`XxxController` / `XxxService` / `XxxServiceImpl` / `XxxMapper`（**无 Impl 后缀**）/
`XxxEntity`（**不是 DO**）/ `XxxDTO` / `XxxVO`。

**`util/` 子包三条同时满足才能建**：无状态 + 不依赖 Spring 容器 + 不含业务规则。
**出现 `@Service` 就是放错了**。

**跨模块依赖**：✅ 只许调对方 Service 接口或走 HTTP。❌ 禁引用对方 Mapper / Entity / ServiceImpl
（对方改字段本模块就编译失败）。

### 6.2 代码风格硬约束

- **不用 Lombok**（显式依赖没有，加了不生效）
- **不写 MyBatis XML**（全注解 + `@Select` Provider）
- DTO 用 `record`，Entity 手写 getter/setter
- 耗时字段用 `Integer`（曾被 Long→String 序列化搞坏）
- ID：DB BIGINT ↔ 内部 `Long` ↔ 浏览器**字符串**
- 不引 Micrometer

### 6.3 注释规范（`docs/27`）

一句话：**写「为什么」和「坑在哪」，不写「代码在做什么」**。

| 该写 | 不该写 |
|---|---|
| 反直觉的坑 | `// 获取用户 ID` |
| 硬约束与跨模块契约 | 历史事故的完整排查经过 |
| 不明显的设计决策 | `① ② ③` 编号、`=====` 分节线 |
| 参数/返回值的非显然语义 | `🔴` `⚠️` `✅` 仪式感前缀 |

格式：禁用 HTML 标签（`<p>` `<b>` `<li>` `<br>` 等），分段用 ` *`，条目用 ` * - `，
`/**` 缩进必须 4 的倍数。

一段话讲不清就写进 `docs/`，注释里只留结论 + 文档指路。
**只动自己模块的注释** —— `knowledge/` `plugin/` `workflow/` `modelmanagement/` `mock/` 是他人代码。

---

## 七、本地环境（DSH 会话里最可能卡在这）

### 7.1 启动前必做四项

```bash
# ① JAVA_HOME（mvnw 找不到 JDK 会静默失败）
export JAVA_HOME=/c/Users/zhuta/.jdks/ms-17.0.20.1

# ② 端口（WorkBuddy 宿主注入 SERVER__PORT=59907，会顶掉 8080）
export SERVER_PORT=8080

# ③ 数据库必须是 pgvector 镜像 + 扩展已装（两步都要）
docker compose up -d postgres
docker exec minicoze-postgres psql -U postgres -d minicoze -c "CREATE EXTENSION IF NOT EXISTS vector;"

# ④ .env.local 必须有 MODEL_API_KEY_AES_KEY（合法 Base64 + 恰好 32 字节）
```

**为什么 ② 必须显式设**：`SERVER__PORT` 与 `SERVER_PORT` 是不同的 key，
双下划线在 Spring 里等价于 `.`（即 `server.port`），单下划线只是分隔符。
设前者能盖住后者。

**`CREATE EXTENSION` 为什么不能用 minicoze 角色**：`rolsuper=f`，不是超级用户装不了。
装好后 `V1.1.1` 里的 `IF NOT EXISTS` 会走 skipping 分支，**不触发权限检查**。

### 7.2 常用命令

```bash
# 后端（打包前先停服务，否则 jar 被占用 repackage 失败）
cd minicoze-server && ./mvnw -q package -DskipTests && java -Xms128m -Xmx320m -XX:+UseSerialGC -jar target/*.jar

# 全量测试
cd minicoze-server && ./mvnw test

# Python
C:/Users/zhuta/.workbuddy/binaries/python/envs/default/Scripts/python.exe -m uvicorn app.main:app --port 8000

# 健康检查（必须绕代理 + 用 127.0.0.1）
curl --noproxy '*' http://127.0.0.1:8080/api/health
```

### 7.3 Git Bash / Windows 特有的坑

| 坑 | 绕法 |
|---|---|
| curl 走本机代理 → 502 / HTTP 000 | 必须 `--noproxy '*'` |
| Git Bash 吃掉路径里的 `//` | `docker exec` 加 `MSYS_NO_PATHCONV=1`；输出格式化避免裸 `//` |
| `taskkill` 双斜杠报「无效参数」 | 用单斜杠 `taskkill -F -PID <pid>` |
| `cmd /c` 被安全策略拦截 | 用 PowerShell |
| `&` 后台的 java 随 shell 结束被回收 | 用 `run_in_background: true` |
| `mvn -o` 离线失败 | 父 POM 未缓存，必须联网 |
| 增量编译漏检新文件 | `mvn clean test-compile` |
| 本机内存紧张（IDEA 常占 2.5G+） | `-Xms128m -Xmx320m -XX:+UseSerialGC`（G1 会 mmap 失败） |
| Windows 的 Java 不认 `/c/...` | classpath 用 `C:/Users/...`，分隔符 `;` |
| 给 node 传路径 | 用 `D:/xxx`，`/d/xxx` 会变成 `D:\d\xxx` |

---

## 八、迁移到 DeepSeek Harness

### 8.1 环境准备

```bash
# Node.js 22.19+（22 分支）或 24+
node -v

# 启动 Web UI，默认 http://127.0.0.1:3080
npx @deepseek-ai/dsh web

# 如需从源码
git clone https://github.com/deepseek-ai/deepseek-harness
```

DSH 仍是 **developer preview**，官方明确说 API 会变、不建议直接当生产环境用。
好在这次只是拿它当**开发工具**，不进入交付物，风险可控。

### 8.2 指令文件机制（迁移的关键）

DSH 按「全局 → 局部」分层加载，**越具体优先级越高**：

```
$DSH_HOME/AGENTS.md     全局（对你机器上所有项目生效）
项目根/AGENTS.md         项目级 ← 我们已创建
子目录/AGENTS.md         目录级
```

- **兼容 `CLAUDE.md`**：两者同时存在时都加载，内容完全相同则只渲染一次。
  本地个人覆盖用 `AGENTS.local.md` / `CLAUDE.local.md`（不进 git）。
- 社区插件 `@shihaoshen/dsh-project-agent-instructions` 支持从 `.dsh/AGENTS.md` 加载，
  默认上限 32768 字节，支持热更新。**如果你的 DSH 版本没自动读根目录 `AGENTS.md`，装这个兜底。**
- 另一条可选路线：装 `dsh-workspace-memory`，规则放 `AGENTS.md`、
  稳定事实/决策放 `.dsh-memory.md`，写入需审批（带 diff 预览）。

**`AGENTS.md` 已写好的十节**：项目是什么 / 纪律红线 / 后端硬约束 / Python 硬约束 /
SSE 三条 / 本机环境 / 验证方法论 / 注释规范 / 文档索引 / 当前状态。

刻意**没写进去**的：完整接口表、时序图、DDL 细节 —— 那些每个会话都塞进上下文会稀释重点，
让 agent 按索引去 `docs/` 查。

### 8.3 三条不要做的事

1. **不要试图让 DSH 接管运行时**。DSH 是开发环境，不是 miniCoze 的运行组件。
   别把 Python 的 ReAct 编排改写成 DSH 插件 —— 那是产品能力，不是开发工具。
2. **不要为了「适配 DSH」改技术栈**。Java 17 + Spring Boot 3.3.4 是团队锁定的，
   DSH 完全能读写编译这个仓库。
3. **不要把 `AGENTS.md` 写成文档**。它是约束清单，超过 ~8KB 就该拆到 `docs/`。

### 8.4 分阶段落地清单

**阶段 0（已完成）**
- [x] 根目录 `AGENTS.md` 落地
- [x] `docs/37`（本文）作为全景入口

**阶段 1：环境打通（半天）**
- [ ] 装 Node.js 24 LTS，`npx @deepseek-ai/dsh web` 起 UI
- [ ] workspace 指向 `D:/miniCoze`，配好模型 API Key
- [ ] 让 agent 跑一次 `./mvnw -q test`，确认能编译能测试（**这是最重要的验收**）
- [ ] 让它读 `AGENTS.md` 后复述关键约束，验证注入生效

**阶段 2：固化验证命令（1 天）**
- [ ] 把「后端全量测试」「前端 `tsc --noEmit`」「SSE 端到端」写成 DSH 里的一键命令
- [ ] 明确告它**不要**用 `npm run build` 做前端验收（本机必假失败）
- [ ] 给测试补「对照用例」，防假绿（见 §10.1）

**阶段 3：日常开发迁移（持续）**
- [ ] 小任务先在 DSH 里跑，对照原来的产出质量
- [ ] 发现 agent 反复犯同一个错 → 补进 `AGENTS.md`，而不是每次口头纠正
- [ ] 已知遗留缺陷（§9）先列进待办，别让它当新 bug 反复上报

### 8.5 DSH 相对当前工作流的收益与代价

| 收益 | 代价 |
|---|---|
| 会话日志 append-only，可 resume / fork / replay，排查 agent 行为有据可查 | preview 阶段 API 会变，插件生态不成熟 |
| 配置化替换模型/工具，不锁死单一厂商 | Cordis 插件模型有学习成本 |
| 项目级指令自动注入，规范不再靠人肉粘贴 | 指令文件写不好比不写更糟（误导 agent） |
| 沙箱 + 审批可控 | 默认要给它容器/受限权限，别让它在宿主机裸跑 |

---

## 九、已知遗留缺陷（是「待办」，不是「新发现」）

| # | 问题 | 性质 | 归属 |
|---|---|---|---|
| 1 | 知识库归属绕过：只校验 Agent 归属，实测能绑**别人的**知识库 | 🔴 安全 | 核心 A |
| 2 | `getKnowledgeBindings` 复用 `selectActive`（带 `enabled=TRUE`）→ 停用绑定永不出现在 GET | 功能 | 核心 A |
| 3 | `KnowledgeNodeExecutor:49` 写死 `agentId=1001L` + 解析失败静默回落 → 越权检索任意库 | 🔴 安全 | 核心 C |
| 4 | `getAllActive*` 不过滤 `created_by` | 🔴 安全 | 跨模块 |
| 5 | `/knowledge/retrieve` Java Controller 未实现 | 阻塞 | 核心 B |
| 6 | Java→F/C 两跳未通（`tools` 仍传 `List.of()`） | 阻塞 | 核心 E 待接 |
| 7 | 前端 `api/chat.ts` + `ChatPage.tsx` 仍调已删的 `POST /api/chat` → 聊天页 401 | 🔴 功能 | 前端 |
| 8 | `X3`：`trace_id` 宽度三方收窄到 32 未闭环（对端发 64 位会被判非法 → 静默断链） | 隐性 | 跨模块 |
| 9 | 认证遗留：改密码后旧令牌仍有效 / `authenticateInternal` 未限路径 / register TOCTOU | 🔴 安全 | 基础 A |
| 10 | `ErrorCode.PARAM_INVALID = 40000`，契约是 40001 | breaking | 待同步 |

**已定案，别再当缺陷报**：
- **会话彻底删除刻意不级联** —— `deleteHard` 只删 `conversation`，`message` + `agent_trace`
  **故意保留**供长期观测，后续加定时任务按保留期清除。前端文案必须是「**已从列表移除**」。
- **`ApiChatMessageDTO` 的小写别动** —— 它是入参，`equalsIgnoreCase` 大小写不敏感。
  入参可小写、出参必须大写。
- **预览态设计**：会话列表 SQL 带 `AND is_preview = FALSE`，但按 id 查详情**刻意不过滤**
  （预览前端靠 start 帧的 id 拉历史/回显/停止）。「不出现在列表」≠「按 id 不可访问」。

---

## 十、验证方法论（踩过 5 次「假绿」，DSH 里同样会踩）

### 10.1 防错测试最容易假绿的五种形态

| # | 形态 | 表现 |
|---|---|---|
| 1 | 边界对齐 | 用规整序列测试，边界条件根本不触发 |
| 2 | 同步发射 | `Mono.just()` 同步发射，异步缺陷测不出 |
| 3 | 断言错层 | 断言「键存在」而非「值正确」 |
| 4 | 测错位置 | **测了工具方法，没测调用点** |
| 5 | 否定断言空转 | 重定向 `System.err` 断言「不该有 ERROR」，但 `ConsoleAppender` 写 `System.out`，什么都没捕获 |

**三条规矩**：
1. **桩必须让缺陷真能发生**（桩太完美 = 测不出问题）
2. **反向验证**：临时回退修复，确认测试会变红
3. **每条否定断言配一条「必须有 Y」的对照用例** —— 上表第 5 条就是靠对照用例变红才暴露的

### 10.2 契约有接口、装配无实现 = 静默降级

`grep "implements XxxPort"` 确认有实现，**再看是否被条件装配关掉**。
这类问题编译期、单测都发现不了，**只能靠真实启动 + 端到端调接口暴露**。

### 10.3 删除型改动没有编译期保护

判据：`git diff --stat` 看行数异常 + 真渲染读 `computedStyle`（**不能 grep CSS 文本**）。

### 10.4 前端验收

**不要用 `npm run build`** —— 本机必假失败（esbuild 服务进程 unlink 自己正在执行的二进制，Windows 特有）。
判据 = `tsc --noEmit`（真检查）+ playwright-core 驱动本机 Chrome 真渲染。

### 10.5 验证手法的坑

| 想验 | 别这么做 | 该这么做 |
|---|---|---|
| 断流 | `taskkill` 杀 curl（可能杀错 + Windows FIN/RST 时序不定） | 裸 socket `shutdown(SHUT_RDWR)` |
| 抓 SSE | `curl \| head -N`（**会掐断 SSE**，该轮记 FAILED 成假失败） | 完整读到结束或按帧数控制 |
| 解析 SSE | 找 `"code":0` 判断成功（start 帧就有 0，会锁死） | 取**非 0** 那个 |
| 注入故障 | 拦得过宽（连 `safeFail` 一起拦，真悬挂看着像缺陷） | 只拦目标状态 |
| 合并预演 | 信 `git merge-tree`（23 条冲突只有 4 个文件真会挂） | `git archive` 出来**真编译一遍** |
| 判是否 push | 信记忆里的状态 | `git rev-parse` 比对两端 SHA |

### 10.6 一个高频误判模式（已踩 2 次）

`@ComponentScan` 会覆盖 `AutoConfigurationPackages` → MyBatis `sqlSessionFactory` 不建
→ 60+ `@SpringBootTest` 齐报 `ApplicationContext failure threshold`。

**看着像断言不符，实则容器没起来。**
排查口诀：**先翻 `Caused by` 最底层**，别从上往下读。

同理：启动时报「上下文加载失败」多半不是业务问题，而是 `MODEL_API_KEY_AES_KEY` 缺失
或 postgres 缺 vector 扩展导致 Flyway 挂。

---

## 十一、当前状态与下一步

### 11.1 已完成

- ✅ 后端测试 **518 run / 0 fail / 0 error / 18 skip**
- ✅ 核心 E 全链路端到端实测通（DeepSeek 真实回包、三表落库正确、多轮历史生效）
- ✅ humei 分支已合入（`fd14a61`，`--ff-only` 零冲突），并修掉 4 处 git 不报冲突但跑不起来的问题
- ✅ 前端 UI 取王凝版（Sider 布局），`index.css` 是她骨架 + 追加回我方 289 行 agent 样式
- ✅ `docs/36` Apifox 测试数据可用，本地两项硬阻塞已修

### 11.2 分支现状

```
main                              远端基线
feature/v0.1/zhutao   ← 当前所在（7b1a2ad）
feature/v0.1/humei    已合入
backup/zhutao-before-humei-merge    合并前备份
```

工作区尚有未提交改动：`minicoze-web/` 6 个前端文件 + 新增 `docs/36`、`docs/37`、`AGENTS.md`。

### 11.3 下一步优先级

1. **接通 Java→F/C 两跳**（`tools` 还是 `List.of()`）—— 不做的话工具调用是死路
2. **推动 4 个安全遗留落地**（§9 第 1/3/4/9 条），这是要交出去的责任项
3. **前端 `chat.ts` 处置**（方案 A 一起删 / B 改占位，尚未选）—— 现在聊天页 401
4. `trace_id` 宽度统一到 32（§9 第 8 条），否则断链问题会一直隐性存在
5. 迁移 DSH（§8.4 阶段 1~2）

---

## 十二、文档地图（27 份怎么找）

| 想干什么 | 看哪份 |
|---|---|
| **全景、迁移、分工** | **本文 `37`** |
| 硬约束速查（最全） | `17` |
| 接口细节 + SSE 真实字节 | `24` |
| 对外 API/SDK 入口 | `25` / `22` |
| 完整调用链时序 | `16` |
| 配置与 Bean 装配 | `19` |
| 包结构与命名 | `08` |
| 注释规范 | `27` |
| 起服务 / 测试数据 | `36` / `15` / `14` |
| 已知遗留缺陷 | `35` |
| 全链路审查结论 | `28` / `30` / `31` |
| 工具调用一致性审计 | `13` |
| 分支审查（多已作废，看结论即可） | `32` / `33`（现状以 `35` 为准） |
| 飞书接口文档审查 | `34` |
| 时间格式诉求（给基础 D） | `29` |
| 流式返回格式示例 | `23` |
| 历史修复方案 | `21` |

⚠️ `docs/32`、`docs/33` 大部分内容**已作废** —— 它们是为「真合并」准备的，
实际是 fast-forward，那些逐块裁决步骤用不上了。**现状一律以 `docs/35` 为准。**
# minicoze-ai 包结构改造方案：技术分层 → 按业务模块划分（提案）

- 适用范围：`minicoze-ai`（FastAPI 服务，Python 3.12，包根 `app`）。
- 文档性质：目录结构与职责边界（**已落地**）+ 契约定稿结论。业务实现仍待开发。
- 与 Java 侧的关系：Java 后端已完成同样的两级结构改造（`docs/09-后端包结构改造方案.md`、
  `docs/08-后端包结构与命名规范.md`）。本文**刻意保持一致的心智模型**，降低跨端沟通成本，
  但**不照搬六层**（Python 无数据库，详见 §2.2）。
- 状态：✅ **契约 Q1~Q4 已于 2026-10-18 拍板定稿**（见 §8）；**目录结构已改造落地**
  （`routes/` `schemas/` 已取消，见 §1），业务代码待开发。

---

## 0. 为什么要改

### 0.1 现状

`minicoze-ai` 当前采用**技术分层**结构：

```
app/
├── main.py            37 行   入口：装配
├── core/                     基础能力
│   ├── config.py       19 行
│   └── logging.py      14 行
├── routes/                   接口层
│   ├── chat.py         53 行   对话占位（/ai/chat、/ai/chat/stream）
│   └── health.py       12 行   健康检查（/ai/health）
└── schemas/                  数据契约层
    └── chat.py         10 行   ChatRequest
```

合计 **149 行Python 代码**，零业务逻辑。

### 0.2 四个问题

| # | 问题 | 具体表现 |
| --- | --- | --- |
| 1 | **同一个业务被切到两个目录** | `routes/chat.py` 与 `schemas/chat.py` 属同一个「对话」业务，却分处两处。加一个 AgentRun 的 schema 会变成 `schemas/agent_run.py`，而它的路由在 `routes/chat.py` 里 —— 一个业务横跨两个目录 |
| 2 | **`routes/` 会变成所有人的目录** | 后续要加知识库检索、工作流执行、模型调用，都会以 `routes/xxx.py` 形式堆进同一个目录。多人并行时无法表达归属 |
| 3 | **契约未落地，占位代码反而误导** | 现在的 `/ai/chat`、`/ai/chat/stream` 返回 SSE 帧（`message`/`done`），而既定契约要求 Java 调 Python 走 `POST /internal/agent/run` + NDJSON。**格式和路径都不一样**，占位实现是负资产 |
| 4 | **缺少 traceId 透传** | `routes/chat.py` 中完全没有 trace 相关代码。契约要求 `X-Trace-Id` 由 Java 生成、Python **只透传不生成**（否则 Python 内部重试会断链） |

**结论：改为「基础层 + 模块层」，并在同批次把契约落地。**

---

## 1. 目标结构

```
app/
├── __init__.py
├── main.py                     # 只做装配：配置 → 日志 → 挂载路由（✅ 已改import）
│
├── core/                       # 🔒 基础层：全员共用，禁止塞业务
│   ├── __init__.py
│   ├── config.py               # 保留：pydantic-settings 读环境变量
│   ├── logging.py              # 保留：标准 logging，不引第三方日志库
│   └── trace.py                # 🆕 trace_id 透传（空文件，待实现）
│
├── client/                     # 🔒 基础层：出站 HTTP 封装
│   ├── __init__.py
│   └── knowledge.py            # 🆕 调核心 B 检索（空文件，后续阶段）
│
├── errors.py                   # 🔒 基础层：统一异常与错误码（空文件，待实现）
│
├── agent/                      # 📦 模块层：Agent 运行时
│   ├── __init__.py
│   ├── router.py               # POST /internal/agent/run（空文件，待实现）
│   ├── schema.py               # AgentRunRequest / AgentRunEvent（空文件）
│   ├── service.py              # 编排：拼 prompt、调模型、路由工具（空文件）
│   └── runtime.py              # ReAct 循环、max_iterations 降级（空文件）
│
├── system/                     # 📦 模块层：平台运维
│   ├── __init__.py
│   └── router.py               # GET /ai/health（✅ 由 routes/health.py 迁移）
│
└── knowledge/                  # 📦 模块层：知识库检索（后续阶段，先占位）
    ├── __init__.py
    └── service.py              # 空文件
```

🔒 基础层：全员共用，任何模块**不得修改其内部结构**
📦 模块层：一级包 = 一个业务模块

> **注意「空文件」的含义**：`trace.py` / `errors.py` / `agent/` 下四个文件 /
> `client/knowledge.py` / `knowledge/service.py` 目前是**0 字节占位文件**，
> 只表达「这个文件该存在、职责是什么」，**不含任何实现**。
> 文件头docstring 会在实现时补上，职责说明见 §4.1。

### 1.1 两条链路、两套协议（易混淆，必读）

| | 链路 A | 链路 B |
| --- | --- | --- |
| 两端 | 浏览器 ↔ Java(8080) | Java(8080) ↔ Python(8000) |
| 协议 | **SSE**（已定，POST + fetch） | **NDJSON**（✅ 本次拍板） |
| 事件 | 7 类（`start` 由 Java 发） | 6 类（Python 只发 6 类） |
| 路径 | `/api/conversations/chat` | `/internal/agent/run` |

**7 类事件的映射发生在 Java 侧**，因此 Q2 选NDJSON **不影响前端任何一行代码**。


---

## 2. 为什么与 Java 的六层不同

### 2.1 逐项对照

| Java 侧 | Python 侧 | 差异原因 |
| --- | --- | --- |
| `controller/` | `router.py` | 同义，只是命名风格不同 |
| `service/` + `service/impl/` | `service.py`（**单层**） | Java 拆接口是为了多人替换实现、Spring 依赖注入需要接口；Python 无此诉求，拆两层只会多一倍文件 |
| `dto/` + `vo/` | `schema.py` | Pydantic 模型同时承担入参与出参，无需分开 |
| `mapper/` + `entity/` | **无** | **Python 侧不连数据库**（只跑模型循环、保持无状态），没有持久层 |
| `config/` | `core/config.py` | 语义一致 |
| `common/` | `core/` + `errors.py` | Python 无Result/ErrorCode 对称的统一响应（返回值由 Java 包装），只需要异常定义 |

### 2.2 Python 不设 `service/impl/`

这是**刻意的简化**，不是遗漏。理由：

- Java 拆接口的动机是「多人并行时可能要替换实现」和 Spring 的IoC 需要，
  Python 这两条都不成立。
- 8 行代码的 `service.py` 拆成 `service.py` + `impl/`，文件数翻倍，
  反而更难找。

### 2.3 Python 不设 `mapper/` / `entity/`

**这是最关键的一条差异，必须在评审时讲清楚**：

> Java 侧的三张表（`conversation` / `message` / `agent_trace`）**全部由 Java 侧建表与落库**。
> Python 侧是**无状态**的，只跑模型循环，不查库、不写库。

所以 Python 侧不存在「跨模块引Mapper」的隐患，§4 的跨模块规则在 Python 侧只保留 Service 接口部分。

---

## 3. 存量文件处置清单（✅ 已执行，2026-10-18）

| 现状 | 目标 | 状态 |
| --- | --- | --- |
| `app/main.py` | 原地不动 | ✅ 已改 2 行 import + 1 处挂载 |
| `app/core/config.py` | 原地不动 | ✅ 无改动 |
| `app/core/logging.py` | 原地不动 | ⚠️ 路径不变，**trace 字段待补** |
| `app/routes/health.py` | `app/system/router.py` | ✅ `git mv` 迁移，rename 已识别 |
| `app/routes/chat.py` | — | ✅ **已删**（占位 SSE，路径与格式均与定稿相反） |
| `app/schemas/chat.py` | — | ✅ **已删**（`ChatRequest` 不再使用） |
| `app/routes/__init__.py` | — | ✅ **已删**（目录取消） |
| `app/schemas/__init__.py` | — | ✅ **已删**（目录取消） |
| `app/core/__init__.py` | 原地不动 | ✅ 无改动 |
| — | `app/core/trace.py` | ✅ 空文件已建 |
| — | `app/errors.py` | ✅ 空文件已建 |
| — | `app/client/knowledge.py` | ✅ 空文件已建 |
| — | `app/agent/{router,schema,service,runtime}.py` | ✅ 空文件已建 |
| — | `app/knowledge/service.py` | ✅ 空文件已建 |
| — | `app/{agent,system,knowledge,client}/__init__.py` | ✅ 已建，含结构说明docstring |
| — | `.gitkeep`（client / knowledge） | 🚫 **不需要** —— Python 包目录已有真实文件 |

> **为什么不用 `.gitkeep`**：Java 侧用 `.gitkeep` 是因为模块内是**空目录**；
> Python 侧每个目录都有 `__init__.py`，Git 能正常跟踪，不需要占位文件。

### 3.1 已删除的占位接口

| 接口 | 处置 | 理由 |
| --- | --- | --- |
| `POST /ai/chat` | **删** | Java 侧 `ChatController` 已随骨架重构删除，**已无调用方** |
| `POST /ai/chat/stream` | **删** | 同上 |
| `GET /ai/health` | **保留**，迁至 `system/router.py` | 唯一对外接口，compose healthcheck 依赖 |

⚠️ **注意**：本机Python 环境未安装 fastapi（依赖在 Docker 内），
无法用 `from app.main import app` 验证。已用 `ast.parse` 做全量语法校验 +
import 指向校验，**均通过**。真正的启动验证需 `docker compose up minicoze-ai`。

---

## 4. 职责与依赖方向

### 4.1 模块内依赖方向

```
router.py  →  service.py  →  runtime.py
                  ↓
             client/（跨模块调用时）
                  ↓
              schema.py（只被依赖，不依赖别人）
```

| 文件 | 职责 | 允许依赖 | 禁止 |
| --- | --- | --- | --- |
| `router.py` | 路由定义、参数绑定、响应封装 | schema、service、core | 写业务逻辑、直接调模型 |
| `schema.py` | Pydantic 模型 | 无 | 写业务逻辑 |
| `service.py` | 业务编排 | schema、runtime、client | 拼 HTTP 报文、处理路由细节 |
| `runtime.py` | ReAct 循环、工具调度 | schema、client | 关心 HTTP 层 |

### 4.2 跨模块依赖

与 Java 侧同规则：

```
模块 A──调用──▶模块 B
✅ 允许：模块 B 的 service 函数，或模块 B 的对外 HTTP 接口
❌ 禁止：直接修改模块 B 的内部数据结构
```

Python 侧因无持久层，无「引 Mapper」的隐患。

### 4.3 `core/` 与 `errors.py` 不是垃圾桶

| 规则 | 说明 |
| --- | --- |
| 子包白名单 | `core/` 下**只允许** `config.py`、`logging.py`、`trace.py` 三个文件 |
| 业务代码禁止进入 | 任何业务逻辑不得放进 `core/` |
| `errors.py` | 只放异常类与错误码，**不放业务** |

---

## 5. ✅ 契约定稿结论（2026-10-18 拍板）

**Q1~Q4 已全部定稿**，本节保留推导过程供后续查阅。

### 5.1 路径前缀：`/internal/agent/run`✅ 定稿

| 前缀 | 用途 | 谁访问 |
| --- | --- | --- |
| **`/internal/`** | 业务接口，仅内网 | **只有 Spring Boot**。Nginx **不暴露**该前缀 |
| `/ai/health` | 健康检查 | Nginx 透出供人工排查 |

**理由**：`/internal` 的语义就是「内部接口，浏览器不可达」，与 Nginx 的实际行为对应。

⚠️ **遗留动作**（本次未做，属配置而非目录结构）：
- Nginx `location /ai/` 需改为**只透出 `/ai/health`**，其余不再转发到 ai-service；
- Java `HttpClientConfig` 的 baseUrl 拼接需从 `/ai/xxx` 改为 `/internal/agent/run`。

### 5.2 流式格式：NDJSON ✅ 定稿

**只针对链路 B（Java↔Python）**。链路 A（浏览器↔Java）**仍是 SSE**，两者互不感知。

| 维度 | SSE | NDJSON |
| --- | --- | --- |
| Java 侧解析 | 需按 `event:`/`data:` 分帧 + 处理心跳注释帧（`: ping`） | `BufferedReader.readLine()` + `objectMapper.readTree()`，**一行一个事件** |
| 事件类型 | 藏在 SSE 的 `event:` 字段里，与 `data` 分离 | `{"type":"token","data":{...}}`，类型与数据同层 |
| 心跳 | 需发注释帧 `: ping`，且要单独处理 | 心跳就是一帧 `{"type":"ping"}`，走同一条解析路径 |
| 7 类事件的支持 | 需维护 event 名映射表 | 一个 `switch(type)` 即可 |

> 现有前端 `minicoze-web/src/utils/sse.ts` 里的 `parseFrame` 逻辑印证了SSE 解析的繁琐 ——
> 逐行判断 `event`/`data`、拼接多行 `data`、跳过注释帧、心跳与终止帧都要特殊处理。
> NDJSON 会显著简化。

### 5.3 `AgentRunRequest` 字段 ✅ 定稿

**`knowledgeContext` 已删除**（Q3）—— 既定决策是「知识库从预注入改为工具调用」，
保留会导致两套机制并存、重复检索、白付一次钱。

| 字段 | 说明 | 定稿 |
| --- | --- | --- |
| `agentConfig` | `{systemPrompt, modelParams, kbIds, toolIds}` | ✅ 保留子对象形态 |
| `messages[]` | 历史消息 | ✅ 含 `role`/`content`/`toolCalls` |
| ~~`knowledgeContext[]`~~ | ~~知识库上下文~~ | 🔴 **删除** |
| `tools[]` | 工具定义 | ✅ **由 Java 组装后传入，Python 不查绑定表**（可脱库单测） |
| `variables{}` | 变量 | ✅ 保留 |
| `toolCallLimit` | 单轮工具调用上限 | ✅ **默认 3** |
| `timeoutSeconds` | 超时 | ✅ **默认 300** |

⚠️ **仍待对齐**：`tools[]` 的具体 JSON Schema 形态需与核心 F 确认（工具名编码见 §7.3）。

### 5.4 六类事件的输出格式（Python 侧）

| 事件 | 触发时机 | 关键字段 |
| --- | --- | --- |
| ~~`start`~~ | ~~流开始~~ | 🚫 **由 Java 发，不经 Python**（conversationId/messageId/seq 只有落库后才知道） |
| `token` | 增量文本 | `delta` |
| `tool_call` | 模型请求调工具 | `toolName`、`arguments` |
| `tool_result` | 工具执行完 | `toolName`、`status`、`output` |
| `reference` | 知识库引用 | `chunkId`、`documentName`、`score` |
| `done` | 正常结束 | `finishReason`、各类 token 计数 |
| `error` | 异常 | `code`、`message` |

⚠️ **7 类事件里Python 只发 6 类**。`runtime.py` 需产出
`token`/`tool_call`/`tool_result`/`reference`/`done`/`error`。

---

## 6. traceId 透传（🆕 当前完全缺失）

### 6.1 铁律

| 主体 | 行为 |
| --- | --- |
| 前端 | 生成 32 位小写 hex，经 HTTP 头 `X-Trace-Id` 传入 |
| Java | **只校验**（正则 `^[0-9a-f]{32}$`），缺失/非法则兜底重生成并记 WARN |
| Python | **只透传，不生成、不解析、不转数字** |

⚠️ **Python 绝不生成 traceId**：否则 Python 内部重试会断链，
一条对话会出现多个 trace，无法串起完整链路。

### 6.2 `app/core/trace.py` 职责

- 从入参或 HTTP 头读取 `X-Trace-Id`
- 注入 Python 日志上下文（与 Java 侧 `logback-spring.xml` 的 `%X{traceId}` 对齐）
- **不生成**：缺失时记 WARN 并置空，由 Java 侧兜底

> Java 侧 `logback-spring.xml` 已用 `%X{traceId}`，
> Python 侧 `core/logging.py` 当前格式串是
> `"%(asctime)s %(levelname)s [%(name)s] %(message)s"`，
> **需补上 trace 字段**，否则跨进程日志对不上。

---

## 7. 执行步骤

### 7.1 已完成（2026-10-18，纯目录结构）

| 步骤 | 操作 | 验证方式 |
| --- | --- | --- |
| 1 | ✅ 拍板 Q1~Q4 契约 | 已定稿，见 §5 |
| 2 | ✅ 建新目录骨架（`agent` / `system` / `knowledge` / `client` + `errors.py`） | `find app -type d` |
| 3 | ✅ `git mv` 迁移 `routes/health.py` → `system/router.py` | `git status` 显示 `R` |
| 4 | ✅ 建 `__init__.py`（4 个）与空占位文件（8 个） | `ast.parse` 全量语法校验通过 |
| 5 | ✅ 删除 `routes/chat.py`、`schemas/chat.py` 及两个 `__init__.py` | `find` 确认目录消失 |
| 6 | ✅ 改 `main.py` 的 import 与挂载 | import 指向校验通过 |
| 7 | ✅ 同步 `README.md` 目录说明 | — |

### 7.2 业务实现（2026-10-20 已完成核心编排部分）

| 步骤 | 操作 | 验证方式 | 状态 |
| --- | --- | --- | --- |
| 1 | 写 `core/trace.py`（透传不生成）、`errors.py` | 单测 | ✅ |
| 2 | 补 `logging.py` 的 trace 字段（与 Java `%X{traceId}` 对齐） | 跨进程日志比对 | ✅ |
| 3 | 写 `agent/schema.py`（`AgentRunRequest` + 6 类事件） | pydantic 校验通过 | ✅ |
| 4 | 写 `agent/runtime.py`（ReAct 循环 + `toolCallLimit` 降级） | 单测 | ✅ |
| 5 | 写 `agent/service.py`（编排） | — | ✅ |
| 6 | 写 `agent/router.py`（NDJSON 输出） | curl 验证帧序列 | ✅ |
| 7 | 在 `main.py` 挂载 `agent.router` | 实测启动 | ✅ |
| 8 | 同步 Java `HttpClientConfig` 与 Nginx | 端到端联调 | ✅ Java 侧；⏸️ Nginx 待运维 |
| 9 | 更新飞书技术文档 | — | ⏸️ |

**已实现的关键模块**（本轮新增，均在 `minicoze-ai/app/`）：

| 文件 | 职责 |
| --- | --- |
| `client/llm.py` | **Python 直连百炼**（OpenAI 兼容端点 + SSE + function calling）。刻意不继承 `TraceAsyncClient` —— 外部厂商不认识 traceId，更不能带 `X-Service-Token` |
| `client/tool.py` | 回调 Java 执行插件/工作流，工具名带前缀原样回传（Python 不解析前缀） |
| `client/knowledge.py` | 回调核心 B `POST /knowledge/retrieve` |
| `knowledge/service.py` | 检索门面；失败降级为空结果不抛异常 |
| `agent/runtime.py` | **ReAct 循环主体**：调模型 → 要工具则执行 → 结果回灌 → 继续 |
| `agent/service.py` | 整体超时（`asyncio.timeout`）、参数校验转 error 帧 |
| `agent/router.py` | `POST /internal/agent/run`，`application/x-ndjson` + `X-Accel-Buffering: no` |
| `errors.py` | 统一异常层：`AgentError` + `ErrorCode`（40001/50000/50201/50401） |

**测试**：`tests/test_agent_runtime.py` 10 个用例（纯对话/变量替换/角色归一/占位符保留/工具调用与回灌/工具失败不中断/未注册工具/触顶降级/流式分片归并/空 messages 报 40001）；
`tests/fake_llm_server.py` 假 OpenAI 兼容服务（仅开发用，不进生产镜像）；
`tests/e2e_check.py` 协议层联调；`tests/fullchain_check.py` 全链路联调（注册→登录→SSE→落库核对）。

### 7.3 验证清单（业务实现完成后）

- [x] `python -c "from app.main import app"` 无报错
- [x] `GET /ai/health` 返回 `{"code":0,"message":"ok","data":{"service":"minicoze-ai","status":"up"}}`
- [x] `POST /internal/agent/run` 缺失 `X-Trace-Id` 时记 WARN 而非报错
- [x] 流式响应逐行可解析，且不含 SSE 的 `event:` 字段
- [x] `runtime.py` 在工具调用超过 `toolCallLimit` 时**降级为直接回答**（不崩溃、不死循环）
- [x] 日志中的 `trace_id` 与 Java 侧同一请求的日志一致
- [x] `/ai/chat`、`/ai/chat/stream` 返回 404（已删占位）
- [ ] docker compose 中三个服务仍healthy（本轮用本机进程联调，未走 compose）

---

## 8. ✅ 拍板结果（2026-10-18）

| # | 问题 | 结论 | 影响 |
| --- | --- | --- | --- |
| **Q1** | 路径前缀 | ✅ **采用 `/internal/agent/run`**，`/internal` 明确为「仅 Java 可达」 | 需改 Nginx + Java baseUrl 拼接 |
| **Q2** | NDJSON 还是 SSE | ✅ **NDJSON**（仅链路 B Java↔Python；链路 A 仍 SSE） | Java 侧解析逻辑、Python 输出实现 |
| **Q3** | `knowledgeContext` 是否删除 | ✅ **删除**（已改工具调用，两套并存会重复检索多花钱） | schema 字段 |
| **Q4** | `toolCallLimit` / `timeoutSeconds` | ✅ **3 / 300** | schema 默认值 |
| **Q5** | `knowledge/` 模块本期是否建 | ✅ **建空占位**，检索逻辑下一阶段 | 目录结构 |
| **Q6** | Python 是否也需要 `system` 独立模块 | ✅ **需要**，与 Java 侧 `system/` 对齐 | 目录结构 |
| **Q7** | `client/knowledge.py` 何时填 | ✅ 知识库接工具调用时 | 无阻塞 |

---

## 9. 变更影响评估

| 影响面 | 评估 | 风险 |
| --- | --- | --- |
| `/ai/health` | **完全不变** | 🟢 无 |
| Python 运行时行为 | 改造后才是真实行为（现在本来就是占位） | 🟢 无 |
| Java → Python 调用 | **当前无调用方**（`ChatController` 已删），改造不会破坏任何现有链路 | 🟢 无 |
| 前端 | 不直接访问 Python（经 Nginx `/ai/` 但前端不调） | 🟢 无 |
| Nginx | Q1 若采纳则需改 `location /ai/` | 🟡 小改 |
| compose | `healthcheck` 依赖 `/ai/health`，不变 | 🟢 无 |

**关键判断**：Python 侧现在是**零业务、零调用方**，
所以**这是整个项目里改动风险最低的一个模块** —— 没有存量行为会被破坏。

---

## 10. 结论

1. **结构已改完**，理由与 Java 侧一致：一个业务横跨 `routes/` 和 `schemas/` 两个目录，且 `routes/` 会变成所有人的目录。
2. **但不照搬六层**：Python 无数据库（`mapper`/`entity` 不存在）、无依赖注入需求（`service/impl` 不必要）。
3. **契约已定稿**：Q1 `/internal/agent/run` / Q2 NDJSON / Q3 删 `knowledgeContext` / Q4 3 与 300。
4. **风险很低**：Python 侧当前零调用方，改造不会破坏任何存量行为。
5. **下一步**：按 §7.2 写业务实现；§7.2 步骤 8（Java baseUrl + Nginx）需与基础 A/运维协同。
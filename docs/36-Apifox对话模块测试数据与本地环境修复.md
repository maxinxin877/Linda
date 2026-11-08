# 36 · Apifox 对话模块测试数据 + 本地环境两项硬阻塞修复

> 2026-10-30 · 朱涛（核心 E）
> 目的：给 Apifox 准备一套「无知识库 / 无插件 / 无工作流 / DeepSeek 直连」的对话测试数据，
> 顺带修掉两个**不修就起不来**的本地环境问题。

## 一、两项硬阻塞（都比数据本身更重要）

### 🔴 1. 本地 postgres 不是 pgvector 镜像 → Flyway 迁移必挂

**现象**：启动后 `Migration V1.1.1__vector_index.sql failed`，`SQL State 42501`：
```
permission denied to create extension "vector"
建议：Must be superuser to create this extension.
```

**两层原因，缺一不可**：
1. `minicoze-postgres` 容器跑的是 **`postgres:16-alpine`**（官方镜像不含 pgvector），
   而 `docker-compose.yml:149` 写的是 `pgvector/pgvector:pg16`——**容器是早先手工起的，没走 compose**。
2. 即便换成 pgvector 镜像，**`minicoze` 角色不是超级用户**（`rolsuper=f`），
   `CREATE EXTENSION vector` 依然被拒。

**正确修法（两步，只做一步都还是挂）**：
```bash
# ① 用 compose 重建容器，换到 pgvector 镜像（数据在 named volume minicoze-pgdata，不丢）
docker compose up -d postgres

# ② 用超级用户把扩展装到库里一次
docker exec minicoze-postgres psql -U postgres -d minicoze -c "CREATE EXTENSION IF NOT EXISTS vector;"
```
之后 `V1.1.1` 里的 `CREATE EXTENSION IF NOT EXISTS vector` 会走
「already exists, skipping」分支，**不触发权限检查**，普通用户也能过。

**已验证**：`pg_available_extensions` 出现 vector 后，迁移一次跑完 6 个（1.1.1 / 1.1.2 / 1.1.3 / 1.6.2 / 1.6.3 / 1.6.4），
`Successfully applied 6 migrations ... now at version v1.6.4`。

**备份**：换镜像前已 `pg_dump` 到 `D:\miniCoze-backup\minicoze-before-pgvector-20261030.sql`。
换完核对 `user=33` / `model_config=1` 与换前一致，数据零丢失。

### 🔴 2. `MODEL_API_KEY_AES_KEY` 未配 → 应用起不来

`ApiKeyCryptoServiceImpl` 构造器 fail-fast（非空 + 合法 Base64 + **恰好 32 字节**）。
`.env.local` 里原本没有这一项，启动直接抛 `IllegalStateException`。

已补进 `.env.local`：
```
MODEL_API_KEY_AES_KEY=<自行生成，openssl rand -base64 32>
MODEL_API_KEY_FP_SALT=minicoze-model-fp-v1
```
注意：真实主密钥只放在 `.env.local`（已 gitignore），**不要写进文档**。
它一旦加密过 `model_config` 就不能换，但泄露后所有模型 Key 都能被解密。
🔴 **这把 key 一旦加密过 `model_config` 就不能换**，换了历史密文全解不开。

### 🔴 3. 端口被 `SERVER__PORT=59907` 顶掉

**现象**：`Web server failed to start. Port 59907 was already in use`（不是 8080）。

**根因**：WorkBuddy 宿主进程注入了环境变量 `SERVER__PORT=59907`
（`CODEBUDDY_SERVICE_PROXY_URL` 那一套自用端口）。Spring 的宽松绑定把
`SERVER__PORT` 解释成 `server.port`，**优先级高于 application.yml**，于是 8080 被覆盖。

**修法**：显式再覆盖回去即可
```bash
export SERVER_PORT=8080 && ./mvnw -o spring-boot:run
```
`SERVER_PORT` 与 `SERVER__PORT` 是不同的 key，`_` 与 `__` 在 Spring 里语义不同
（单下划线是分隔符，双下划线是 `.`）。设前者能盖住后者。

### 🔴 4. `DEV_LLM_ENABLED` 已改 false

核心 A（agent 表）与基础 D（model_config）都已合入，临时通道必须关：
两个 `ModelConnectionProvider` 并存会让 `ObjectProvider.getIfAvailable()` 抛
`NoUniqueBeanDefinitionException`。真实链路是
`agent_version.model_config_id → model_config → AES 解密 apiKey`。

## 二、测试数据（全部走真实接口创建，不手写 SQL）

手写 SQL 的坑：`api_key_cipher` 是 AES-GCM 密文，手工造不出来（IV 随机、GCM 带认证标签，
密钥错一位就解不开）；`agent_config_snapshot.config_hash` 是 SHA-256；
BCrypt 口令哈希也必须由同版本实现生成。**所以一律走接口**。

### 账号
| 项 | 值 |
|---|---|
| 用户名 | `taoge@test.local` |
| 密码 | `Test1234` |
| userId | `40` |

### 模型（DeepSeek）
| 项 | 值 |
|---|---|
| modelConfigId | `2116150063409238018` |
| providerCode | `deepseek`（内置，`model_provider.id=1900000000000001001`）|
| modelName | `deepseek-v4-pro` |
| baseUrl | `https://api.deepseek.com/v1` |
| apiKeyPrefix | `sk-9****` |

⚠️ **`deepseek-v4-pro` 是推理模型**：思考走 `delta.reasoning_content`，
token 帧带 `reasoning:true`，思维链**不累加进 message.content**（已落库验证）。
`deepseek-chat` 是 `deepseek-flash` 的别名，别写成 `deepseek-pro`（不存在，上游 400）。

**连通性实测**：`POST /api/models/{id}/test` → `ok:true`、`latencyMs=1240`、`httpStatus=200`。
这一条同时证明了「加密→解密→拼 URL→打上游」整条链是通的。

### Agent
| 用途 | agentId | 状态 | 版本 id |
|---|---|---|---|
| ✅ 主用（已发布） | `2116150092622565378` | PUBLISHED | published=`2116150137098964993` / draft=`2116150092689674241` |
| 🔴 测 40903 | `2116150404913664001` | DRAFT（未发布） | draft=`2116150404913664002` |

主用 Agent 配置：systemPrompt 中文简洁回答 / temperature=0.7 / topP=1.0 /
maxTokens=8192 / **historyTurns=10**。
三路绑定（插件 / 工作流 / 知识库）**刻意全为空** → `extra.knowledgeEnabled=false`，
Python 侧不暴露 `knowledge_search` 工具，正好是「不需要知识库」的形态。

### 会话与消息（预置）
4 个会话 / 10 条消息 / 5 条 trace，全 `SUCCEEDED`。其中一个会话是**多轮**（2 问 2 答），
可用来测历史上下文：第 2 轮 `promptTokens` 从 114 涨到 124 → 历史确实带上了。

## 三、Apifox 该怎么配

### 先登录（token 只在 httpOnly Cookie，不在响应体里）
```
POST /api/auth/login
{"username":"taoge@test.local","password":"Test1234"}
```
🔴 Apifox 必须在**环境设置里开 Cookie 保存**（或手动从响应头 `Set-Cookie` 取
`access_token` 放进请求头 `Cookie`）。`Result` 的 `data` 里**没有 token 字段**，
这是刻意设计（httpOnly 防 XSS）。

### SSE 对话
```
POST /api/conversations/chat
{"agentId":"2116150092622565378","content":"用一句话介绍你自己"}
```
- 首轮**不传** `conversationId`（会话延迟创建，`start` 帧下发 id）；续聊必须带上。
- 字段是 **`content`**，不是 `message`。
- Apifox 对 `text/event-stream` 的展示支持一般，建议直接看原始响应流；
  或 `curl -N`。
- 7 类帧：`start` / `token` / `tool_call` / `tool_result` / `reference` / `error` / `done`。
  `token` 帧**可能带 `reasoning:true`**（推理模型的思考过程），前端应折叠展示、不计入正文。

### 其余可测接口
| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/conversations?page=1&pageSize=10` | 会话分页 |
| GET | `/api/conversations/{id}` | 会话详情 |
| PATCH | `/api/conversations/{id}` | 重命名（`{"title":"新标题"}`）|
| POST | `/api/conversations/{id}/archive` | 归档（**不幂等**，重复返 40400）|
| POST | `/api/conversations/{id}/restore` | 取消归档 |
| DELETE | `/api/conversations/{id}` | 彻底删除（**只删 conversation 一行，不级联**）|
| GET | `/api/conversations/{id}/messages?pageSize=10` | 消息分页（游标）|
| POST | `/api/conversations/chat/stop` | 中断（`{"conversationId":"...","traceId":"..."}`）|
| GET | `/api/traces?page=1&pageSize=10` | trace 列表 |
| GET | `/api/traces/{traceId}` | trace 详情 |

## 四、实测结果（端到端，非单测）

```
start  → conversationId=2116150259195154434, assistantSeq=2, traceId=fc082...
token  → reasoning:true ×N（思维链）
token  → reasoning 缺失（正文）
done   → model=deepseek-v4-pro, totalTokens=153, reasoningTokens=37,
         ttftMs=2174, durationMs=2188, finishReason=stop, degraded=false
```
落库核对：
- `conversation.title` = 首句前 30 字 ✅
- `message.seq` 1=USER / 2=ASSISTANT，`role` 大写 ✅
- `message.content` **只有正文**，思维链没混进去 ✅
- `agent_trace.status=SUCCEEDED`、`model_name`、`total_tokens`、`first_token_ms` 全对 ✅

多轮续聊：`promptTokens` 114 → 124，历史生效。

## 五、诊断副作用（不写下来下次必踩）

- **`runner.ps1` 里 `Get-ChildItem Env:` 会报「已添加了具有相同键的项」**——
  Windows 环境下确实存在重复环境变量名（大小写差异），PowerShell 5.1 会直接抛。
  用 `env | grep`（Git Bash）替代。
- **`curl -s ... | head -40` 会把 SSE 连接提前掐断** → 那一轮被记成 `FAILED`。
  想看完整个流就必须重定向到文件，别用 `head` 截。本次因此产生 1 条假失败记录，已清理。
- 判断「服务是否真起来」用 `curl --noproxy '*' http://127.0.0.1:8080/api/health`，
  **必须 `--noproxy '*'`**（本机有环境代理，不加返回 502，会误判成没启动）。
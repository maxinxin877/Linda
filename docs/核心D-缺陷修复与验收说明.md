# 核心 D 缺陷修复与验收说明

> 面向：朱涛（核心 E 负责人 / 联调方）
> 分支：`feature/v0.1/merge-preview`（测试分支），个人分支 `feature/v0.1/majunxin` 同步
> 时间：2026-11-05 ~ 11-08
> 对应反馈：`docs/44-核心D缺陷反馈-开放平台API与SDK.md`

---

## 一、缺陷反馈逐条修复情况

| 编号 | 问题 | 改法 | 状态 |
|---|---|---|---|
| **P0-1** | `knowledge/config/MybatisPlusConfig.java` 与 `config/MybatisPlusConfig.java` 同名同内容，Spring 启动抛 `ConflictingBeanDefinitionException` | 删除**重复的 `config/MybatisPlusConfig.java`**，保留作者 LinFen07 移过去的 `knowledge/config/` 版本（详见 §9.3） | 已修 |
| **P0-2** | 上游帧含空帧 / 思维链（`reasoning=true`）时，`toFrame` 返回 null 撞 Reactor 的 `map`，抛 `The mapper returned a null value` 并终止整条流。**真实上游 100% 失败** | `map` 改 `handle`，null 表示丢弃该帧；并把转换管道抽成 `toFrames()` 便于单测 | 已修 |
| **P1-1** | 上游业务码一律压成 `50201`，40400 变成「上游故障」 | 按 `ErrorCode.fromCode()` 映射，映射不到才降级 50201 | 已修 |
| **P1-2** | `agentId` 非数字时 `NumberFormatException` 被兜底成 `50000` | 入口先 `parseAgentId()`，非数字抛 `40000`；`/stream` 在写 SSE 头**之前**校验 | 已修 || **P1-3** | OpenAPI 缺 401/404/429/502/504 响应面与 `Retry-After`；`SseEmitter` 泄漏进 schema；缺安全方案 | 补 `components.responses` 5 个 + `Retry-After` 头 + `ApiKeyAuth` 安全方案；删 `SseEmitter`；流式 200 改 `string` | 已修 |
| **P2-1** | 后端 openapi 包无单测；SDK `mvn test` 跑出 `Tests run: 0` | 新增 5 个测试类 23 条用例；SDK 新增 3 个测试类 19 条；SDK 的 surefire 升到 3.2.5（Maven 默认 2.12 认不出 JUnit5） | 已修 |
| **P2-2** | 默认上游地址 `127.0.0.1:8081`，不设环境变量直接启动第一次调用必然 502 | 默认改 `http://127.0.0.1:8080`（上游入口在同一 Spring 应用内），独立部署用 `CORE_E_BASE_URL` 覆盖 | 已修 |
| **P2-3** | 注释里大量 HTML 标签与仪式感前缀 | `openapi` 包清零：HTML 标签 92 → 0，emoji 前缀 54 → 0（23 个文件） | 已修（仅 openapi 包） |

**P3 六条**（并发幂等、run 超时、`AgentSseFrame` 携带鉴权上下文、`schema.sql` 补 DDL、`ApiCallLogAspect` 空指针、`SseEmitter` 用 `@Hidden`）按反馈标注「不阻塞合并」未做。

### 1.1 远端在我这轮之后还有一次补充

`61b7f49`（zhutao-offer，11-05 23:15）比本轮修复（`f25274d`，11-05 22:15）晚一小时提交，落在同一分支上，对 `openapi` 包做了三处补充：

| 补充内容 | 与本轮修复的关系 |
|---|---|
| 新增 `common/ApiPathDomains`，把对外开放面与网页管理面的错误口径拆开 | 在 P1-1 的基础上更细化，**取代**了原来「参数错误一律 HTTP 200」的约定 |
| `GlobalExceptionHandler` 参数错误按域返回 400 或 200 | 同上，见 §2.4 |
| OpenAPI 补 `400` 响应声明、修订 `info.description` | 叠加在 P1-3 补的 5 个响应之上 |

**所以本轮 P1-1 / P1-3 的最终形态以 `61b7f49` 为准**，本文档已按最新实现核对过。

---

## 二、真实上游验证（本机跑通，非 Mock）

### 2.1 验证方式

在本机把整条链跑起来了：

```
对外 API（核心 D）  →  核心 E Java 编排  →  核心 E Python 运行时
                                          →  pgvector 真检索（真 topK、真 score）
                                          →  reference 帧
                                          → 核心 D 聚合透传
```

只有「模型那句回复」用本地 OpenAI 兼容假服务（没有百炼/DeepSeek key），**检索、引用、编排、SSE 全部是真实链路**。

### 2.2 验证结果

```
=== 场景1 同步 /run（真实上游）===
[PASS] /run 返回 code=0
[PASS] references 非空                3 条；score=0.0248 / 0.0199 / 0.0183
[PASS] toolCalls 含 knowledge_search  状态 SUCCESS
[FAIL] usage 有 token                total=0   ← 假模型不回报 token，见 §4

=== 场景2 流式 /stream（真实上游）===
帧统计: start:1 tool_call:1 tool_result:1 reference:3 token:57 done:1
[PASS] /stream 收到 start
[PASS] /stream 无 error 帧
[PASS] /stream 有 reference 帧
[PASS] /stream 以 done 结束
```

> `usage.totalTokens=0` 是**本地假模型不回报 token 用量**导致：E 侧统计到 0，D 侧如实透传。用真实模型时该字段正常（`docs/40` §11.4 记录为 `usage.total=1820`）。

### 2.3 顺带验证到的 D 侧行为

| 场景 | 结果 |
|---|---|
| 上游返回业务码 40400 | 对外 `HTTP 404 + code 40400`（P1-1 生效，未被压成 50201） |
| 账本 `api_call_log` | `response_status=404`、`error_code=40400` 一致；`upstream_trace_id` 有值且 ≠ 对外 `trace_id` |
| `agentId=abc` | `{"code":40000,"message":"agentId 必须是数字"}`（P1-2 生效）；**HTTP 状态见下方「两套错误口径」** |
| 51 条 messages | `{"code":40000,"message":"messages 最多 50 条（含 system）"}`；HTTP 状态同上 |
| QPS / 日配额超限 | `HTTP 429` + `Retry-After: 5587` + `code 42900` |

### 2.4 两套错误响应口径（以远端最新实现为准）

`61b7f49`（zhutao-offer，11-05 23:15）在我这轮修复**之后**提交，把错误响应按鉴权域拆成两套口径，OpenAPI 规范同步更新。**最终行为以这一版为准**：

| 域 | 路径 | 鉴权方式 | 参数错误 | 其它 |
|---|---|---|---|---|
| **对外开放面** | `/v1/agents/**`、`/v1/usage` | `Authorization: Bearer sk-xxx` | **HTTP 400** + `code 40000` | 401 / 404 / 429(+Retry-After) / 502 / 504 与 code 一致 |
| **管理面** | `/v1/api-keys/**`、`/auth/**` | 网页登录态（httpOnly Cookie） | **HTTP 200** + `code 40000` | 4xxxx 业务码一律 HTTP 200，客户端必须以 `body.code` 判断成败 |

> 这比原来「一律 HTTP 200」的约定更清晰：对外调用方可以靠 HTTP 状态快速分流，网页控制台不受影响。
> 域边界由 `common/ApiPathDomains.isApiKeyDomain()` 统一判定，避免散落各处。

**所以调 `/run`、`/stream` 时参数错误是 HTTP 400**；调 `/v1/api-keys/**` 时是 HTTP 200。两边 `body.code` 都是 `40000`。

---

## 三、自动化测试结果

| 范围 | 结果 |
|---|---|
| 后端全量 `mvn test` | **788 run / 0 failures / 58 errors / 18 skipped** |
| 其中 openapi 包新增 5 个测试类 | **23 条全过** |
| SDK `mvn test` | **19 run / 0 failures / 0 errors** |
| 后端编译 `mvn compile` | exit=0 |
| 前端 `tsc --noEmit` | exit=0 |
| 前端 `vite build` | `built in 20.24s` |

**那 58 个 error 全部是 `knowledge.acceptance.*`（核心 B 的知识库验收）**，根因是 `RagIntegrationTestBase` 静态初始化失败 → Testcontainers 要起 `pgvector/pgvector:pg16` 容器，本机 Docker 不可用。与核心 D 无关。

新增测试覆盖：

| 测试类 | 条数 | 锁住什么 |
|---|---|---|
| `ApiKeyAuthFilterTest` | 6 | 40100 / 40101 三态 + 合法放行的**正向对照** |
| `ApiKeyRateLimiterTest` | 4 | QPS 窗口边界与滚动恢复 |
| `ApiKeyServiceImplTest` | 6 | 幂等重放、跨用户隔离、**列表排除已撤销** |
| `HttpAgentRunServiceImplFrameTest` | 3 | **P0-2**：`reasoning:true` / 空帧 / 脏帧不抛错且不透传 |
| `AgentRunAggregatorTest` | 4 | **P1-1**：40400 → NOT_FOUND |
| `MinicozeClientHttpTest`（SDK） | 6 | 401 不重试、5xx 重试到成功、HTTP 200 但 `code≠0` 必须抛错 |
| `SseReaderTest` / `RetryPolicyTest`（SDK） | 8 / 5 | SSE 字节级解析、退避计算 |

---

## 四、环境侧的改动（对本机 / 对团队有用）

### 4.1 pgvector 0.8.1 自编译安装

pgvector 官方不发 Windows 预编译包，本机用 **VS 2022 + nmake** 自行编译安装：

```bat
call "C:\Program Files\Microsoft Visual Studio\2022\Community\VC\Auxiliary\Build\vcvars64.bat"
cd /d D:\anz\build\pgvector-0.8.1
nmake /F Makefile.win PGROOT=D:\anz\pg16\pgsql
nmake /F Makefile.win PGROOT=D:\anz\pg16\pgsql install
```

装好后：

```
D:\anz\pg16\pgsql\lib\vector.dll                    276,480 字节
D:\anz\pg16\pgsql\share\extension\vector.control
D:\anz\pg16\pgsql\share\extension\vector--*.sql       （36 个版本脚本）
```

验证：

```sql
CREATE EXTENSION vector;          -- CREATE EXTENSION
SELECT extversion FROM pg_extension WHERE extname='vector';   -- 0.8.1
SELECT '[1,2,3]'::vector <-> '[3,2,1]'::vector;                -- 2.8284271247461903
```

**效果：核心 E 的 Flyway 迁移（`CREATE EXTENSION vector`）不再失败，Flyway 42 条迁移全部应用通过、29 张表就绪，本机不再需要 Docker。**

### 4.2 一键验收脚本

```
scripts/verify-openapi.ps1
```

自动建 Key、跑同步 `/run` 与流式 `/stream`，核对 references 非空、插件被调用、无 error 帧、token 用量，最后出 PASS/FAIL 汇总表（退出码 0 = 全过）。

用法：

```powershell
powershell -ExecutionPolicy Bypass -File scripts\verify-openapi.ps1 `
    -BaseUrl http://<host>:8080/api `
    -AgentId 2117296136080928770 `
    -ToolCode get_weather
```

已有 key 时：`$env:MINICOZE_API_KEY='sk-xxxx'`。

---

## 五、另两项产品侧改动

### 5.1 撤销即删除

`ApiKeyServiceImpl.list` 增加 `status <> 'revoked'` 条件，**撤销后从列表消失**。

数据库行仍保留 —— `api_call_log` 引用了 `api_key_id`，物理删除会让历史调用记录失去归属，界面上按删除处理即可。

### 5.2 API 文档页改为对外文档站

原实现是内嵌 Knife4j 调试台，那是**内部自测用的**，外部调用方看不懂。改为：

```
左侧导航 7 项：快速开始 / 鉴权 / Agent 调用 / SSE 事件 / API Key 管理 / Java SDK / 错误码与限流
右侧正文  ：参数表 + 可一键复制的 curl 与 Java SDK 代码块
右上角    ：「在线调试」→ Knife4j（保留给内部自测）
```

---

## 六、顺带修掉的一个安全隐患

拉最新代码时发现：`.gitignore` 里的忽略规则在某次合并中被覆盖，`cookies.txt`（Netscape cookie jar，673 字节，**内含有效 JWT**）从「已忽略」变成「未跟踪」状态 —— 任何人一次 `git add -A` 就会把凭据提交进仓库。

已恢复规则（并加了注释说明为什么容易被合并覆盖）：

```
*.txt / cookies*.txt / body.json / login*.json / resp*.json / run_*.txt …
```

---

## 七、遗留与责任划分

| 事项 | 归属 | 状态 |
|---|---|---|
| 知识库验收 58 个 error | 核心 B | 需 Docker 或 pgvector 环境（本机已装 pgvector，但 Testcontainers 仍需 Docker） |
| `references` 非空的真实上游复跑 | 联调 | 本机已跑通（§2）；你那边用真实模型跑，`usage` 会有值 |
| 404/40400 在真实环境的可触发性 | 核心 E | D 侧透传已验证正确（§2.3）；但 E 的 dev 通道对任意 agentId 返回同一配置时，真实环境不一定能触发 404 |
| Docker Desktop 起不来 | 本机环境 | WSL2 报 `HCS_E_HYPERV_NOT_INSTALLED`；Windows 11 25H2（Build 26200，家庭版），功能齐全、hypervisor 在跑，判断为 Docker Store 版兼容问题。**不影响核心 D** |
| P3 六条工程项 | 核心 D | 按反馈标注不阻塞合并，未做 |

---

## 八、给你的三条请求

1. **用绑定知识库的 agentId 跑一次 `/run`**，把 `references` 与 `usage` 贴回来 —— 你的环境用真实模型，token 用量会是完整的。
2. **跑一次 `scripts/verify-openapi.ps1`**，输出即验收证据；退出码 0 表示全过。
3. **`api_call_log` 核对**：

```sql
SELECT id, response_status, error_code, upstream_trace_id, trace_id, duration_ms
FROM api_call_log ORDER BY id DESC LIMIT 5;
```

期望：`response_status=200`、`upstream_trace_id` 有值且与 `trace_id` 不同、`duration_ms` 合理。

---

## 九、对团队其他人的影响与前置依赖

这一节请务必同步给用这个分支的每一位同学，避免他们踩坑。

### 9.1 必须先具备的前置依赖：pgvector

**这不是我本机的问题，是分支本身的要求。**

`minicoze-server/src/main/resources/db/migration/V1.1.1__vector_index.sql` 里有：

```sql
CREATE EXTENSION IF NOT EXISTS vector;
```

Flyway 迁移跑到 V1.1.1 就要求数据库里能装 pgvector 扩展。**数据库没有 pgvector 的机器上，应用启动会直接失败**（Flyway 迁移报错），不是运行时才报错。

获取 pgvector 的三条路，任选其一：

| 方式 | 说明 |
|---|---|
| **Docker** | `pgvector/pgvector:pg16` 镜像自带扩展，最省事 |
| **自行编译** | pgvector 官方不发 Windows 预编译包，需 VS 2022 + nmake（我本机走的就是这条，详见 §4.1） |
| **已有环境** | 若团队有共用的 PostgreSQL + pgvector 实例，直接连过去即可 |

装好后自检：

```sql
CREATE EXTENSION IF NOT EXISTS vector;
SELECT extversion FROM pg_extension WHERE extname='vector';
```

### 9.2 启动前要确认的两个配置

```yaml
# minicoze-server/src/main/resources/application.yml
minicoze:
  core-e:
    mock: false                                          # 默认值，未改
    base-url: ${CORE_E_BASE_URL:http://127.0.0.1:8080}  # 本轮改动：原默认 8081
```

| 情况 | 要做什么 |
|---|---|
| 上游 E 跑在**同一个 Spring 应用内**（`POST /api/internal/agent/sdk-stream`） | 什么都不用改，默认 `8080` 就是本进程端口 |
| 上游 E **独立部署** | **必须显式设 `CORE_E_BASE_URL`**，指向 E 的真实地址 |

> ⚠️ 本轮把默认地址从 `8081` 改成 `8080`，原因是「不设环境变量直接启动，第一次调用必然 502」。
> 独立部署核心 E 的同学请务必设环境变量，否则会连到自己的 8080 上：
> ```powershell
> $env:CORE_E_BASE_URL='http://127.0.0.1:8081'
> ```
> 或 IDEA 的 Run Configuration → Environment variables 里加同名变量。

另外 `mock` 默认是 `false`（这是原有默认值，本轮未改动），意味着**没有上游 E 时调用 `/run` 会返回 502**，本地只做接口自测时需要把 `mock` 打开。

### 9.3 一个重复的配置类（拖别人一起修）

`MybatisPlusConfig` 在仓库里曾经**同时存在两份**：

```
minicoze-server/src/main/java/com/minicoze/server/config/MybatisPlusConfig.java
minicoze-server/src/main/java/com/minicoze/server/knowledge/config/MybatisPlusConfig.java
```

两份都定义了同名 Bean `mybatisPlusInterceptor`，Spring 启动时抛 `ConflictingBeanDefinitionException`，**应用起不来**。

**成因**（已核实到具体提交）：

| 提交 | 作者 | 动作 |
|---|---|---|
| `9f368f1` | — | 最初新增 `config/MybatisPlusConfig.java` |
| `70c0347` | LinFen07 | 把它 **rename** 到 `knowledge/config/`（注释里写明「本类本属基础层 config/，暂寄在 RAG 模块下，后期迁出」，另两个配置类 `ModelHttpClientConfig`、`SchedulingConfig` 也一并移了过去） |
| `2d4ff27` | **本分支作者** | **把 `config/MybatisPlusConfig.java` 又复制回来了一份** → 从此两份共存 |

**修复**：删除重复的 `config/MybatisPlusConfig.java`，保留 `knowledge/config/` 下作者的那份。两份的 Bean 方法体功能等价（都是 `setMaxLimit(100L)` + `addInnerInterceptor`），删除后**无功能损失**；同时三个配置类重新归位到同一目录。

> 现在 `config/` 下已无 `MybatisPlusConfig`，`knowledge/config/` 下三个配置类齐全。

**如果你本地还留着已删除那份的未提交改动，pull 时会冲突**，处理方式：

```powershell
git rm minicoze-server/src/main/java/com/minicoze/server/config/MybatisPlusConfig.java
git checkout --theirs .
```

或直接在 IDEA 里接受远端的删除。

### 9.4 其他会影响到你的行为变化

| 变化 | 影响 |
|---|---|
| 撤销的 API Key 不再出现在列表里 | 行为变化，符合预期；数据库行仍保留（`api_call_log` 要引用它） |
| API 文档页改为对外文档站形态 | 菜单入口不变，内容与交互变了 |
| `.gitignore` 恢复被合并覆盖的规则 | `cookies.txt`、`*.txt` 等重新被忽略；**如果你之前已经误提交过含 JWT 的 cookie，请单独清理历史** |
| 新增 `scripts/verify-openapi.ps1` | 纯新增，无副作用；参数默认值 `http://localhost:8080/api`，不含任何硬编码路径或密钥 |

### 9.5 不受本次改动影响的部分

我本机做的以下事情**只影响我这台机器**，其他人无需任何配合：

```
pgvector 编译安装（落在 D:\anz\pg16\pgsql）
Docker Desktop 安装、WSL 安装与回退
本机 PostgreSQL 的 minicoze / minicoze_e 两个库及其中数据
本机 node_modules 安装（package-lock.json 未被本轮改动）
本机跑的真实上游联调与验收过程
```

---

## 附：本次提交清单

```
f25274d  缺陷反馈 P0/P1/P2 修复 + 41 条单测
89d1fc6  撤销即删除 + API/SDK 菜单指向文档页
ff78e04  API 文档页改为对外文档站形态
4a2d577  左右双栏独立滚动，左侧导航常驻
0c6c7db  正文占满宽度，去掉右侧留白
587b9f0  恢复被合并覆盖的 .gitignore 规则；示例输出统一 UTF-8
dddb863  新增对外 API 真实上游验收脚本
（本次）fix(config): 删除重复的 MybatisPlusConfig，保留作者版本；补文档与前置依赖说明
```

个人分支 `feature/v0.1/majunxin` 与测试分支已同步到同一提交。

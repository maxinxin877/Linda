# AGENTS.md — miniCoze 项目指令

> 本文件被 DeepSeek Harness 在每个会话开始时自动注入系统提示。
> 只写**约束**，不写教程。深度细节一律去 `docs/` 查，见文末索引。

## 一、这个仓库是什么

miniCoze —— 类 Coze 的 AI 应用平台，monorepo，三端分离：

| 目录 | 技术 | 端口 | 说明 |
|---|---|---|---|
| `minicoze-web/` | React 18 + TS + Vite + antd 5 | 3000 | 前端 |
| `minicoze-server/` | Spring Boot 3.3.4 + Java 17 + MyBatis-Plus | 8080 | 后端，`context-path=/api` |
| `minicoze-ai/` | Python 3.12 + FastAPI + Uvicorn | 8000 | Agent 编排（ReAct） |
| `docs/` | Markdown | — | **27 份技术文档，先读再改** |

链路：浏览器 --SSE--> Java --POST /internal/agent/run--> Python --NDJSON--> Java --SSE--> 浏览器。

## 二、纪律红线（违反即回滚）

1. **只要文档、不动代码**。用户说「审查 / 梳理 / 分析 / 评估」= 只产出文档，不写业务代码。
2. **提交前必须先问**。不要自作主张 `git commit` / `git push`。
3. **不碰别人的模块**。`agent/` `knowledge/` `workflow/` `plugin/` `modelmanagement/` 归队友，
   要动先问用户。跨模块依赖只走**对方 Service 接口**或 HTTP，禁止直接引用对方的
   Mapper / Entity / ServiceImpl。
4. **已执行的 Flyway 脚本连注释都不能改**（checksum 含注释）。要改只能升版本号。
5. 批量正则改注释极危险 —— 改完必须 `git diff` 抽查 + 编译验证，别信「diff 很干净」。
6. 文件移动后 **package 必须同步改**。git 可能记成 `rename 100%`，diff 干净但编译炸。

## 三、后端硬约束（踩过坑，别再踩）

- `context-path: /api` → `@RequestMapping` **绝不能再写 `/api`**。过滤器判路径用 `getServletPath()`。
- **`message.seq` 绝不能删**。PG 的 TIMESTAMP 是微秒精度，连续调用会撞时钟导致排序乱。
  一次要分配多个用 `nextSeqs(id, count)`，并发有序靠 `requireActiveForUpdate` 锁会话行。
- **三段事务**：准备同事务 / **流式期间绝不开事务** / 终态同事务。PG `23505` → 业务码 `40901`。
- **`prepare()` 内绝不查工具**（行锁内等外部调用 = 长时间持锁）。三路并行只能在 `streamTo`：
  必须用 `traceExecutor`、`get(timeout)` 而非 `join()`、独立 `try` 而非 `allOf()`。
- **PG 方言**：`#{x} IS NULL` 必须写 `CAST(#{x} AS INTEGER|BIGINT|VARCHAR)`；
  jsonb 列必须 `CAST(... AS jsonb)`。纯单测测不出，只有真连库才炸。
- 历史轮数：「轮」= 2 条消息；`null` → 默认 **10**（不是 0）；**先过滤本轮再截断**。
- 代码风格：**不用 Lombok**、**不写 MyBatis XML**、DTO 用 `record`、Entity 手写 getter、
  耗时字段用 `Integer`（曾被 Long→String 搞坏）、ID 是 BIGINT → 内部 `Long`、浏览器出入参用**字符串**。
- 模型不可用 → **40401**。API Key 三兄弟（cipher/iv/fingerprint）**禁进出参**。

## 四、Python 硬约束

- `httpx` 必须 `trust_env=False`（本机有代理）。
- LLM 客户端**刻意不继承** `TraceAsyncClient`：厂商不认 traceId，也不能带 `X-Service-Token`。
- **缺 `baseUrl` 直接报错，绝不回落**（回落 = 打错服务商、泄露 Key 和钱）。
- 知识库检索失败**降级不抛异常**（`{"chunks":[], "available":False}`），别让整轮对话挂掉。
- 参数错误也走 **NDJSON error 帧**，不返回 HTTP 400。

## 五、SSE 字节级三条（改前端/改序列化前必读）

- 行分隔符是 **`\n`（LF）**，不是 `\r\n`。
- 帧格式 `data:{...}` + `\n\n`。
- `event:` 后**无空格** —— 是 `event:token`，用 `startsWith("event: ")` 会全部漏掉。
- `token` 帧字段名是 **`text`**（不是 `delta`）。思维链走同一个 `token` 事件 +
  `reasoning:true`，**不要新增第 8 类事件**。
- 共 **7 类**事件，`start` 由 Java 发。**中断不发 `done` 也不发 `error`**，靠流结束感知。

## 六、本机环境（每次启动都可能踩）

```bash
# Java：mvnw 前必须设 JAVA_HOME
export JAVA_HOME=/c/Users/zhuta/.jdks/ms-17.0.20.1

# 端口：WorkBuddy 宿主注入 SERVER__PORT=59907，会顶掉 8080
export SERVER_PORT=8080

# curl 必须绕代理，用 127.0.0.1
curl --noproxy '*' http://127.0.0.1:8080/api/health

# Python 依赖在 managed venv，不在系统 Python
C:/Users/zhuta/.workbuddy/binaries/python/envs/default/Scripts/python.exe
```

必填环境变量（缺了应用起不来）：
- `MODEL_API_KEY_AES_KEY` —— 合法 Base64 + **恰好 32 字节**。**一旦加密过就不能换**。
- `AGENT_INTERNAL_TOKEN` —— 缺失 fail-fast（有意设计，内部接口没有第二条认证路径）。
- `DEV_LLM_ENABLED` **必须 false**（两个 ModelConnectionProvider 并存会抛 NoUniqueBeanDefinition）。
- `ALIYUN_OSS_ACCESS_KEY_ID` / `ALIYUN_OSS_ACCESS_KEY_SECRET` —— **没有默认值**，
  `OssConfig` 是无条件 `@Configuration` + `@Bean OSS`，缺任一个就
  `Could not resolve placeholder` 整个上下文起不来（测试也一样）。
  本机放在 `.env.local`（已被 `spring.config.import` 加载、已 gitignore）。
  注意本机 User 环境变量里存的是 `OSS_ACCESS_KEY_ID/SECRET`，**名字对不上，不能直接用**。
  另外 `ALIYUN_OSS_ENDPOINT` 的代码默认值是杭州 `oss-cn-hangzhou`，本机实际用北京
  `oss-cn-beijing.aliyuncs.com` + bucket `minicoze`，必须显式覆盖。
- postgres 必须是 **pgvector 镜像**且 `vector` 扩展已用超级用户装过。

排查口诀：**报「上下文加载失败」但像断言不符 → 先翻 `Caused by` 最底层，八成是容器没起来。**

## 七、验证方法论（本项目踩过 5 次假绿）

- 防错测试最容易假绿：桩必须让缺陷**真能发生**；否定断言必须配一条「必须有 Y」的对照用例。
- 前端验收**不要用 `npm run build`**（本机 esbuild 必假失败）。判据 = `tsc --noEmit` + 真实渲染。
- 判「是否已 push」用 `git rev-parse` 比对两端 SHA，别信记忆里的状态。
- 合并前先查 ancestry（`git merge-base --is-ancestor`），`git merge-tree` 的冲突报告大量误报。

## 八、注释规范（`docs/27`）

注释写**为什么**和**坑在哪**，不写代码在做什么。

- 禁用 HTML 标签（`<p>` `<b>` `<li>` `<br>` 等）；分段用 ` *`，条目用 ` * - `。
- `/**` 缩进必须是 4 的倍数。
- 不写 `🔴` `⚠️` `✅` 这类仪式感前缀，不写 `=====` 分节线。
- 改完自查：
  ```bash
  grep -rn -E "</?(p|b|ul|li|h3|br|code|ol)>" minicoze-server/src --include=*.java | wc -l  # 必须 0
  ```

## 九、文档索引（改代码前先查这里）

| 文档 | 内容 |
|---|---|
| `docs/37-项目全景与DSH迁移指南.md` | **总入口**：全景、分工、迁移、路线图 |
| `docs/17-核心E开发规约速查.md` | 硬约束最全的速查表 |
| `docs/24-核心E对外接口文档-代码实现版.md` | 接口 + SSE 七类帧真实字节 |
| `docs/19-核心E配置装配改造方案.md` | 配置与 Bean 装配 |
| `docs/08-后端包结构与命名规范.md` | 包结构、命名、依赖方向 |
| `docs/27-注释规范.md` | 注释规则 |
| `docs/36-Apifox对话模块测试数据与本地环境修复.md` | 起服务 + 测试数据 |
| `docs/35-humei分支合并结果与遗留问题反馈.md` | 已知遗留缺陷（交出去的） |

## 十、当前状态

- 后端测试 **663 run / 0 fail / 0 error / 18 skip**（2026-11-05 于 `f25274d` + 对外状态码口径修复后实测）。
- 已合入的分支：基础 A 鉴权二期（token_version / refresh_jti / 邮箱唯一）、基础 B 文件服务 + OSS、
  模型管理、知识库切片写接口、王凝版 UI；UI 取王凝版。核心 D 开放平台（API Key / `/v1/agents/**`）已并入
  `merge-preview`，其 P0/P1/P2 缺陷已在 `f25274d` 修复，详见 `docs/44`。
- **对外 API 状态码口径**（2026-11-05 定案，别再各写一套）：
  API Key 域（`/v1/agents/**`、`/v1/usage`）用真实 HTTP 语义，4xxxx 参数错返回 **400**；
  JWT 域（`/v1/api-keys/**`、`/auth/**` 及所有内部接口）维持项目约定，4xxxx 返回 **200** + `body.code`。
  路由域判定统一在 `common/ApiPathDomains`，鉴权过滤器、限流过滤器、Security 链、异常处理器四处共用。
- **已知未修**（不要当新缺陷重复上报）：
  1. 知识库归属绕过（安全，能绑别人的库）
  2. `getKnowledgeBindings` 复用 `selectActive` → 停用绑定永不出现在 GET
  3. `KnowledgeNodeExecutor:49` 写死 `agentId=1001L` + 静默回落 → 越权检索
  4. 文件服务三处：桶私有但只存裸 URL（前端打不开）、`DELETE /upload/files/{id}` 不删 OSS 对象、
     `GET /upload/files` 用 `selectList(null)` 全员可见
     —— 已实测复现（知识库登记必失败 502/403），A 方案（按 fileId 用服务端凭据直读）设计见 `docs/45`
- **已消解，别再报**：`getAllActive*` 越权查询接口已随 `b8e3134` 整体移除（改为按绑定 id 批量取），
  原先「不过滤 created_by」的问题不复存在。
- **已定案，别再报**：会话彻底删除**刻意不级联**（message / agent_trace 故意保留供长期观测）；
  前端文案必须是「已从列表移除」。
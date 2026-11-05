# 核心 D 缺陷反馈：开放平台 API 与 Java SDK 合并后验证报告

> 编写时间：2026-11-05
> 验证人：核心 E（`feature/v0.1/zhutao` / `merge-preview` @ `3c878a3`）
> 发现方式：拉取 `3c878a3`（核心 D 合入）后，对 `openapi/` 包与 `sdk/java` 做真实链路实测
> 涉及代码：`openapi/` 30 个类、`sdk/java/minicoze-sdk-java` 16 个类、`docs/核心D-OpenAPI.json`、`V1.3.0`/`V1.3.1`
> 我方是否改动：**没有动 `openapi/` 与 `sdk/` 任何文件**。验证时曾临时移出一个重复配置类做定位，完成后已原样还原，工作区干净

## 一、总览

| 编号 | 级别 | 现象 | 一句话根因 | 位置 |
|---|---|---|---|---|
| P0-1 | 阻断 | 应用启动失败，631 个用例里 60 个上下文加载崩溃 | 两个同名 `@Configuration`，简单类名撞车 | `config/MybatisPlusConfig.java` 与 `knowledge/config/MybatisPlusConfig.java` |
| P0-2 | 阻断 | 真实上游下对外 API 100% 失败（同步 502、流式 error 帧） | `toFrame` 返回 `null`，喂给了 Reactor 的 `map` | `HttpAgentRunServiceImpl.java:87`、`:121-189` |
| P1-1 | 高 | 上游「agent 不存在(40400)」对外变成 502/50201 | 聚合器把上游业务码一律压成 `UPSTREAM_ERROR` | `AgentRunController.java:480` |
| P1-2 | 中 | `agentId` 非数字返回 HTTP 500/50000 | `Long.parseLong` 在 `buildBody` 里裸抛 | `HttpAgentRunServiceImpl.java:108` |
| P1-3 | 中 | OpenAPI 规范只声明 200，错误面全缺 | 规范只描述正常路径 | `docs/核心D-OpenAPI.json` |
| P2-1 | 中 | 后端 `openapi` 0 个单测；SDK `mvn test` 跑 0 个用例 | 校验脚本是 `main()` 程序，surefire 扫不到 | `openapi/**`、`sdk/.../test/**` |
| P2-2 | 中 | 不设环境变量时首次调用必 502 | 默认上游地址指向 `:8081`，而接口在同一应用 `:8080` | `application.yml:205` |
| P2-3 | 低 | 注释违反 `docs/27` | 92 行 HTML 标签、54 行 `🔴/⚠️` | `openapi/**` |
| P3 | 提示 | 性能与工程观测 | 见第十节 | — |

**结论**：核心 D 的功能骨架是成立的（鉴权、限流、幂等、轮换、账本、跨用户隔离、SSE 帧格式全部实测通过，见第十一节），但上面两个 P0 让「合并后既起不来、也调不通」，且现有测试**一个都没覆盖到**，属于典型的「本地 mock 全绿」。

> **更新（2026-11-05 22:15）**：本表全部 P0/P1/P2 已由 `f25274d` 修复并逐条实测通过，
> 详见第十四节核验记录。第二节到第九节保留原始定位过程，作为后续回归的依据，**不要再按它改代码**。
> 唯一未闭环的是 P1-2 的「HTTP 状态码口径」，已独立成第十五节讨论。

## 二、P0-1：重复的 `MybatisPlusConfig` 导致应用无法启动

### 现象

`mvnw test` 结果：

```
Tests run: 631, Failures: 0, Errors: 60, Skipped: 18
BUILD FAILURE
```

报错全是 `ApplicationContext failure threshold (1) exceeded`，看着像「一堆用例断言不符」，实际最底层是：

```
org.springframework.context.annotation.ConflictingBeanDefinitionException:
Annotation-specified bean name 'mybatisPlusConfig' for bean class
[com.minicoze.server.knowledge.config.MybatisPlusConfig]
conflicts with existing, non-compatible bean definition of same name and class
[com.minicoze.server.config.MybatisPlusConfig]
```

### 根因

两个类同名、同注解、同内容，且**都靠组件扫描注册**（全仓库没有任何 `import` 引用它们）：

| 文件 | 来源 |
|---|---|
| `server/config/MybatisPlusConfig.java` | 核心 D，2026-10-28 `2d4ff27` |
| `server/knowledge/config/MybatisPlusConfig.java` | RAG，`70c0347`「配置类移出基础层，暂归知识库模块」 |

两者方法体逐行一致，都只注册 `PaginationInnerInterceptor(DbType.POSTGRE_SQL)` + `setMaxLimit(100L)`。

Spring 默认 bean 名取类的简单名（首字母小写），两个 `MybatisPlusConfig` 落在不同包但名字相同，容器解析配置类时直接拒绝启动。

### 影响面

- **不是只有测试挂**：`java -jar` 同样起不来，任何人 clone 当前分支都无法启动服务；
- CI、新检出环境、Docker 镜像全部受阻。

### 定位证据

把 `knowledge/config/MybatisPlusConfig.java` 移出源码树后重跑：

```
Tests run: 631, Failures: 0, Errors: 0, Skipped: 18
BUILD SUCCESS
```

移除这一处即全绿，说明这是唯一阻塞，不是连环故障。（验证后已还原文件。）

### 修复建议

**删除 `minicoze-server/src/main/java/com/minicoze/server/knowledge/config/MybatisPlusConfig.java`**，保留 `server/config/` 那份。

理由：

1. `docs/08-后端包结构与命名规范.md` 规定配置类归 `config/`，不按业务模块分散；
2. 保留的那份自带注释「后续要注册别的插件请追加到本类，**不要另建配置类**」——撞车正是这条约定被违反；
3. 知识库模块的注释自己写着「暂归知识库模块」，本就是临时安排；
4. 删掉后 `Interceptor` 行为完全不变（两份实现逐行相同）。

如果不便删除，**次选**是给知识库那份显式改 bean 名（`@Configuration("knowledgeMybatisPlusConfig")`），但这会留下两个注册同一 `MybatisPlusInterceptor` 的类，将来必然出现「到底哪个生效」的困惑，不推荐。

### 验证

```bash
cd minicoze-server
./mvnw clean test          # 期望 631 run / 0 fail / 0 error
java -jar target/minicoze-server-0.1.0-SNAPSHOT.jar   # 期望正常启动
```

## 三、P0-2：`toFrame` 返回 `null` 撞上 Reactor `map`，真实上游 100% 失败

### 现象

用真实 API Key 调同步接口：

```
POST /api/v1/agents/{agentId}/run
→ HTTP 502
{"code":50201,"message":"上游执行失败：The mapper
 [com.minicoze.server.openapi.service.impl.HttpAgentRunServiceImpl$$Lambda$1646/...]
 returned a null value."}
```

流式接口更隐蔽——响应头已提交，改不了状态码：

```
POST /api/v1/agents/{agentId}/stream
→ HTTP 200, text/event-stream
→ data:{"code":50201,"message":"上游执行失败：The mapper [...] returned a null value."}
```

SDK 侧看到的是 `http=200 code=50201`，调用方很难理解发生了什么。

### 根因

`HttpAgentRunServiceImpl.java:87-88`：

```java
.bodyToFlux(new ParameterizedTypeReference<ServerSentEvent<String>>() {})
.map(evt -> toFrame(evt.event(), (String) evt.data(), refIndex))
.filter(f -> f != null)      // ← 永远执行不到
```

而 `toFrame()`（`:121-189`）有四个分支**故意返回 `null`**：

| 行 | 条件 | 语义 |
|---|---|---|
| 122 | `data == null \|\| data.isEmpty()` | 空帧（心跳注释等） |
| 129 | JSON 解析失败 | 脏帧 |
| 153 | `reasoning == true` | **思维链，不能拼进正文** |
| 187 | 未知事件类型 | 丢弃 |

Reactor 的 `map` 契约是「**不允许返回 null**」，一旦为 null 立即抛 `NullPointerException: The mapper returned a null value`，然后被 `.onErrorResume(e -> mapError(...))` 转成 `50201` 错误帧——整轮调用直接失败。

**`.filter(f -> f != null)` 写在 `.map` 之后是无效的**：`map` 先抛，stream 已经终止。

### 触发条件是常态，不是边界

抓取上游 `POST /api/internal/agent/sdk-stream` 的原始字节：

```
event:start
data:{"code":0,"message":"ok","data":{"type":"start","data":{...}}}

event:token
data:{"code":0,"message":"ok","data":{"type":"token","data":{"text":"你","reasoning":true}}}
event:token
data:{"code":0,"message":"ok","data":{"type":"token","data":{"text":"好","reasoning":true}}}
...
```

单轮实测帧统计（71 帧）：

| 事件 | 数量 | 备注 |
|---|---|---|
| `start` | 1 | — |
| `token` | 69 | 其中 **`reasoning:true` 45 帧**、`reasoning:false` 24 帧 |
| `done` | 1 | — |
| 空 data 帧 | 0 | 本次 15s 内未出现心跳 |

本项目 dev 配置的 `deepseek-v4-pro` 是推理模型：先吐 45 帧思维链，再吐 24 帧正文。**第一帧思维链就撞上 `return null`**，后面的正文根本没机会发出来——所以只要接真实模型，对外 API 就不可用。

注意这不是「偶发边界」：45/69 的占比说明思维链是这类模型的常态输出，不是个别厂商的怪癖。

### 为什么之前没发现

作者验证走的是 `minicoze.core-e.mock=true`：

- `MockAgentRunServiceImpl` 造帧时不发 `reasoning`，空 data 也不会出现，`toFrame` 永远不返回 null；
- 我切到 mock 模式复测，同步/流式**全部正常**（start → 48×token → tool_call → tool_result → reference → done）。

这是本次最典型的「mock 掩盖真实约束」。

### 修复建议

**方案 A（推荐，改动最小）**：把 `map` + `filter` 换成 `handle`：

```java
// 上游帧里有空帧、思维链、未知类型，toFrame 用 null 表示丢弃；
// 而 Reactor 的 map 不允许返回 null（会抛 "mapper returned a null value"），
// 用 handle 才能表达「这一帧不要」。filter 必须在这里做，写到 map 后面是死代码。
.handle((evt, sink) -> {
    AgentSseFrame f = toFrame(evt.event(), (String) evt.data(), refIndex);
    if (f != null) {
        sink.next(f);
    }
})
```

**方案 B**：`flatMap(f -> f == null ? Flux.empty() : Flux.just(f))`，语义等价但多一层装箱。

**方案 C**：让 `toFrame` 返回 `Optional<AgentSseFrame>`，`flatMap` 摊平。可读性最好，但要改动方法签名与所有 return，改动面更大。

附带要求：

1. 删掉 `.filter(f -> f != null)`，否则会误导后来人以为 null 已被处理；
2. `toFrame` 的 javadoc 已写「@return null 表示丢弃」，实现与注释是自洽的，**不要**改成「返回空帧」，空帧会让客户端把思维链当正文；
3. 建议补一条回归用例（见 P2-1），入参里必须包含 `reasoning:true` 的 token 帧。

### 验证

真实上游（`minicoze.core-e.mock=false`）下：

```bash
# 同步：期望 200 + content 非空
curl --noproxy '*' -X POST http://127.0.0.1:8080/api/v1/agents/{id}/run \
  -H "Authorization: Bearer sk-xxx" -H "Content-Type: application/json" \
  -d '{"messages":[{"role":"user","content":"你好"}]}'

# 流式：期望收到 start → token... → done，且无 error 帧
curl --noproxy '*' -N -X POST http://127.0.0.1:8080/api/v1/agents/{id}/stream \
  -H "Authorization: Bearer sk-xxx" -H "Content-Type: application/json" \
  -d '{"messages":[{"role":"user","content":"你好"}]}'
```

## 四、P1-1：上游业务码被压平成 50201

### 现象

Agent 不存在时：

```
期望：HTTP 404  {"code":40400,"message":"资源不存在"}
实际：HTTP 502  {"code":50201,"message":"上游执行失败：上游返回40400:资源不存在"}
```

### 根因

`AgentRunController.java:474-481`：

```java
case "error" -> {
    upstreamTraceId = node.path("traceId").asText(upstreamTraceId);
    int code = node.path("code").asInt(ErrorCode.UPSTREAM_ERROR.getCode());
    String message = node.path("message").asText("上游执行失败");
    // 上游业务码被塞进 message 文本，对外一律报 50201
    throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "上游返回" + code + ":" + message);
}
```

上游（`HttpAgentRunServiceImpl.mapError`）**已经正确保留了原始码**（`40400`），是聚合器在最后一步把它丢了。

### 影响

- 调用方无法区分「agent 不存在（不可重试）」和「上游挂了（可重试）」；
- SDK 的 `RetryPolicy` 依赖 `httpStatus` 判定可重试性，现在所有上游错误都表现成 502，可能被无意义重试；
- 排障只能靠正则从 message 里抠数字。

### 修复建议

保留上游业务码，仅在「上游码不可映射」时降级为 50201：

```java
case "error" -> {
    upstreamTraceId = node.path("traceId").asText(upstreamTraceId);
    int upstreamCode = node.path("code").asInt(0);
    String upstreamMessage = node.path("message").asText("上游执行失败");
    // 上游的业务码（40400/44001/…）保留了「谁的错」这一信息，直接压成 50201
    // 会让调用方分不清「不可重试的 404」和「可重试的上游故障」。
    ErrorCode mapped = ErrorCode.fromCode(upstreamCode);
    throw new BusinessException(mapped != null ? mapped : ErrorCode.UPSTREAM_ERROR, upstreamMessage);
}
```

注意 `ErrorCode.fromCode` 若已存在请复用；若无，需按码值反查（`GlobalExceptionHandler:55` 已经在用这个方法，可直接沿用）。

### 验证

| 场景 | 期望 |
|---|---|
| agentId 不存在 | HTTP 404，`code=40400` |
| 上游不可达 | HTTP 502，`code=50201` |
| 上游超时 | HTTP 504，`code=50401` |

## 五、P1-2：`agentId` 非数字返回 500

### 现象

```
POST /api/v1/agents/abc/run → HTTP 500 {"code":50000,"message":"服务器内部错误"}
```

### 根因

`HttpAgentRunServiceImpl.java:108`：

```java
body.put("agentId", Long.parseLong(agentId));
```

`NumberFormatException` 无人处理，落到全局兜底 → `INTERNAL_ERROR(50000)`。

### 修复建议

在 Controller 入口（`run` 与 `stream` 都要，且要在 `writeSseHeaders` 之前）统一解析：

```java
private long parseAgentId(String agentId) {
    try {
        return Long.parseLong(agentId);
    } catch (NumberFormatException e) {
        // 路径变量非法属于调用方问题，报 40000；落到兜底会变成 50000，
        // 让调用方误以为是服务端故障并可能触发重试。
        throw new BusinessException(ErrorCode.PARAM_INVALID, "agentId 必须是数字");
    }
}
```

### 顺带说明（**不是缺陷，但文档要写清**）

`PARAM_INVALID(40000)` 的 `httpStatus` 在 `ErrorCode` 里就定义为 **200**（`ErrorCode.java:21`），所以「参数校验失败返回 HTTP 200 + code 40000」是**项目既有约定**，本项目内并不是错误。但对**对外 API** 来说这是反直觉的：

- 外部调用方习惯「HTTP 200 = 成功」，若只看状态码会把失败当成功；
- 而 401/404/429/502 又用了真实状态码，形成「部分错误靠状态码、部分靠 body」的双轨。

建议二选一并在 `docs/核心D-OpenAPI.json` 与 SDK README 里**显式写明**：

1. **保持现状**（推荐，改动小）：明确约定「先看 body.code，200 也可能失败」，SDK 已按此实现；
2. 对外 API 单独把 `PARAM_INVALID` 映射成 HTTP 400，内部接口保持 200。

## 六、P1-3：OpenAPI 规范只声明了 200

### 现状

`docs/核心D-OpenAPI.json` 共 18 个操作，**每一个的 `responses` 都只有 `200`**：

```json
"/v1/agents/{agentId}/run": {
  "post": {
    "responses": { "200": { ... } }
  }
}
```

全文检索结果：

| 应出现 | 实际情况 |
|---|---|
| `40000`/`40100`/`40101`/`40400`/`42900`/`50201` | 一个都没有 |
| `Retry-After` 响应头 | 未声明 |
| `401`/`404`/`429`/`500`/`502` 响应 | 未声明 |
| `Idempotency-Key` 请求头 | 仅在描述文本里提到，未进 `parameters` |

另外 `components.schemas` 里混进了 Spring 内部类型 `SseEmitter: {timeout}`，属于生成器泄漏。

**好的部分**：Body schema 是准的——`RunResponseVO`、`ApiKeyVO`、`PageResponseVO`、`UsageVO`、`ToolCallVO` 与实际返回字段逐一吻合，无需改动。

### 影响

按此规范生成的客户端会认为「接口永远只返回 200」，于是在 401/429 时拿到空 body 或解析失败，且不会按 `Retry-After` 退避。

### 修复建议

补 `components.responses` 并在各操作里引用：

```json
"components": {
  "responses": {
    "Unauthorized": {
      "description": "缺少 / 格式错误 / 无效的 API Key",
      "content": { "application/json": { "schema": { "$ref": "#/components/schemas/ResultVoid" } } }
    },
    "RateLimited": {
      "description": "超出 QPS 或日配额",
      "headers": {
        "Retry-After": { "schema": { "type": "integer" }, "description": "建议重试的秒数" }
      },
      "content": { "application/json": { "schema": { "$ref": "#/components/schemas/ResultVoid" } } }
    },
    "UpstreamError": { "description": "核心 E 不可用或超时" }
  }
}
```

并在 `/v1/agents/**`、`/v1/api-keys/**` 的 responses 里挂上 `401`、`404`、`429`、`502`、`504`；`POST /v1/api-keys` 补 `Idempotency-Key` 请求头参数；删除 `SseEmitter` schema。

最后附一张**错误码表**（码值 / HTTP / 含义 / 是否可重试），这是 SDK 使用者最需要的一页。

## 七、P2-1：两处「假绿」

### 后端 `openapi` 包零单测

```
openapi 主代码文件：30
openapi 单测文件：0
```

631 个用例没有一个覆盖开放平台模块。限流窗口、日配额计数、幂等去重、SSE 转发、错误降级全靠手测。

**建议最小用例集**（6 条，都能用纯单测 + MockMvc 覆盖，不需要真库）：

1. `ApiKeyAuthFilter`：缺头 → 401/40100；格式错 → 401/40100；未知 key → 401/40101；**合法 key 放行且把 userId 写进上下文**（否定断言必须配正向对照）；
2. `ApiKeyRateLimiter`：QPS 窗口边界（第 N+1 次拒绝、窗口滚动后恢复）；
3. `ApiKeyServiceImpl`：同 `Idempotency-Key` 两次 → 同 id 且第二次不返回明文；
4. `ApiKeyServiceImpl`：跨用户读/改/删/轮换 → 404；
5. **`HttpAgentRunServiceImpl`：上游帧含 `reasoning:true` 的 token 与空 data 时，不得抛错，且不把这些帧透传给客户端**（直接锁住 P0-2）；
6. `AgentRunController.RunAggregator`：error 帧 `code=40400` → 抛 `NOT_FOUND` 而非 `UPSTREAM_ERROR`（锁住 P1-1）。

### SDK 模块 `mvn test` 跑的是空气

```
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0 -- in com.minicoze.sdk.SmokeTest
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

`SmokeTest` / `RateLimitCase` 都是 `public static void main` 程序，surefire 扫到类但没有测试方法，于是「BUILD SUCCESS」什么都没验证。且两者：

- `AGENT_ID` 硬编码 `"100"` / `"123"`；
- `baseUrl` 硬编码 `http://localhost:8080/api`；
- 依赖人手设 `MINICOZE_API_KEY`。

**建议**：

1. 把两个脚本移到 `src/main/java/.../example/`（它们本质是示例程序，放进 `src/main` 才诚实），或改名 `*IT.java` 由 failsafe 管理；
2. 补真正可自动化的单测：`SseReader` 的**字节级**用例——LF 分隔、`event:` 后无空格、`data:` 后无空格、多行 data、`\r\n` 兼容、UTF-8 中文不被截断；`RunResponse` 解析（`code!=0` 时抛异常）；`RetryPolicy` 计算（429/5xx 重试、401 不重试）；
3. 端到端脚本改成 JUnit + `@EnabledIfEnvironmentVariable(named="MINICOZE_E2E", matches="true")`，默认跳过但可一键跑，不靠人记得。

补充：作者手写的 `SmokeTest` 逻辑本身是对的，我用自建驱动按同样顺序调过——`run` / `stream` / 401 错误透出 / 429 退避重试全部正常（见第十一节）。问题只在「不能被 CI 自动执行」。

## 八、P2-2：默认上游地址指向不存在的服务

`application.yml:205`：

```yaml
core-e:
  base-url: ${CORE_E_BASE_URL:http://127.0.0.1:8081}
```

而核心 D 要调的 `POST /api/internal/agent/sdk-stream` **就在同一个 Spring 应用**（`:8080`）里。不设环境变量直接启动，第一次调用必然：

```
HTTP 502  {"code":50201,"message":"上游执行失败：Connection refused: /127.0.0.1:8081"}
```

我已确认把 `CORE_E_BASE_URL` 设为 `http://127.0.0.1:8080` 即可自调用打通。

**建议**：默认值改 8080（与 `server.port` 一致），或改为必填并在 `StartupConfigValidator` 里 fail-fast，附一句注释说明「默认自调用，独立部署核心 E 时覆盖」。

顺带：`minicoze.core-e.mock` 默认 `false`，本地没有真实大模型 Key 时，第一次调用会是上游错误而非明确提示——建议本地 `.env.local` 显式写 `minicoze.core-e.mock=true`，并在 `docs/15-本机直启配置说明.md` 里补一行。

## 九、P2-3：注释规范（`docs/27`）

`openapi/` 包内统计：

| 项 | 数量 | 规范要求 |
|---|---|---|
| HTML 标签（`<p>` `<b>` `<code>` …） | **92 行** | 0 |
| 仪式感前缀（`🔴` `⚠️` `✅`） | **54 行** | 0 |
| 全仓库累计 HTML 标签 | **711 行** | 0 |

典型样本（`ApiKeyAuthFilter.java:34-40`）：

```java
* <p>只拦 API Key 域：<code>/v1/agents/**</code>、<code>/v1/usage</code>。
* 🔴 <b>绝不能用 <code>/api/v1/**</code> 一刀切</b>：会误伤 JWT 域的
```

内容写得很好——把「为什么不能用 `/api/v1/**` 一刀切」讲清楚了，这正是 `docs/27` 想要的「写坑在哪」。**只需换格式**：

```java
* 只拦 API Key 域：/v1/agents/**、/v1/usage。
* 不能用 /api/v1/** 一刀切：会误伤 JWT 域的三组接口（见下）。
```

自查命令：

```bash
grep -rn -E "</?(p|b|ul|li|h3|br|code|ol|pre)>" minicoze-server/src --include=*.java | wc -l   # 必须 0
grep -rn -E "🔴|⚠️|✅" minicoze-server/src --include=*.java | wc -l                            # 必须 0
```

## 十、P3：工程观测项（不阻塞合并，供二期决定）

1. **日配额每请求一次 COUNT**：`ApiKeyRateLimiter.isDailyQuotaExhausted` → `countTodayUsed` 查询一次 `api_call_log`。有 `idx_call_log_key_created` 兜底，当前量级无感；量大后建议改成 Redis 计数或按小时预聚合。
2. **账本同步双写**：`ApiCallLogAspect` 先 insert 占位行、请求结束再 update，均在请求线程上。流式请求的 update 在 SSE 回调里做（已正确处理），但同步路径是两次写库，建议评估异步化。
3. **`api_call_log` 挂了 8 个索引**：`api_key_id+created_at`、`user_id+created_at`、`request_id`、`trace_id`、`upstream_trace_id`、`created_at`、`created_at(partial>=400)`、主键。写放大明显，建议按实际查询频次砍掉 `idx_call_log_request_id` 或 `idx_call_log_upstream_trace`（这两个更像「排障用」，可改为按需建）。
4. **`qpsWindows` 不淘汰**：`ConcurrentHashMap<Long, Deque<Long>>` 每个 key 一个窗口，key 撤销后也不清理，长期运行会缓慢涨内存。建议加定时清理或改用 Guava/Caffeine 的 `expireAfterAccess`。
5. **QPS 是进程内存态**：多实例部署时每台各自计数，实际 QPS 是 `limit × 实例数`。若要走多实例，需换集中式计数。
6. **`V1.3.1` 幂等唯一索引**：`idempotency_key` 唯一约束是全局还是 `(user_id, idempotency_key)`？当前实现同 key 二次请求返回同一 id 且不重发明文（实测通过），但请确认约束口径与「不同用户用同一 idempotency-key」时的行为，避免跨用户互相顶掉。
7. **`SseEmitter.timeout` 泄漏进 OpenAPI**：加 `@Hidden` 或从生成器排除。

## 十一、已验证正常的部分（避免重复排查或误改）

以下全部为本轮真实调用实测，**不是看代码推断**：

| 项 | 实测结果 |
|---|---|
| 缺 `Authorization` | HTTP 401 / `40100`，提示准确 |
| 格式错（无 `sk-` 前缀） | HTTP 401 / `40100` |
| 格式对但 key 不存在 | HTTP 401 / `40101` |
| 撤销后调用 | HTTP 401 / `40101`，即时失效 |
| 轮换 | 旧 secret 立即 401，新 secret 正常 |
| 幂等 | 同 `Idempotency-Key` 两次 → 同 id，**第二次不返回明文** |
| 跨用户隔离 | B 读/改/删/轮换 A 的 key 全部 404，列表为空（**没有**核心 A 那类归属绕过） |
| QPS 限流 | 超限 HTTP 429 / `42900` + `Retry-After: 1` |
| 日配额 | `dailyLimit=1` 第二发 429，文案「日调用配额已用尽」与 QPS 区分 |
| 账本 | `response_status`/`error_code`/`duration_ms`/`total_tokens`/`upstream_trace_id`/`trace_id` 全部落库，429 也记 |
| SSE 帧格式 | `event:start`（无空格）、`data:{...}`（无空格）、LF 分隔 —— 符合项目铁律 |
| mock 全链路 | start → 48×token → tool_call → tool_result → reference → done，同步 `usage` 完整 |
| SDK 客户端 | 自定义 traceId 校验生效；401 透出 `http/code/traceId`；429 按 `RetryPolicy` 退避后成功；流式回调计数正确 |
| 前端 | `ApiKeysPage` / `ApiTryPage` / `ApiDocPage` 三页 `tsc --noEmit` 零错误 |
| 迁移 | `V1.3.0`/`V1.3.1` 在存量库与全新空库均可应用，索引齐全 |

`upstream_trace_id` 只在账本里出现、不对外暴露——这是**有意的**（对外只有 `traceId`），不算缺陷。

## 十二、验收清单

原始要求提出时全部为未勾选；`f25274d` 之后逐条实测结果如下（证据见第十四节）：

- [x] `mvnw test` → **653** run / 0 fail / 0 error（原计划 631，新增 22 个用例后为 653）
- [x] `java -jar` 可正常启动（不需要额外的 `core-e` 实例）
- [x] 真实上游 + `minicoze.core-e.mock=false`：`/run` 返回 200 且 content 非空（实测 33 字，usage 完整）
- [x] 真实上游：`/stream` 收到 `start:1 / token:24 / done:1`，无 `error` 帧
- [x] 上游含 `reasoning:true` 时，思维链**不进正文**，且不报错（45 帧思维链被丢弃，24 帧正文保留）
- [x] `agentId=abc` → 40000（不再 50000）——但 HTTP 仍是 200，口径见第十五节
- [x] agent 不存在 → 404 / 40400（不再 502 / 50201）
- [x] 上游不可达 → 502 / 50201；上游超时 → 504 / 50401（代码路径 + 单测覆盖，未单独构造断网场景）
- [x] `docs/核心D-OpenAPI.json` 覆盖 401/404/429/502/504 与 `Retry-After`（JSON 合法，`SseEmitter` 泄漏已清）
- [x] `openapi` 包新增 22 个用例，其中帧处理 3 条、聚合器 4 条，正好锁住 P0-2 与 P1-1
- [x] SDK 模块 `mvn test` 从 `Tests run: 0` 变为 **19**
- [ ] 注释自查：`openapi` 包已归零（HTML 92→0、`🔴/⚠️` 54→0），但**全仓库仍有 617 行**历史 HTML 标签
- [x] 回归：基线不掉（631→653，0 失败）、`docs/40` 对话链路未受影响

唯一未勾的一项是全仓库注释历史存量——它不属于本次缺陷范围，单独立项处理更合适。

## 十三、复现环境与方法（附录）

**环境**：Windows + JDK 17.0.20.1、Spring Boot 3.3.4、PostgreSQL 16（pgvector 镜像）、后端 `:8080`、`.env.local` 提供 `ALIYUN_OSS_*` 等必填项。

**关键命令**：

```powershell
# 后端全量测试（注意：核心 D 新增了 spring-boot-starter-aop，首次需联网拉依赖）
cd minicoze-server; $env:JAVA_HOME='C:\Users\zhuta\.jdks\ms-17.0.20.1'; .\mvnw.cmd test

# 真实上游模式
$env:CORE_E_BASE_URL='http://127.0.0.1:8080'
$env:SPRING_APPLICATION_JSON='{"minicoze":{"core-e":{"mock":false}}}'

# 抓上游原始帧（确认 reasoning:true 是否出现）
POST http://127.0.0.1:8080/api/internal/agent/sdk-stream
  Header: X-Service-Token / X-User-Id / X-Trace-Id / Accept: text/event-stream
```

**测试数据**：使用既有 agent `2116150092622565378`（owner `user_id=40`）、模型 `deepseek-v4-pro`。

**清理情况**：本轮验证创建的 13 个 API Key 与 2 个测试用户已删除；`api_call_log` 保留 33 条实测记录作为证据；临时移出的重复配置类已还原，`git status` 干净、代码零改动。

**一句话给核心 D**：骨架对、细节硬。先把 `MybatisPlusConfig` 和 `toFrame` 两处修掉，再把 `openapi` 包的单测补上——不然下次换任何推理模型，这个洞都会以新的形式回来。

## 十四、核验记录：`f25274d` 已修复（2026-11-05 22:15）

修复提交：`f25274d fix(openapi): 修复缺陷反馈 P0-1/P0-2/P1-1/P1-2/P1-3/P2-2/P2-3 并补单测`
（37 文件，+1252 −181）。以下逐条为**代码核验 + 测试 + 真实链路实测**三重结果，不是看提交信息推断。

| 编号 | 修法 | 核验证据 | 状态 |
|---|---|---|---|
| P0-1 | 删除 `knowledge/config/MybatisPlusConfig.java` | 全仓库只剩 `config/` 一份；`mvnw test` 从 60 error → 0 error | 已关闭 |
| P0-2 | `map`+`filter` 改为 `handle`，并抽出 `toFrames()` 供单测 | 真实上游 `/run` → HTTP 200，正文 33 字，`usage` 完整（prompt 601 / completion 54 / ttft 1614ms） | 已关闭 |
| P0-2（流式） | 同上 | `/stream` → `start:1 / token:24 / done:1`，**无 error 帧** | 已关闭 |
| P0-2（副作用） | 思维链帧在 `toFrame` 内丢弃，不进正文 | 正文不含「思维链」字样；24 个 token 帧正是 24 帧正文，45 帧思维链被吞 | 已关闭 |
| P1-1 | 聚合器用 `ErrorCode.fromCode` 保留上游业务码，不可映射才降级 50201 | agent 不存在 → **HTTP 404 / 40400**（原来 502/50201） | 已关闭 |
| P1-2 | 新增 `parseAgentId()` → `PARAM_INVALID` | `agentId=abc` → `40000`「agentId 必须是数字」（原来 500/50000） | 已关闭，**口径待定见第十五节** |
| P1-3 | 补 `components.responses` | 合法 JSON；响应码种类 = `200/401/404/429/502/504`；`Retry-After`、`40000/40101/40400/42900/50201` 全齐；`SseEmitter` 泄漏已清除 | 已关闭 |
| P2-1（后端） | 新增 5 个测试类 | 631 → **653** 用例，`0 fail / 0 error / 18 skip`，BUILD SUCCESS | 已关闭 |
| P2-1（SDK） | 引入 JUnit，脚本移入 `example/` | `Tests run: 0` → **19**（`MinicozeClientHttpTest` 6 / `RetryPolicyTest` 5 / `SseReaderTest` 8） | 已关闭 |
| P2-2 | 默认值改 `127.0.0.1:8080` | **不设** `CORE_E_BASE_URL` 直接启动 → `/run` 200 正常 | 已关闭 |
| P2-3 | 全包注释改写 | `openapi` HTML 标签 92 → **0**，`🔴/⚠️` 54 → **0**；全仓库 711 → 617 | 已关闭 |

新增的 22 个后端用例里，有 4 条正好锁住本次的坑，值得记下它们的名字（后续改动若被删，视为防护网破损）：

| 用例 | 锁的是什么 |
|---|---|
| `HttpAgentRunServiceImplFrameTest.reasoningBlankDirtyAndUnknownFramesAreDroppedWithoutFailingTheStream` | P0-2：思维链/空帧/脏帧/未知帧不得让流失败 |
| `HttpAgentRunServiceImplFrameTest.reasoningTextNeverLeaksIntoTokenFrames` | 思维链不得混进正文 |
| `AgentRunAggregatorTest.upstreamNotFoundIsMappedTo404InsteadOf502` | P1-1：业务码不得被压平 |
| `AgentRunAggregatorTest.unmappableUpstreamCodeFallsBackToUpstreamError` | **反向对照**：不可映射的码仍要降级 50201，防「修过头」 |

**仍未闭环**（不是缺陷，是决策与优化）：

1. P1-2 的 HTTP 状态码口径 —— 见第十五节，需要产品/架构拍板；
2. 第十节 P3 的 7 条观测项（日配额 COUNT、账本双写、8 索引、`qpsWindows` 不淘汰、QPS 内存态、幂等约束口径、`SseEmitter` 已随 P1-3 一并解决）。

第十二节的验收清单到此全部勾选完毕。

## 十五、HTTP 状态码口径：为什么「参数错返回 200」值得改

### 现状不是核心 D 的个人选择，而是项目级两档设计

`ErrorCode` 里每个码都带 `httpStatus`，实际分布如下（`ErrorCode.java`）：

| 码段 | 含义 | httpStatus | 例子 |
|---|---|---|---|
| `0` | 成功 | 200 | `OK` |
| `40000`–`40016` | 参数/业务规则 | **200** | `PARAM_INVALID`、`USERNAME_EXISTS`、`OAUTH_NOT_CONFIGURED` |
| `40100`/`40101` | 未认证 / Key 无效 | 401 | `UNAUTHORIZED`、`API_KEY_INVALID` |
| `40300` | 无权限 | 403 | `FORBIDDEN` |
| `40400`/`40401` | 不存在 | 404 | `NOT_FOUND`、`MODEL_CONFIG_NOT_FOUND` |
| `40900`–`40903` | 冲突 | 409 | `DUPLICATE_SUBMIT`、`AGENT_NOT_PUBLISHED` |
| `42900` | 限流 | 429 | `RATE_LIMITED` |
| `44001`–`44016` | 资源规则（知识库/文件/模型） | **200** | `KNOWLEDGE_BASE_NOT_FOUND`、`FILE_TOO_LARGE` |
| `5xxxx` | 服务端故障 | 500/502/504 | `INTERNAL_ERROR`、`UPSTREAM_ERROR`、`AGENT_TIMEOUT` |

所以「4xxxx → HTTP 200」是**有意的分档**：HTTP 状态表达传输/鉴权/资源层面，业务码表达业务规则层面。改它等于动地基，不是修 bug。

### 但对外 API 上，这个分档有三个实际代价

**代价一：监控统计失真。** 网关、APM、Nginx 访问日志只看 HTTP 状态码。`POST /v1/agents/{id}/run` 参数错返回 200，监控面板上这轮请求是**成功**，成功率曲线永远是 100%。而对外 API 恰恰是付费调用方会盯着成功率的地方。

**代价二：契约自相矛盾。** `docs/核心D-OpenAPI.json` 现在声明了 `401/404/429/502/504`（P1-3 刚补的），唯独「参数错误」藏在 `200` 里。一份规范里同时存在「错误用状态码」和「错误用 200+body」两种风格，客户端作者没法统一处理。

**代价三：SDK 作者的认知已经和服务端对不上了。** `MinicozeException.isRetryable()` 的注释原文：

```java
* 是否值得重试：限流（429）与服务端错误（5xx）可重试；
* 鉴权失败（401）、参数错误（400）重试一万次也一样。
public boolean isRetryable() {
    return httpStatus == 429 || httpStatus >= 500;
}
```

注释里写的「参数错误（400）」在服务端实际是 200。行为上侥幸正确（200 既不在 429 也不 ≥500，同样不重试），但说明**写 SDK 的人以为是 400**——这就是契约不清的直接证据。

前端那边则相反，早就把两种都兼容了（`minicoze-web/src/utils/request.ts:113`）：

```ts
/** 校验业务码：非 0 视为业务失败（HTTP 可能是 200，也可能是 4xx/5xx，方案 A），提示并抛错 */
```

「方案 A」这个措辞说明当初就意识到双轨存在，选择了「以 body.code 为准」。

### 三个方案对比

| 方案 | 做法 | 成本 | 风险 |
|---|---|---|---|
| A 保持现状 | 4xxxx 一律 200，靠 body.code 判断 | 0 | 对外监控失真；契约继续双轨；需在文档/SDK 显著位置反复强调 |
| B 只改对外域 | **仅 API Key 域**（`/v1/agents/**`、`/v1/usage`）把 4xxxx 落成 4xx，内部接口与 `/v1/api-keys` 不动 | 小，一个映射函数 | 前端一处调用需回归（见下，实际零改动） |
| C 全局改 | 所有 4xxxx 改成真实 4xx | 大：几十个码 + 全部内部接口 + 大量 `isOk()` 断言 + Apifox 用例 | 高，且与团队已统一的分档设计冲突 |

### 建议：选 B，且边界就按「认证域」划

理由不是「RESTful 好看」，而是**这条边界项目里已经存在了**：`ApiKeyAuthFilter` 与 `OpenApiSecurityConfig` 就是按路径前缀区分「API Key 域」和「JWT 域」的。让状态码口径跟着同一个边界走，改动最小、语义最一致：

- **API Key 域**（`/v1/agents/**`、`/v1/usage`）= 对外开放契约 → 用真实状态码；
- **JWT 域**（`/v1/api-keys`、`/api/auth/**`、`/api/conversations/**` 等全部内部接口）= 维持 200 分档不动。

这样 `/v1/api-keys` 尽管也在 `/v1` 下，仍保持现状——它不是给外部调用方的，是管理页自己用的。

**实现思路**（约 20 行，不新增迁移）：

1. 先把路径判定抽成一处再谈映射 —— 现在**已经重复写了三遍**，再加第四遍必然走偏：

| 位置 | 写法 |
|---|---|
| `ApiKeyAuthFilter.java:91` | `path.startsWith("/v1/agents") \|\| "/v1/usage".equals(path)` |
| `RateLimitFilter.java:57` | 同上，逐字复制 |
| `OpenApiSecurityConfig.java:43` | `{"/v1/agents/**", "/v1/usage"}`（Spring 通配风格） |

```java
public final class OpenApiPaths {
    /**
     * API Key 域 = 对外开放契约。判定必须在四处保持一致：
     * 鉴权过滤器、限流过滤器、安全链、异常状态码映射。
     * 任何一处单独改都会让两边口径错位（例如鉴权放行了、限流却当内部接口跳过）。
     */
    public static boolean isApiKeyDomain(String servletPath) {
        return servletPath.startsWith("/v1/agents") || "/v1/usage".equals(servletPath);
    }
}
```

`OpenApiSecurityConfig` 那份是通配风格、给 Spring 匹配器用的，可以保留字面量但在旁边注明「与 `OpenApiPaths` 必须同步」，其余两份改调工具方法。

2. `GlobalExceptionHandler.handleBusinessException` 里加一个分支（`@ExceptionHandler` 方法可以直接多一个 `HttpServletRequest` 参数）：

```java
// 对外 API 的 4xxxx 落成真实 4xx：网关与监控只看状态码，
// 返回 200 会把「参数错」统计成成功，付费方看到 100% 成功率。
if (request != null && OpenApiPaths.isApiKeyDomain(request.getServletPath())
        && code >= 40000 && code < 50000 && status == HttpStatus.OK) {
    status = HttpStatus.BAD_REQUEST;
}
```

3. `docs/核心D-OpenAPI.json` 的 `/v1/agents/**` 两个操作补 `400` 响应；SDK README 的「错误处理」段同步改口径。
4. 补两条用例：`/v1/agents/abc/run` → HTTP 400 + `40000`；`/v1/api-keys` 同名非法入参 → 仍 HTTP 200 + `40000`（**这条是防误伤的对照**）。

**前端影响：实测为零。** 查过所有 `/v1` 调用点：

| 调用点 | 处理方式 | 受 B 影响 |
|---|---|---|
| `api/apiKey.ts`（列表/创建/改/删/轮换） | 走 `http` 封装，`unwrap` 读 body.code | 不受影响（仍在 JWT 域，状态码不变） |
| `api/agent.ts:66` `runAgent`（带 API Key） | 走 `http` 封装 | 受影响，但 `ApiTryPage.tsx:249` 的 catch 只取 `err.message`，而错误拦截器同样展示后端 message → **表现不变** |
| `pages/ApiTryPage.tsx` 流式 | 裸 `fetch` + `agentSse.ts` | 流式响应头已提交，状态码本就固定 200，不受影响 |
| 全站 `instanceof ApiError` 分支 | 仅 2 处：`request.ts` 定义、`KnowledgeDetailPage.tsx:216` | 都属 JWT 域，不受影响 |

### 如果最终决定不改（选 A）

那必须补三件事，否则这个坑会反复被当成新缺陷上报：

1. `docs/核心D-OpenAPI.json` 的 `info.description` 与 SDK README 首屏就写「**HTTP 200 也可能是失败，必须判 `body.code`**」，并给一个正确/错误的判断示例；
2. 对外 API 的监控改成按 `body.code` 聚合成功率，不能只看状态码；
3. 在 `docs/25` 里登记这条口径为**项目级约定**，避免下一个对外模块的作者又各自发挥。

### 我的建议一句话

**选 B**：把状态码口径绑在已经存在的「认证域」边界上，只让 API Key 域（`/v1/agents/**`、`/v1/usage`）遵循真实 HTTP 语义。代价是一个 20 行的映射函数 + 2 条用例，收益是对外契约自洽、监控真实、SDK 认知对齐，且内部接口与前端零回归。

### 决策与落地（2026-11-05 已按 B 实施）

**决策：选 B。** 边界就按已有的认证域划，`/v1/api-keys` 虽同属 `/v1` 但归 JWT 域，口径不动。

改动清单（6 改 2 增）：

| 文件 | 改动 |
|---|---|
| `common/ApiPathDomains.java`（新增） | 路由域判定的唯一实现：`isApiKeyDomain(request/path)` + `pathOf()` 剥 context-path + 给 Security 用的 `API_KEY_ANT_PATTERNS` |
| `common/GlobalExceptionHandler.java` | 6 个 handler（`BusinessException`/`@Valid`/`ConstraintViolation`/`MessageNotReadable`/`TypeMismatch`/`MissingParam`）全部接 `HttpServletRequest`，经 `paramErrorStatus()` 决定 200 还是 400 |
| `openapi/ApiKeyAuthFilter.java` | `shouldNotFilter` 改调 `ApiPathDomains.isApiKeyDomain(request)` |
| `openapi/RateLimitFilter.java` | 同上（原先与过滤器逐字重复） |
| `openapi/OpenApiSecurityConfig.java` | `securityMatcher` 改用 `ApiPathDomains.API_KEY_ANT_PATTERNS` |
| `docs/核心D-OpenAPI.json` | 两个 agent 操作补 `400`；新增 `components.responses.BadRequest`；`info.description` 改写鉴权与错误码两段（原先误称「所有 /v1/** 都用 API Key」，实际 `/v1/api-keys` 走 Cookie） |
| `test/common/ApiPathDomainsTest.java`（新增） | 7 条边界用例：`/v1/agentsxxx` 不算、`/v1/api-keys` 不算、`/v1/usage` 只认精确、`getServletPath` 优先与 URI 剥 context-path 两条取值路径 |
| `test/common/GlobalExceptionHandlerStatusTest.java` | 原 11 条断言保留（走内部路径），新增 3 条：对外域 400、`/v1/api-keys` 仍 200、5xxxx 不被抬成 400 |

**边界收紧了一处**：原判定是裸 `startsWith("/v1/agents")`，会把 `/v1/agentsxxx` 也算进来，而 `securityMatcher` 的 `/v1/agents/**` 并不匹配它，形成「过滤器管、安全链不管」。现改为「等于 `/v1/agents` 或以 `/v1/agents/` 开头」，两边对齐。

**实测结果**（真实上游，7 个场景）：

| 场景 | 期望 | 实测 |
|---|---|---|
| `/v1/agents/abc/run` | 400 + 40000 | 400 + `agentId 必须是数字` |
| `/v1/agents/{id}/run` 且 `messages` 为空（`@Valid` 路径） | 400 + 40000 | 400 + `messages 不能为空` |
| **对照** `/v1/api-keys` 创建时 name 超长 | **200** + 40000 | 200 + `key 名称不能超过 64 字符` |
| 正常调用 `/v1/agents/{id}/run` | 200 + code=0 | 200 + 正文「你好」 |
| agent 不存在 | 404 + 40400 | 404 + `资源不存在`（未被抬成 400） |
| 无效 API Key | 401 + 40101 | 401 + `API Key 无效或已撤销` |
| `/v1/agents/abc/stream` 参数错 | 400（不是 200 + error 帧） | 400 + JSON body，SSE 头未提交 |

全量测试 **663 run / 0 fail / 0 error / 18 skip**（653 + 新增 10 条），BUILD SUCCESS。

**前端与 SDK 无需改动**：`/v1/api-keys` 仍在 200 口径，`instanceof ApiError` 的两处分支（都在 JWT 域）不受影响；`ApiTryPage` 的 catch 只取 `err.message`，错误拦截器展示的仍是后端 message。SDK 侧 `isRetryable()` 只认 429/5xx，400 天然不重试，与其注释里的预期一致。
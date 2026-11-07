# minicoze-sdk-java

MiniCoze Agent 的 Java SDK，封装 `run`（同步）与 `stream`（流式）两个方法。
内部用 JDK 自带 `HttpClient` 自行解析 SSE，除 Jackson 外无额外依赖。

## 环境要求

- **JDK 17**（`maven.compiler.release=17`，低版本编译失败）
- Maven 3.6+

## 安装

```bash
cd sdk/java/minicoze-sdk-java
mvn clean install
```

引入依赖：

```xml
<dependency>
    <groupId>com.minicoze</groupId>
    <artifactId>minicoze-sdk-java</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

## 快速开始

```text
MinicozeClient client = MinicozeClient.builder()
        .baseUrl("http://localhost:8080/api")
        .apiKey(System.getenv("MINICOZE_API_KEY"))
        .build();

RunResponse resp = client.run("100", RunRequest.of("你好"));
System.out.println(resp.content());
```

## 两个方法

### `run(agentId, request)` —— 同步

服务端内部以流方式执行，聚合成一个 JSON 返回。适合不需要逐字展示的场景。

```text
RunResponse resp = client.run("100", RunRequest.of("你好"));

resp.content();    // 完整回答
resp.references(); // 知识库引用（可能为空）
resp.toolCalls();  // 工具调用记录（可能为空）
resp.usage();      // token 用量，可能为 null
resp.requestId();  // 与本次调用的 traceId 相同
```

### `stream(agentId, request, handler)` —— 流式

逐帧回调，**阻塞当前线程**直到收到 `done`。回调里别做耗时操作，否则会卡住读流。

```text
client.stream("100", RunRequest.of("你好"), new StreamHandler() {
    @Override
    public void onDelta(JsonNode data) {
        System.out.print(data.path("delta").asText());
    }

    @Override
    public void onDone(JsonNode data) {
        System.out.println("\n完成，tokens=" + data.path("totalTokens").asInt());
    }
});
```

### 7 个回调

全部是 `default` 空实现，只实现你关心的即可。

| 回调 | 触发帧 | 主要字段 |
|---|---|---|
| `onStart` | `start` | `messageId`（恒 null）、`traceId` |
| `onDelta` | `token` | `delta`（**增量**，需自行拼接） |
| `onToolCall` | `tool_call` | `toolCallId`、`toolName` |
| `onToolResult` | `tool_result` | `toolCallId`、`status`、`resultPreview`、`durationMs` |
| `onReference` | `reference` | `index`、`docName`、`chunkId`、`score`、`snippet` |
| `onDone` | `done` | `totalTokens`、`promptTokens`、`completionTokens`、`ttftMs`、`durationMs` |
| `onError` | `error` | `code`、`message`（**本 SDK 会在回调后再抛异常**） |

## 错误处理

所有失败统一抛 `MinicozeException`，不用分别 catch `IOException` / `HttpTimeoutException`。

```text
try {
    client.run("100", RunRequest.of("你好"));
} catch (MinicozeException e) {
    e.getHttpStatus();  // HTTP 状态码，网络层失败为 0
    e.getCode();        // 业务码，如 42900；网络层失败为 -1
    e.getTraceId();     // 排查用，可直接给服务端
    e.getMessage();
    e.isRetryable();    // 429 或 5xx 为 true
}
```

常用业务码：

| code | 含义 | HTTP |
|---|---|---|
| `0` | 成功 | 200 |
| `40100` | 未认证 / 缺 Authorization 头 | 401 |
| `40101` | API Key 无效或已撤销 | 401 |
| `40301` | 越权访问 | 403 |
| `42900` | 限流（QPS 或日配额） | 429 |
| `40000` | 参数校验失败 | 400 |
| `50000` | 服务内部错误 | 500 |
| `50201` | 上游 Agent 服务不可用 | 502 |
| `50401` | 上游超时 | 504 |
| `50402` | 单次响应帧数超限，强制断流 | 504 |

**鉴权失败、参数错误重试一万次也一样**，所以 `isRetryable()` 只对 429 / 5xx 返回 true。

## 重试

默认 3 次尝试，间隔 300ms 起指数退避 + 0~100ms 随机抖动（避免大量客户端同时重试）。

```text
// 关掉重试（调试时用，避免等十几秒才抛）
.retryPolicy(RetryPolicy.disabled())

// 自定义：最多 5 次，基数 500ms
.retryPolicy(RetryPolicy.of(5, 500))
```

⚠️ **流式调用只在「一帧都没收到」时才重试**。已经吐出一半内容再重试，用户会看到重复输出。

## traceId

每次调用自动生成 32 位小写 hex 并放进 `X-Trace-Id` 头，服务端会原样回写、写进调用日志。

需要自己指定时用重载方法：

```text
client.run("100", RunRequest.of("你好"), "0a1b2c3d4e5f60718293a4b5c6d7e8f9");
client.stream("100", RunRequest.of("你好"), handler, "0a1b2c3d4e5f60718293a4b5c6d7e8f9");
```

格式必须是 32 位小写十六进制，不合法会直接抛 `IllegalArgumentException`。

> ⚠️ **当前 traceId 只用于排查，不含幂等语义**。服务端尚未按 traceId 去重，
> 用同一个 traceId 重试会真的重跑一次。

## 配置项

| Builder 方法 | 默认值 | 说明 |
|---|---|---|
| `baseUrl` | `http://localhost:8080/api` | 含 context-path |
| `apiKey` | 必填 | `sk-` 开头 |
| `connectTimeout` | 10s | 建连超时 |
| `runTimeout` | 65s | `/run` 整体超时（比服务端 60s 略大） |
| `retryPolicy` | 3 次 / 300ms | 见上 |

⚠️ `stream()` **刻意不设整体超时**：`HttpRequest.timeout()` 覆盖整个 body 读取，设了会把长回答截断。流长度由服务端 300s 兜底。

## 已知限制

1. **必须有 `done` 帧才算成功**。上游超时是「静默断连」，既无 `done` 也无 `error`，此时本 SDK 抛「连接已关闭但未收到 done 帧」。
2. **`messageId` 恒为 `null`**，不可用于消息回溯，只能拿 `traceId` 查日志。
3. **历史要自己传**。服务端无会话，多轮对话需把历史消息全量放进 `messages`，并自行按轮数裁剪。
4. **无停止接口**。中断只能用线程 interrupt 或断开连接；且上游不会立刻停，`停止 → 重发` 建议节流 ≥2 秒。
5. **思维链已丢弃**。上游推理模型的 `reasoning=true` token 在本 SDK 中被过滤，不会出现在 `onDelta` 里。
6. **工具失败不代表整体失败**。`tool_result.status=FAILED` 时流会继续，模型会基于错误信息作答。
7. **`references` 可能为空**。取决于 Agent 是否绑定知识库，空数组是正常结果。
8. **JDK 17 硬性要求**。

## 线程安全

`MinicozeClient` 无状态、线程安全，建议全局复用一个实例（内部 `HttpClient` 自带连接池）。每次调用 new 一个会白白丢掉连接复用。

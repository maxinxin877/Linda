# 核心 D 对外 API 调用示例

> 适用对象：不写 Java 的调用方（Python / Node / Postman）、联调时的核心 E / 基础 C、以及自查用。
> Java 调用方请直接看 [`sdk/java/minicoze-sdk-java/README.md`](../sdk/java/minicoze-sdk-java/README.md)。
> 本文命令全部在 Windows PowerShell 5.1 + 本机 dev 环境实测通过。
>
> **关于 `psql`**：下文示例直接调用 `psql`，前提是它已在 `PATH` 中（PostgreSQL 官方安装包会自动加）。
> 若你的 `psql` 不在 `PATH`，把命令里的 `psql` 换成完整路径，例如
> `& 'C:\Program Files\PostgreSQL\16\bin\psql.exe'`（路径按本机实际安装位置调整）。

---

## 0. 两个前提

### 0.1 地址与 context-path

所有接口都带 `/api` 前缀：

```
http://localhost:8080/api/...
```

### 0.2 两套认证，别用混

| 接口 | 认证方式 | 谁来调 |
|---|---|---|
| `POST /api/auth/login`、`/api/v1/api-keys/**` | **JWT**（httpOnly Cookie） | 管理页 / 开发者本人 |
| `POST /api/v1/agents/run`、`/api/v1/agents/stream` | **`Authorization: Bearer sk-xxx`** | 外部调用方 / SDK |

> **这是最容易踩的坑**：拿 Cookie 调 `/v1/agents`，或拿 API Key 调 `/v1/api-keys`，都会得到 401。

### 0.3 调用地址有两种写法

| 写法 | 地址 | 说明 |
|---|---|---|
| **推荐** | `POST /api/v1/agents/run`<br>`POST /api/v1/agents/stream` | 智能体由 **API Key 的绑定关系** 决定，地址里不拼 agentId |
| 兼容保留 | `POST /api/v1/agents/{agentId}/run`<br>`POST /api/v1/agents/{agentId}/stream` | 老调用方不用改，仍可用 |

新写法要求这把 Key **绑定了**一个已发布智能体：建 Key 时在弹窗里选一个智能体。
没绑定的 Key 调新地址会返回 `40000`，提示改用带 ID 的地址。

建 Key 时带智能体：

```text
curl.exe -s -X POST http://localhost:8080/api/v1/api-keys -b cookies.txt -H "Content-Type: application/json" -d '{"name":"生产调用","qpsLimit":10,"dailyLimit":1000,"agentId":2117296136080928770}'
```

调用（地址里没有 agentId）：

```text
curl.exe -s -X POST http://localhost:8080/api/v1/agents/run -H "Authorization: Bearer sk-xxx" -H "Content-Type: application/json" -d '{"messages":[{"role":"user","content":"你们的退货政策是什么"}]}'
```

---

## 1. 登录，拿到 JWT Cookie

```text
cd D:\coze\coze-code
[IO.File]::WriteAllText("$PWD\login.json", '{"username":"you@test.com","password":"Test1234"}', (New-Object System.Text.UTF8Encoding($false)))
curl.exe -s -i -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" --data-binary "@login.json" -c cookies.txt | Select-String -Pattern 'HTTP/|Set-Cookie|"code"'
```

期望：

```text
HTTP/1.1 200
Set-Cookie: access_token=eyJ...
Set-Cookie: refresh_token=...
```

- `-c cookies.txt` 把 Cookie 写进文件，后续用 `-b cookies.txt` 带上
- **`username` 字段传邮箱**，不是昵称
- access_token 有效期 **7200 秒**，过期后会返回 `40100`，重新登录即可（`-c` 会覆盖旧文件）

---

## 2. 创建 API Key

### 2.1 首次创建

```text
[IO.File]::WriteAllText("$PWD\key.json", '{"name":"idem-test","qpsLimit":10,"dailyLimit":1000}', (New-Object System.Text.UTF8Encoding($false)))
curl.exe -s -o r1.txt -b cookies.txt -X POST http://localhost:8080/api/v1/api-keys -H "Content-Type: application/json" -H "Idempotency-Key: k-001" --data-binary "@key.json"
[IO.File]::ReadAllText("$PWD\r1.txt")
```

期望：

```text
{"code":0,"message":"ok","data":{"id":"2114...","name":"idem-test","keyPrefix":"sk-jw","secret":"sk-jw25...","qpsLimit":10,...}}
```

**`secret` 只在这一次响应里出现，之后永远拿不到明文**（库里只有 SHA-256 哈希），请立即保存。

### 2.2 幂等重放（同一个 Idempotency-Key）

```text
curl.exe -s -o r2.txt -b cookies.txt -X POST http://localhost:8080/api/v1/api-keys -H "Content-Type: application/json" -H "Idempotency-Key: k-001" --data-binary "@key.json"
[IO.File]::ReadAllText("$PWD\r2.txt")
```

期望：

| 字段 | 期望 |
|---|---|
| id | **与首次完全相同** |
| secret | **整个字段不存在**（不是 `null`，是 VO 上的 `@JsonInclude(NON_NULL)` 把它省略了） |
| createdAt | 与首次相同，说明没有新建 |

**幂等键的作用域是「每个用户」**，不是全局。两个用户用同一个 `k-001` 会各自建出各自的 Key。

---

## 3. `/run` —— 同步调用

```text
[IO.File]::WriteAllText("$PWD\body.json", '{"messages":[{"role":"user","content":"你好"}]}', (New-Object System.Text.UTF8Encoding($false)))

$k='sk-你的Key'
curl.exe -s -o run.txt -w "http=%{http_code}`n" -X POST http://localhost:8080/api/v1/agents/100/run -H "Authorization: Bearer $k" -H "Content-Type: application/json" --data-binary "@body.json"

$o=[IO.File]::ReadAllText("$PWD\run.txt") | ConvertFrom-Json
$o.data | Select-Object messageId, agentId, content
$o.data.usage
Write-Output ("requestId=" + $o.data.requestId + " / traceId=" + $o.traceId)
```

期望：

```text
http=200
content   = 这是本地假模型返回的内容，用于验证核心D的流式链路是否逐帧透传。
promptTokens 12 / completionTokens 32 / totalTokens 44

requestId=5e0d65558eaa4b1a970995065edbd3f5 / traceId=5e0d65558eaa4b1a970995065edbd3f5
```

**`requestId` 必须等于顶层 `traceId`**，这是全链路可追溯的验收点。

> `messageId` 恒为 `null`：上游不落 message 表，无法按消息回溯，只能用 traceId 查日志。

### 3.1 只想要几个字段？用纵向展开，别看整篇 JSON

```text
$o.data.usage
$o.data.references | Format-Table -AutoSize
```

比格式化整篇 JSON 快得多。

---

## 4. `/stream` —— 流式调用

```text
$k='sk-你的Key'
curl.exe -s -N -o stream.txt -X POST http://localhost:8080/api/v1/agents/100/stream -H "Authorization: Bearer $k" -H "Content-Type: application/json" --data-binary "@body.json"
Write-Output "stream_exit=$LASTEXITCODE"

$lines=[IO.File]::ReadAllLines("$PWD\stream.txt")
$lines | Where-Object { $_ -match '^event:' } | Group-Object | Select-Object Name, Count
```

期望：

```text
stream_exit=0

Name         Count
event:start      1
event:token     32
event:done       1
```

### 4.1 关键：`exit` 必须是 0

`curl` 返回 **18**（`transfer closed with outstanding read data remaining`）表示 chunked 响应的终止块 `0\r\n\r\n` 没写出去，属于服务端收尾异常。正常应该是 `0`。

直接看原始字节确认：

```text
curl.exe --raw -s -N -o raw.txt -X POST http://localhost:8080/api/v1/agents/100/stream -H "Authorization: Bearer $k" -H "Content-Type: application/json" --data-binary "@body.json"
$b=[IO.File]::ReadAllBytes("$PWD\raw.txt"); $n=$b.Length
(($b[($n-8)..($n-1)]) | ForEach-Object { $_.ToString('x2') }) -join ' '
```

期望结尾是 `30 0d 0a 0d 0a`（即 `0\r\n\r\n` 终止块）。

### 4.2 帧类型

| event | 载荷主要字段 |
|---|---|
| `start` | `messageId`（null）、`traceId` |
| `token` | `delta`（**增量**，需累加） |
| `tool_call` | `toolCallId`、`toolName` |
| `tool_result` | `toolCallId`、`status`、`resultPreview`、`durationMs` |
| `reference` | `index`、`docName`、`chunkId`、`score`、`snippet` |
| `done` | `totalTokens`、`promptTokens`、`completionTokens`、`ttftMs`、`durationMs` |
| `error` | `code`、`message` |

`done` 是唯一的正常结束标志。**连接关闭但没收到 `done` 必须当失败**（上游 300s 超时会静默断连）。

---

## 5. 错误场景

### 5.1 不带 Authorization

```text
curl.exe -s -o r.txt -w "http=%{http_code}`n" -X POST http://localhost:8080/api/v1/agents/100/run -H "Content-Type: application/json" --data-binary "@body.json"
[IO.File]::ReadAllText("$PWD\r.txt")
```

期望 `http=401` + `{"code":40100,"message":"缺少 Authorization: Bearer sk-xxx 请求头",...}`

### 5.2 Key 无效

```text
curl.exe -s -o r.txt -w "http=%{http_code}`n" -X POST http://localhost:8080/api/v1/agents/100/run -H "Authorization: Bearer sk-00000000000000000000000000000000" -H "Content-Type: application/json" --data-binary "@body.json"
[IO.File]::ReadAllText("$PWD\r.txt")
```

期望 `http=401` + `{"code":40101,"message":"API Key 无效或已撤销",...}`

### 5.3 QPS 限流

同一脚本块内连发 30 次（手敲命令会跨过 1 秒窗口，抓不到 429）：

```text
for ($i = 1; $i -le 30; $i++) {
    $code = curl.exe -s -o resp.txt -w "%{http_code}" -X POST http://localhost:8080/api/v1/agents/100/run -H "Authorization: Bearer $k" -H "Content-Type: application/json" --data-binary "@body.json"
    if ($code -ne "200") { Write-Output "第 $i 个 -> $code"; Get-Content resp.txt -Raw -Encoding UTF8; break }
}
```

期望从第 11 个开始 `429` + `{"code":42900,"message":"请求过于频繁（QPS 超限）"}`。

> 串行调用会看到 `429 200 429 200` 交替，这是滑动窗口正常表现（每 100ms 空出一个名额），不是 bug。
> 判据是「**任意 1 秒内成功数 ≤ qps_limit**」，不是「后续全 429」。

### 5.4 日配额用尽

```text
$env:PGPASSWORD='minicoze'; & psql -h localhost -p 5432 -U minicoze -d minicoze -c "UPDATE api_key SET daily_limit = 1 WHERE status='active';"
Start-Sleep -Seconds 2
curl.exe -s -o r.txt -X POST http://localhost:8080/api/v1/agents/100/run -H "Authorization: Bearer $k" -H "Content-Type: application/json" --data-binary "@body.json"
[IO.File]::ReadAllText("$PWD\r.txt")
```

期望 `{"code":42900,"message":"日调用量已用尽",...}` —— **message 与 QPS 那条不同**，说明两道闸独立判断。

测完改回来：

```text
& psql -h localhost -p 5432 -U minicoze -d minicoze -c "UPDATE api_key SET daily_limit = 1000, qps_limit = 10 WHERE status='active';"
```

### 错误码速查

| code | 含义 | HTTP |
|---|---|---|
| `40100` | 未认证 / 缺 Authorization 头 | 401 |
| `40101` | API Key 无效或已撤销 | 401 |
| `40301` | 越权访问 | 403 |
| `42900` | 限流（QPS 或日配额） | 429 |
| `40000` | 参数校验失败 | 400 |
| `50000` | 服务内部错误 | 500 |
| `50201` | 上游 Agent 服务不可用 | 502 |
| `50401` | 上游超时 | 504 |
| `50402` | 单次响应帧数超限，强制断流 | 504 |

---

## 6. 账本核对（`api_call_log`）

### 6.1 今天的成功率分布

```text
$env:PGPASSWORD='minicoze'; & psql -h localhost -p 5432 -U minicoze -d minicoze -P pager=off -A -F ' | ' -c "SELECT COALESCE(error_code,'(OK)') AS ec, count(*) FROM api_call_log WHERE created_at > current_date GROUP BY 1 ORDER BY 1;"
```

### 6.2 限流拒绝不占配额

```text
& psql -h localhost -p 5432 -U minicoze -d minicoze -P pager=off -A -F ' | ' -c "SELECT count(*) AS 计入配额 FROM api_call_log WHERE created_at > current_date AND (error_code IS NULL OR error_code <> '42900');"
```

期望该数字 **不包含** `42900` 的行，且与上一步 `(OK)` 的数量一致。

### 6.3 按秒统计，验证 QPS 真的生效

```text
& psql -h localhost -p 5432 -U minicoze -d minicoze -P pager=off -A -F ' | ' -c "SELECT to_char(created_at,'HH24:MI:SS') AS 秒, count(*) AS 成功数 FROM api_call_log WHERE created_at > now() - interval '10 minutes' AND (error_code IS NULL OR error_code <> '42900') GROUP BY 1 ORDER BY 1;"
```

任意一行的成功数 **不应超过 `qps_limit`**。

---

## 7. 在线文档（Swagger / Knife4j）

服务启动后浏览器打开：

```text
http://localhost:8080/api/doc.html          Knife4j UI
http://localhost:8080/api/v3/api-docs       OpenAPI JSON
http://localhost:8080/api/swagger-ui.html   原生 Swagger UI
```

> 生产环境通过 `DOC_ENABLED=false` 关闭。

### 7.1 前端 API 试用页（`/try`）

命令行能调通 ≠ 前端能消费。这一页用浏览器直接发请求，验证的是**前端对 7 类帧的解析**，
对应任务「对话页面切换为通过 SDK/API 层调用（验证封装完整性）」。

**启动**

```text
后端  mvn spring-boot:run           → 8080
前端  npm run dev                   → 3000（vite 把 /api 代理到 8080，故无 CORS）
页面  http://localhost:3000/try
```

**使用步骤**

```text
① 打开 /keys 新建一把 Key，复制 secret（明文只显示这一次）
② 打开 /try，把 secret 粘到「API Key」输入框（只存本标签页 sessionStorage，不落代码）
③ agentId 填 123（mock: true 时任意值都能跑；接真实核心 E 后填真实 agentId）
④ 点「流式调用 /stream」或「同步调用 /run」
```

**页面上每一项对应哪个帧**

| 页面位置 | 来源帧 | 字段 |
|---|---|---|
| 回答区逐字出现 | `token` | `delta`（**增量**，页面自己累加） |
| 链路信息 `traceId` | `start` | `traceId` |
| `totalTokens` / `ttft` / 耗时 | `done` | `totalTokens` / `ttftMs` / `durationMs` |
| 知识库引用表 | `reference` | `index` / `docName` / `chunkId` / `score` |
| 工具调用表 | `tool_call` + `tool_result` | 按 `toolCallId` 合并 |
| 红色 Alert | `error` 帧，或非 SSE 的 JSON | `code` / `message` / `traceId` |
| 原始帧折叠面板 | 全部 | 逐帧原文，排障用 |

**为什么不能复用 `utils/sse.ts`**（三条，踩过才知道）

1. 事件名不同：D 发 `start/token/tool_call/tool_result/reference/done/error`，不是 `message/done`
2. 载荷是**扁平**的：`token` 帧就是 `{"delta":"你"}`，不是 `{code,message,data}` 双层信封
3. 失败形态不同：401/429/502 是 JSON；`40000`（参数错误）甚至是 **HTTP 200 + JSON**，
   只判 `response.ok` 会把它当成一条空流

所以单独实现了 `src/utils/agentSse.ts`，同时负责「非 SSE 响应 → 解析出 code/message/traceId」。

> ⚠️ 页面里的 Key 只写 `sessionStorage`，不写 localStorage、不进代码库，符合「仓库无明文 Key」验收项。
> 该页定位是联调工具，不是产品功能；若前端另有统一调试页，可整体替换。
>
> **该页不进入顶栏导航**（开发与生产一致），使用时直接访问 `/try`；
> 这样产品菜单保持干净，评审需要复现时又能随时打开。

---

## 8. 常见坑

| 现象 | 原因 | 解法 |
|---|---|---|
| `curl: (18) transfer closed with outstanding read data remaining` | 服务端异步派发时鉴权链又跑了一遍，抛 `AccessDeniedException` 导致连接被直接关闭，chunked 终止块没写出 | 已在 `OpenApiSecurityConfig` 放行 `DispatcherType.ASYNC/ERROR`；出现说明这段被改回去了 |
| 响应中文显示乱码 | PowerShell 管道按系统 GBK 解码了 UTF-8 字节 | 用 `-o 文件` + `[IO.File]::ReadAllText()`；**不要** `curl ... \| ConvertFrom-Json` |
| `Get-NetTCPConnection` 报「找不到任何匹配的对象」 | 端口没有监听时它抛 CIM `ObjectNotFound`，不是命令出错 | 加 `-ErrorAction SilentlyContinue`，或改用 `netstat -ano \| Select-String ':8080'` |
| 并发不高却一直 429 | 之前把 `qps_limit` 临时改成 1 忘了改回来 | `SELECT qps_limit, daily_limit FROM api_key;` 检查 |
| 日志文件里搜不到请求 | IDEA 的 Run 配置工作目录变了，日志写到别处 | 检查 Run Configuration 的 Working directory 应为模块根目录；或直接 `Get-ChildItem -Recurse -Filter minicoze-server.log` 定位 |
| `40100 未认证` 但 Key 是对的 | 用 Cookie 调了 `/v1/agents`，或反之 | 见 §0.2：两套认证不能混用 |
| 调用返回 `50201` | 上游核心 E 没启动 | 确认 `127.0.0.1:8081` 在监听 |
| 打开 `/keys` 报 `Request failed with status code 401` | 该页走 JWT 域，`access_token` Cookie 过期（默认 7200 秒）或压根没登录；与 API Key 无关 | 重新登录换取 Cookie；只想验证 API 层可改用 `/try` + API Key |
| `/try` 点发送后无任何反应 | 没填 Key、或 Key 已被撤销 | 页面会弹红色 Alert 显示 `code=40101`；去 `/keys` 新建或轮换一把 |
| `PATCH` 类接口返回 `403`，页面看不出原因 | `CorsConfig` 的 `allowedMethods` 缺 `PATCH`，被 `CorsFilter` 判 `Invalid CORS request`；`GET` 不带 `Origin` 所以列表正常，容易误判成"没权限" | 白名单补 `PATCH`（WebMvc 与 Security 两处）；自查方法：加 `-H "Origin: http://localhost:3000"` 重放，403 变 401 即证实 |

---

## 9. 一次完整自查清单

```text
□ 服务启动（8080 监听）且上游核心 E（8081）在跑
□ 登录拿到 Cookie
□ 创建 API Key，保存 secret
□ /run 返回 200，requestId == traceId
□ /stream exit=0，帧序列 start → token* → done
□ 无 Key → 40100；错 Key → 40101
□ 连发触发 429，且账本记 42900、不占配额
□ 日配额改小后返回「日调用量已用尽」
□ /api/doc.html 能打开
□ 打开 /try，填 Key + agentId，回答区逐字输出、引用表与工具表有数据（见 §7.1）
```

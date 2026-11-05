# miniCoze 接口协议

> ⚠️ **文档定位（2026-10-18）**
>
> 本文档已从「纯占位骨架」升级为**正式接口契约**。分两部分：
>
> | 章节 | 状态 | 说明 |
> | --- | --- | --- |
> | §0 ~ §0.5、§1、§2 | ✅ 现行 | 统一响应、认证与鉴权（注册/登录/刷新/登出/改密/OAuth）、健康检查 |
> | §3 ~ §5 | 🚫 已删除 | 仅作协议风格参考，**不要照此开发** |
> | **§6、§7** | ✅ **定稿契约** | 核心 E 链路 A：对话与会话接口 |
> | **§8** | ✅ **定稿契约** | 链路 B：Java↔Python 内部接口 |
>
> 骨架重构（commit `a7afddb`）已删除的占位接口：
> `GET /api/agents`、`GET /api/agents/{id}`、`GET /api/workflows`、
> `POST /api/chat`、`POST /api/chat/stream`，以及承载它们的
> `com.minicoze.server.dto.ChatRequestDTO`。
>
> 原因：这些接口零业务且包路径已随模块化调整变更；原 `ChatController` 的 SSE 事件名
> `message`/`done` 也与定稿契约的 7 类事件不一致，保留会误导接入方。
>
> **当前后端已实现的对外接口**：
>
> | 方法 | 路径 | 说明 |
> | --- | --- | --- |
> | GET | `/api/health` | 健康检查（免鉴权） |
> | POST | `/api/auth/register` | 邮箱注册（BCrypt 存口令），免鉴权，成功即下发令牌 |
> | POST | `/api/auth/login` | 邮箱 + 口令校验，免鉴权，成功即下发令牌 |
> | POST | `/api/auth/refresh` | 读 `refresh_token` Cookie 重签双令牌，免鉴权 |
> | POST | `/api/auth/logout` | 清除两个令牌 Cookie，免鉴权（过期令牌下也要能登出） |
> | GET | `/api/auth/me` | 当前登录用户，需令牌 |
> | PUT | `/api/auth/me` | 更新昵称/头像，需令牌 |
> | POST | `/api/auth/change-password` | 校验旧口令后改密，需令牌 |
> | GET | `/api/auth/oauth/callback` | Google / GitHub 授权码回调，免鉴权 |
> | GET | `/api/auth/oauth/{provider}/configured` | 探测该 provider 后端是否已配密钥，免鉴权 |
>
> 令牌**不放在响应体里**：登录/注册/刷新/回调成功后由服务端 `Set-Cookie` 下发
> `access_token`（2h）与 `refresh_token`（48h）两个 `HttpOnly; SameSite=Lax` Cookie，
> 浏览器后续请求自动携带，前端 JS 读不到。详见 §0.1。
>
> **核心 E（对话后端链路）待实现接口**见 §6、§7，实现于 `conversation` 模块。

## 接口文档（Knife4j）

- Knife4j UI：`http://<host>:<port>/api/doc.html`（容器内经网关为 `http://localhost:${NGINX_PORT}/api/doc.html`）
- OpenAPI JSON：`/api/v3/api-docs`；分组 JSON：按模块分组（`system`、`auth` 等，定义见 `application.yml` 的 `springdoc.group-configs`）
- 开关：`DOC_ENABLED`（默认 `true`；生产置 `false`，或在 Nginx 放开 `deploy/nginx/nginx.conf` 中注释掉的文档屏蔽规则）
- 注解约定：Controller 用 `@Tag` / `@Operation`，DTO 用 `@Schema`；认证接口字段见 §0.2 ~ §0.5，其余以 Knife4j 生成的结果为准

## 0. 统一响应结构

所有接口（含失败）统一返回：

```json
{ "code": 0, "message": "ok", "data": null }
```

- **HTTP 状态码口径（方案 A，2026-10-28 拍板）**：状态码统一取团队错误码表第 3 列
  （即 `ErrorCode.getHttpStatus()`），由 `GlobalExceptionHandler` 逐条映射：

  | 码段 | HTTP 状态 | 说明 |
  | --- | --- | --- |
  | `401xx` | 401 | 与 Filter / Security 层一致，否则同码两层不一致 |
  | `403xx` | 403 | 同上 |
  | `404xx` | 404 | `40400` 资源不存在、`40401` 模型配置不存在 |
  | `409xx` | 409 | 状态冲突：重复提交 / 会话已删 / 草稿冲突 / Agent 未发布 |
  | `429xx` | 429 | 限流 |
  | `5xxxx` | 500 / 502 / 504 | 内部错误 / 下游不可用 / 超时 |
  | `400xx`、`440xx` | **200** | 这两个码段在错误码表里第 3 列本就标 200 |

  **body 结构在所有情况下都不变**，仍是 `{code, message, data, traceId}`。
  **判业务结果请只读 body 的 `code`，不要靠 HTTP 状态分流** —— 200 也可能失败，
  404 也可能是业务码 40400 而非「路径不存在」。
- 未捕获系统异常：HTTP 500 + `code 50000`，body 仍为上述统一结构。
- 🔴 **前端必须同时适配**：`minicoze-web/src/utils/request.ts` 的 axios 失败分支要能从
  `error.response.data` 取业务 `code` / `message`。否则业务码返真 4xx 时，前端只能显示
  axios 固定文案「Request failed with status code 404」，后端写的中文提示全部丢失。
- 错误码：`40000` 参数校验失败、`40001` 用户名已存在、`40002` 邮箱或密码错误、`40010` OAuth 未配置、`40011` 不支持的 OAuth 提供商、`40012` OAuth 授权失败、`40100` 未认证或令牌无效、`40300` 无权限、`40400` 资源不存在、`40401` 模型配置不存在、`50000` 服务器内部错误。代码侧镜像见 `common/ErrorCode.java`，与团队错误码表同源。
- 占位数据约定：**列表类接口 `data` 为 `[]`，单对象类接口 `data` 为 `null`，不混用。**

## 0.1 接口鉴权（JWT + httpOnly Cookie）

令牌有两个，登录/注册/OAuth 回调/刷新成功时由服务端一并下发，**不出现在响应体里**：

| Cookie | 有效期 | 用途 |
| --- | --- | --- |
| `access_token` | `JWT_EXPIRE_SECONDS`，默认 2h | 每次请求的身份凭证 |
| `refresh_token` | access 的 24 倍，默认 48h | 只在 `POST /api/auth/refresh` 读取 |

两个都是 `Path=/; HttpOnly; SameSite=Lax`，`APP_ENV=prod` 时追加 `Secure`。因为是 `HttpOnly`，前端 JS 读不到，浏览器自动携带 —— 所以 axios 必须 `withCredentials: true`，且后端 CORS 的 `allowCredentials` 必须同步为 `true`。

访问方式二选一：

```
Cookie: access_token=<jwt>            # 浏览器走这条
Authorization: Bearer <accessToken>   # curl / 服务端调用走这条
```

JWT 只带 `sub`（用户 ID）、`type`（`access` / `refresh`）、`roles`、`tv`（令牌版本号，见下），refresh 令牌额外带 `jti`（令牌唯一标识），**刻意不带 username**：改了邮箱后 token 里的用户名必然过期，需要用户信息就走 `/api/auth/me`。`refresh_token` 因 `type` 校验不能被当 access 用，反之亦然。

令牌有效性由 `user` 表两列兜住（迁移 `V1.6.2`）：

- `token_version`：每次请求都把它和 JWT 的 `tv` 比对，不一致即视为已吊销 → `401` + `40100`。改密时 `+1`，于是那之前签发的**所有** access 与 refresh 立刻作废。
- `refresh_jti`：库里只存**最新一个** refresh 令牌的 `jti`。刷新时 `jti` 不匹配 → 说明这个令牌已被用过，按 `401` + `40100` 拒绝，同时清两个 Cookie，逼前端回登录页。
- ⚠️ 代价：`tv` 是新加的声明，**上线前签发的旧令牌一律没有 `tv`，比对不通过会被拒**，所有人都要重新登录一次。另外 `refresh_jti` 只留最新值，同一账号在两台设备上登录，后刷新的那台会把前一台的 refresh 作废，前一台会被强制重新登录 —— 这是「单次使用轮换」的固有行为，不是 bug。
- 读一次库换一次吊销能力：没有 Redis，所以每个受保护请求多一次主键查询（`SELECT token_version FROM "user" WHERE id = ?`）。这是当前架构下的取舍，接入集中式会话存储后可以去掉。

白名单（与 `application.yml` 的 `minicoze.security.permit-all` 一一对应，路径不含 `/api` 前缀）：
`/health`、`/error`、`/auth/login`、`/auth/register`、`/auth/oauth/**`、`/auth/refresh`、`/auth/logout`、`/doc.html`、`/swagger-ui*`、`/webjars/**`、`/v3/api-docs/**`。

- `/auth/logout` **必须**在白名单内：接口本身只清 Cookie 不需要身份，一旦不在，access_token 过期后点「退出登录」会被拦成 401，服务端那两个 Cookie 一个都删不掉。
- `AUTH_ENABLED=false`（仅限联调/压测）：所有接口放行，但 `JwtAuthenticationFilter` 仍会解析令牌并填充上下文 —— 否则 `/auth/me` 取不到 userId 会恒返回 40100，前端登录后也进不去 `/app`。生产必须 `true`。

前端 401 处理约定（`minicoze-web/src/utils/request.ts`）：非认证类接口收到 401 时先 `POST /auth/refresh` 再重试原请求；并发 401 复用同一个刷新 Promise（单飞），只打一次 `/auth/refresh`；刷新失败则清登录态并跳 `/login`。

## 0.2 POST /api/auth/register 与 POST /api/auth/login

`register` 请求：

```json
{ "email": "user@example.com", "password": "abcd1234", "confirmPassword": "abcd1234", "nickname": "可选" }
```

- `email` 必填且需符合邮箱格式；`password` 必填、不少于 8 位，且**必须同时含字母和数字**（`RegisterRequestDTO:19` 的 `@Pattern`，实测纯数字 `12345678` 会被拒）。`nickname` 可空，留空时取邮箱 `@` 前的部分。
- 两次密码不一致 → `40000`；邮箱已存在 → `40001`（并发下撞唯一约束也归到 `40001`，不会变成 500）。
- 邮箱入库前统一 `trim()` + 转小写（PG 的 `=` 大小写敏感，不归一会让同一个人注册出两个账号）。**存量数据需一次性归一**，否则老的大写邮箱登录不上。

`login` 请求（注意字段名是 `username`，值填邮箱；前端 `api/auth.ts` 已做这层映射）：

```json
{ "username": "user@example.com", "password": "12345678" }
```

口令用 BCrypt 校验。校验失败统一返回 `40002`「邮箱或密码错误」——**刻意不区分二者**，避免探测账号是否存在。查询同样按小写邮箱匹配。

`login` 有限流（审查报告 P3 4.5），超限返回 **HTTP 429 + `42900`**「登录尝试过于频繁，请稍后再试」：

- 计数维度是**「客户端 IP + 目标账号」两者取与**，这是有意的：只按账号计，攻击者可以拿别人的账号把它锁死，正常用户从此登不进去；只按 IP 计，换代理池就能无限试探同一账号。
- 默认同一组合 300 秒内最多 10 次尝试，**第 11 次**起被拒；`42900` 是团队错误码表里既有的码，未新增登记。
- 计数在**校验口令之前**消耗，密码猜错也算一次；登录成功则清零该组合的计数，正常用户不会被自己的历史尝试累积误伤。
- 配置项 `minicoze.security.login-rate-limit.*`（`enabled` / `max-attempts` / `window-seconds` / `max-tracked-keys`），对应环境变量 `LOGIN_RATE_LIMIT_ENABLED` 等。压测或集成测试撞到自己造的失败次数时设 `LOGIN_RATE_LIMIT_ENABLED=false` 关掉。
- 🔴 两个已知边界，别把它当完整方案：计数是**纯进程内存**实现（本项目没有 Redis），多实例部署时各算各的；IP 取自 `X-Real-IP` → `X-Forwarded-For` 首项 → TCP 对端，前两个头只有在请求确实经过 Nginx 时才可信（`deploy/nginx/nginx.conf` 已用 `$remote_addr` 覆写 `X-Real-IP`），若后端端口被直连，这两个头可被伪造。属纵深防御的一层，不是访问边界。
- 前端不需要改：`request.ts` 已把 429 兜成提示文案，且后端 `message` 优先于按状态码生成的通用文案；`/auth/login` 在 `noRefreshUrls` 里，不会被当成令牌过期去触发刷新重试。

两者成功都是 HTTP 200 + 两个 `Set-Cookie` 头，`data` 为当前用户（结构见 §0.4）。

## 0.3 POST /api/auth/refresh、/api/auth/logout、/api/auth/change-password

- `refresh`：只读 `refresh_token` Cookie，依次校验 `type=refresh` → 令牌 `tv` 与库里 `token_version` 一致 → 令牌 `jti` 与库里 `refresh_jti` 一致，通过后重签双令牌（新 `jti` 覆盖库里旧值，**用过的 refresh 立即作废**）并返回当前用户。任一步失败或令牌缺失/过期 → HTTP 401 + `40100`，并顺手清掉两个 Cookie。
- 🔴 `jti` 不匹配（重放）时不止步于「这一张作废」：服务端会**吊销该用户全部令牌**（`token_version + 1` 并清空 `refresh_jti`），攻击者手上其余的 access / refresh 下一次请求即失效，双方都要重新登录。理由是重放意味着这张令牌已有第二个持有者，而系统**无法区分「令牌被窃」与「同一账号的第二台设备」**，只能按最坏情况处置。这条只对重放生效 —— `tv` 落后是改密的正常后果，改密时已吊销过一次，不再二次吊销。命中时服务端打一条 `warn` 日志记录 `userId` 与被重放的 `jti`，否则运维侧只能看到一串莫名的 401。
- `logout`：无请求体，清两个 Cookie（`Max-Age=0`），恒返回 `code 0`。免鉴权，携带过期令牌也能执行。
- `change-password`：请求 `{ "oldPassword": "...", "newPassword": "...", "confirmPassword": "..." }`，需登录。旧口令不符 → `40002`；两次新口令不一致 → `40000`；新口令不少于 8 位。
  改密成功后服务端会 `token_version + 1` 并清空 `refresh_jti`，**该用户改密前签发的全部令牌立刻失效**（审查报告 P2 3.3 / 3.7）—— 下一次请求就是 `401` + `40100`，被窃的 refresh 也换不出新令牌。前端仍保留「改密成功后 1.5s 强制登出」，但那是体验层的收尾，不再是唯一的收口手段。

## 0.4 GET /api/auth/me、PUT /api/auth/me（受保护）

`GET` 响应 200：

```json
{
  "code": 0,
  "message": "ok",
  "data": {
    "id": "1",
    "username": "user@example.com",
    "email": "user@example.com",
    "nickname": "User",
    "avatar": "https://example.com/avatar.png",
    "createdAt": "2026-10-10T10:00:00",
    "authorities": ["ROLE_USER"]
  }
}
```

- `id` 是**字符串**（项目约定：ID 内部 `Long`、浏览器出入参一律字符串，避免 JS number 超过 2^53 丢精度）。
- 未携带或令牌无效/过期：HTTP 401 + `code 40100`。令牌有效但账号已删除，同样返回 401（而不是 200 的假登录态）。

`PUT` 请求 `{ "nickname": "新昵称", "avatar": "https://..." }`，两字段都可单独更新；`avatar` 传空串表示清除头像，非空时**必须以 `https://` 开头**（该值会被前端 `<Avatar src>` 直接渲染），否则 `40000`；昵称 ≤128 字符、头像 URL ≤512 字符。

- 字段是否更新看的是 `null`：请求里**不带**该字段 = 保持原值，带 `null` 同义。所以「清空头像」传 `""`，「不改昵称」直接不传 —— 昵称没有清空语义。
- 昵称一旦带值就不能是空白：`"  "` 这类 `trim()` 后为空 → `40000`「昵称不能为空」。以前空白串会照样入库，前端展示时悄悄回落到 username（审查报告 P3 4.4）。注册接口的 `nickname` 仍是可选的，留空按 §0.2 取邮箱 `@` 前缀，不走这条校验。
- 前端 `ProfilePage` 的昵称项已配 `required + whitespace` 规则，纯空格在本地就拦下，不会等到提交才看到后端报错。

## 0.5 OAuth（Google / GitHub）

授权链接由前端构造（`minicoze-web/src/utils/oauth.ts`），后端只处理回调：

- `GET /api/auth/oauth/callback?provider=github&code=...&redirectUri=...` 三个参数都必填，缺任一个返回 `40000`「缺少必要参数: xxx」。成功后按 §0.2 下发双令牌，`data` 为当前用户。
- `GET /api/auth/oauth/{provider}/configured` 返回 `data: true/false`，前端据此决定第三方登录按钮是否可点（未配置时按钮是灰的，不会跳出错误的授权请求）。
- 错误码：后端未配该 provider 的密钥 → `40010`；provider 不在 `github`/`google` 内 → `40011`；换码失败、回调地址不一致、第三方未返回用户标识 → `40012`。
- 🔴 **只采信第三方标记为已验证的邮箱**：Google 要求 `email_verified=true`，GitHub 只取 `/user/emails` 里 `verified=true` 的（`primary` 优先）。未验证邮箱不能作为身份依据 —— 否则任何人可以在第三方资料里填别人的邮箱，借「按邮箱合并账号」这一步冒充对方。
- 第三方未提供邮箱时，本地账号名回退成 `<provider>_<oauthId>`，不参与邮箱合并。
- 「一个邮箱只属于一个账号」由数据库强制（迁移 `V1.6.3`，`uk_user_email` 部分唯一索引，`WHERE email IS NOT NULL` 让第三方未返回邮箱的账号不受约束）。今天走不到「同邮箱两行」，靠的是一条只写在代码里的约定：注册与第三方建号都让 `username` 与 `email` 同值，而 `username` 已是 `NOT NULL UNIQUE`。问题在于这条性质没有任何东西守着 —— 将来只要支持「修改邮箱」，或让 `username` 与 `email` 解耦（比如允许自定义用户名），重复邮箱立刻可达；而按邮箱认领走的 `selectByEmail` 是 `LIMIT 1` 且不带 `ORDER BY`，同邮箱存在多行时命中哪一行由返回顺序决定，表现为「同一个人有时登进 A 账号、有时登进 B 账号」。所以把约定升级成约束：违反时数据库直接拒绝写入，而不是等查询给出随机答案。
- ⚠️ **2.2 账号接管的残量，如实记录**：`verified` 只证明「这个邮箱属于该第三方账号」，**不证明「这个邮箱属于操作者本人」**；而本项目的邮箱密码注册从未验证过邮箱归属。因此「攻击者抢先注册受害者的邮箱，再走 GitHub OAuth 合并进受害者账号」这条路径当前**挡不住**，能挡住的只有「在第三方资料里临时填一个别人尚未验证的邮箱」那种更浅的冒充。根因修法是注册时发邮箱验证码/验证链接，但那需要 SMTP 凭据 + 域名 + SPF/DKIM 配置，属组织级决策，不在本版本范围 —— 现登记为已知技术债，不用「合并时要求输入原账号密码」这类土办法绕：那种做法里口令是攻击者自己设的，校验对攻击者必然通过，却把真正的号主永久锁在门外。

## 1. GET /api/health（前端 → Spring）

请求：无 body

响应 200：

```json
{
  "code": 0,
  "message": "ok",
  "data": { "service": "minicoze-server", "status": "up" }
}
```

## 2. GET /ai/health（Spring → Python，经 Nginx /ai 调试）

响应 200：

```json
{
  "code": 0,
  "message": "ok",
  "data": { "service": "minicoze-ai", "status": "up" }
}
```

## 3. GET /api/agents（列表类占位）

> 🚫 **已删除（commit `a7afddb`）**。本节内容仅作协议风格参考，**不要照此开发**。
> 列表类接口将由核心 A（单 Agent 搭建）在 `agent` 模块实现。

响应 200：

```json
{ "code": 0, "message": "ok", "data": [] }
```

## 4. GET /api/agents/{agentId}（单对象占位）

> 🚫 **已删除（commit `a7afddb`）**。同第 3 节，仅作风格参考。
> 由核心 A 在 `agent` 模块实现。

响应 200：

```json
{ "code": 0, "message": "ok", "data": null }
```

## 5. GET /api/workflows（列表类占位）

> 🚫 **已删除（commit `a7afddb`）**。同第 3 节，仅作风格参考。
> 由核心 C（工作流）在 `workflow` 模块实现。

响应 200：

```json
{ "code": 0, "message": "ok", "data": [] }
```

## 6. POST /api/conversations/chat（链路 A · 核心 E · 定稿契约）

>✅ **这是链路 A 的正式契约**，与旧占位 `POST /api/chat` 无关。
> 实现位置：`conversation` 模块（核心 E），命名遵循
> [`docs/08-后端包结构与命名规范.md`](08-后端包结构与命名规范.md)。

⚠️ **无独立「创建会话」接口（v10 延迟创建）**：点「新建对话」不落库，
`conversationId` 在请求体且**可选**，不传即新会话，服务端在本次请求内创建。

⚠️ **路径不带版本号**：统一 `/api/xxx`，**不要写 `/api/v1/xxx`**。
且`server.servlet.context-path` 已是 `/api`，故 Controller 的
`@RequestMapping("/conversations/chat")` **不能再写 `/api` 前缀**，
否则拼成 `/api/api/conversations/chat` 直接 404。

### 6.1 请求

请求头：

```
Authorization: Bearer <accessToken>
Content-Type: application/json
X-Trace-Id: <32 位小写 hex>
```

`X-Trace-Id` 由**前端生成**（32 位小写 hex，正则 `^[0-9a-f]{32}$`），Java 侧只校验，
缺失或非法则兜底重生成并记 WARN；Python 与 B/C/F 模块**只透传不生成**。
断网重试时**复用同一 traceId**。

请求体：

```json
{
  "conversationId": "1857394857386752000",
  "agentId": "1857394857386752001",
  "content": "你好",
  "variables": {}
}
```

- `conversationId`：**可选**。不传 = 新会话（服务端延迟创建）。
- `variables{}`：变量透传给运行时，由 `AgentRuntimeContext` 带往 Python。
- 🔴 **上下文历史轮数不由前端传**，由 Agent 版本配置决定：
  `agent_version.history_turns`（核心 A 的字段）。
  **「轮」= 一问一答 = 2 条消息**（USER + ASSISTANT）。
  未配置时用服务端默认 10 轮；配 0 表示明确不带历史；上限 100 轮。
- **BIGINT ID 在浏览器侧一律以字符串出现**（避免 JS 大数精度丢失）。
  这是**序列化形态**，不是类型：Java 侧 DTO/VO 的字段类型是 `Long`，
  出参由 `JacksonConfig` 全局转成字符串，入参则由 Jackson 自动把字符串转回 `Long`。
  前端继续按字符串处理即可，形态与之前完全一致。

### 6.2 SSE 响应

响应头：

```
Content-Type: text/event-stream; charset=UTF-8
Cache-Control: no-cache
X-Accel-Buffering: no
```

⚠️ **必须用 POST + fetch + ReadableStream，不要用 `EventSource`**
（`EventSource` 只支持 GET，无法带请求体与自定义头）。
骨架已提供 `minicoze-web/src/utils/sse.ts` 的 `postSSE`，直接复用。

### 6.3 七类事件

| 事件 | 触发时机 | 关键字段 | 来源 |
| --- | --- | --- | --- |
| `start` | 流开始 | `conversationId`、`messageId`、`seq` | **Java 发** |
| `token` | 增量文本 | `text` | Python |
| `tool_call` | 模型请求调工具 | `toolName`、`arguments` | Python |
| `tool_result` | 工具执行完 | `toolName`、`status`、`output` | Python |
| `reference` | 知识库引用 | `chunkId`、`documentName`、`score` | Python |
| `done` | 正常结束 | `finishReason`、各类 token 计数 | Python |
| `error` | 异常 | `code`、`message` | Python |

⚠️ **`start` 帧由 Java 侧下发**，不经 Python：conversationId / messageId / seq 只有落库后才确定。
Python 只发 6 类，Java 侧负责把链路 B 的NDJSON **映射**为链路 A 的 SSE（协议转换发生在 Java）。

⚠️ **推理模型的 `token` 帧带 `reasoning` 标记**：
推理模型（DeepSeek-V4-Pro 等）的正式答案在 `delta.content`，
思考过程在 `delta.reasoning_content`——两个字段。
思考过程也走 `token` 事件，但载荷多一个 `"reasoning": true`：

```
event: token
data: {"code":0,"message":"ok","data":{"text":"让我想想…","reasoning":true}}
```

前端据此**区别渲染**（如灰色小字折叠），**不要把它拼进正文**。
服务端侧也已保证：带 `reasoning` 标记的帧**不会**累加进 `message.content`
（思维链不是正文，用户刷新后看到的应该是干净的答案）。

帧序列示意：

```
event: start
data: {"code":0,"message":"ok","data":{"conversationId":"1857394857386752000","messageId":"1857394857386752010","seq":2,"traceId":"a1b2c3d4e5f60718293a4b5c6d7e8f90"}}

event: token
data: {"code":0,"message":"ok","data":{"delta":"你好"}}

event: tool_call
data: {"code":0,"message":"ok","data":{"toolName":"knowledge_search","arguments":{"query":"..."}}}

event: tool_result
data: {"code":0,"message":"ok","data":{"toolName":"knowledge_search","status":"SUCCESS","output":"..."}}

event: reference
data: {"code":0,"message":"ok","data":{"chunkId":"c-001","documentName":"手册.pdf","score":0.87}}

event: done
data: {"code":0,"message":"ok","data":{"finishReason":"stop","messageId":"1857394857386752010"}}
```

错误帧：

```
event: error
data: {"code":50000,"message":"internal error","data":null}
```

心跳：Java 侧每 15s 发送注释帧 `: ping\n\n`（SSE 注释行，客户端须忽略）。

⚠️ **`reference` 事件顺序不固定**：v10.1 起知识库从「预注入」改为「工具调用」，
`reference` 从「首 token 之前」变为「夹在 `tool_call` / `tool_result` 之间」，
客户端不得假设它出现在固定位置。

⚠️ **无 `content_type` 字段**（v10.2 删除）：大模型统一返回纯文本流，
`delta` 只有字符不携带格式标记。基础 C 统一用 Markdown 渲染器处理。

### 6.4 落库与排序（客户端需知）

- 本次「发送」会写三行：插 user message → 插 assistant 占位（`STREAMING`）→ 流结束后 UPDATE。
- 对话顺序按 `message.seq`（**会话内单调递增**）排序，**不是** `created_at`。
- `seq` 由核心 E 统一分配；删除会话后行不存在（三态：ACTIVE / DELETED / 无行）。

## 7. 会话与消息查询（核心 E 提供）

> 供基础 C（对话页 UI）接入使用，落库与历史展示归基础 C，查询接口由核心 E 提供。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/conversations` | 会话列表（按 `last_trace_id` / 更新时间倒序） |
| GET | `/api/conversations/{conversationId}/messages` | 消息列表，**按 `seq` 升序** |
| DELETE | `/api/conversations/{conversationId}` | 软删（写 `deleted_at`），非物理删除 |
| GET | `/api/traces/{traceId}` | 单次链路明细（替代幂等键的查历史方式）

## 8. Java↔Python 内部链路（路径前缀 /internal，仅容器内网可达）

链路 B 与链路 A 是两套独立协议，**对外不暴露**。

- `POST /internal/agent/run` → 请求体 `AgentRuntimeContext`，响应为 **NDJSON**（一行一个事件）
- Python 只发 6 类事件（`token` / `tool_call` / `tool_result` / `reference` / `done` / `error`），
  `start` 帧由 Java 侧生成后随链路 A 的 SSE 下发（conversationId / messageId / seq 落库后才确定）

调用链：`前端 --SSE--> Spring Boot --NDJSON--> http://ai-service:8000/internal/agent/run`。

### 8.1 模型连接信息按 Agent 动态下发

🔴 `agentConfig` 里带**模型服务商的连接信息**，Python 据此动态请求，**不读固定配置项**：

| 字段 | 来源 | 说明 |
|---|---|---|
| `baseUrl` | `model_config.base_url` ?? `model_provider.base_url` | OpenAI 兼容端点，不含 `/chat/completions`；为空则继承服务商 |
| `apiKey` | `model_config.api_key_cipher` + `api_key_iv` 解密 | **明文**，仅用于拼 `Authorization: Bearer`；⚠️ 禁止进日志/出参 |
| `modelName` | `model_config.model_name` | 实际调用标识，如 `qwen-plus` / `deepseek-chat` |
| `modelId` | `model_config.id` | 落库用（`agent_trace.model_id`） |

解析链：`agent_version.model_config_id` → `model_config` → （必要时）`model_provider`。

理由：不同 Agent 可挂不同服务商（百炼 / DeepSeek / Kimi…），用固定配置项会锁死成一家；
且「静默回落到默认地址」可能打到别的服务商（花错钱 / 泄露 Key），所以缺配置时
Python 直接报「模型服务地址未配置」。

路由约束：
- `AI_SERVICE_URL` 不含任何路径前缀（形如 `http://localhost:8000`），路径由代码内用常量拼接
  （见 `HttpClientConfig.AI_AGENT_RUN_PATH`），严禁出现 `/ai/ai/...` 或 `/api/api/...`
- Nginx 只透出 `location = /ai/health` 这一个精确路径；`/ai/` 下其余路径一律 `return 404`
- 原 `POST /ai/chat`、`POST /ai/chat/stream` 占位接口**已随目录重构删除**，请勿再参照

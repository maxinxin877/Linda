# main 分支登录认证（基础 A）前后端审查报告

> 审查范围：`main` @ `b645847`（已快进合入 `feature/v0.1/wangning`）
> 审查对象：后端 `auth/` + `security/` + `config/` 相关装配，前端 `pages/登录注册个人中心` + `utils/token|request|oauth` + `store/authStore` + `router`
> 审查方式：全量读码 + 后端真实编译 + 后端测试实跑 + 前端 `tsc --noEmit` 实跑 + 关键逻辑脚本复现
> 结论：**代码能编译、现有 3 个测试全绿，但存在 1 个阻断级环境问题、3 个 P1 真缺陷、9 个 P2。**

---

## 0. 先说结论

| 级别 | 数量 | 一句话 |
|---|---|---|
| 阻断 | 1 | `node_modules` 缺 `zustand`，前端根本起不来 |
| P1 | 3 | Google OAuth 写 "null" 字符串落库 / OAuth 邮箱未校验 verified 可账号接管 / 登出接口不在白名单导致 Cookie 清不掉 |
| P2 | 9 | 邮箱大小写分流、注册并发 500、改密后旧 token 仍有效、`AUTH_ENABLED=false` 下 `/auth/me` 恒 401 等 |
| P3 | 8 | 双重解码、死字段、无登录限流、文档与实现严重不符等 |

**没有发现"逻辑写反"级别的硬错误。** 基础骨架的质量比预期好：`refresh` 的 `NumberFormatException` 连捕、`CookieUtil` 手拼 `Set-Cookie` 加 `SameSite`、内部令牌走 `MessageDigest.isEqual`、JWT 显式固定 HS256 —— 这些都是踩过坑才写得出来的。

问题集中在**边界值、异常路径、跨端约定**三处，不是主干逻辑。

---

## 一、阻断级：前端当前无法启动

### 1.1 `zustand` 声明了但没安装

```
minicoze-web/package.json  依赖 "zustand": "4.5.5"
minicoze-web/package-lock.json  有 zustand@4.5.5 完整条目（含 integrity）
minicoze-web/node_modules/  实际不存在
```

实测 `npx tsc --noEmit` → **10 条错误全部来自 `src/store/authStore.ts`**：

```
src/store/authStore.ts(2,24): error TS2307: Cannot find module 'zustand'
src/store/authStore.ts(3,25): error TS2307: Cannot find module 'zustand/middleware'
...（另有 8 条 TS7006 隐式 any，全是模块缺失导致的连锁反应）
```

**这是环境问题不是代码问题** —— `package.json` 和 lock 都是对的，只是王凝那边 `npm install` 后没同步 `node_modules`（`node_modules` 不入库）。

处理：`cd minicoze-web && npm install`。

> ⚠️ 提醒：按项目纪律前端验收**不用 `npm run build`**（本机 esbuild 会 unlink 自身二进制造成假失败）。判断依据是 `tsc --noEmit` 零错误 + 真实渲染。当前 `tsc` 有 10 条错误，**必须先 `npm install` 才能过门槛**。

---

## 二、P1 级：真缺陷

### 2.1 Google OAuth 把 `null` 写成字符串 `"null"` 落库

文件：`auth/service/OAuthService.java:174-178`

```java
return new OAuthUserInfo(
        String.valueOf(info.get("sub")),      // 缺失 -> "null"
        String.valueOf(info.get("email")),    // 缺失 -> "null"
        String.valueOf(info.get("name")),     // 缺失 -> "null"
        String.valueOf(info.get("picture")));
```

`String.valueOf((Object)null)` 返回**字面量四字符 `"null"`**，不是 `null`。后果：

1. **昵称显示成 `null`**：`name` 是可选字段（Google 账号未设置显示名时不下发），`UserServiceImpl:90` 的判断是 `nickname != null ? nickname : username`，拿到 `"null"` 非 null → 直接写入 `nickname = "null"`，顶栏和 Profile 页就显示 `null`。
2. **`oauth_id` 撞唯一逻辑**：`sub` 缺失（scope 不含 openid 时）→ `oauth_id = "null"`，所有这类用户共享同一个 oauthId，`selectByOAuth` 会命中同一个用户 → **不同 Google 账号被识别成同一个人**。
3. **`username = "null"` 撞唯一约束**：`"user".username` 是 `NOT NULL UNIQUE`，第二个 email 缺失的 Google 用户插入时抛 `23505` → 兜底成 500。

对照：**GitHub 那条路是对的** —— `OAuthService.java:194,224` 用的是 `(String) user.get("email")` / `(String) user.get("name")`，缺失时是 `null`，走 `findOrCreateOAuthUser` 的兜底分支。同一个类里两条路写法不一致，Google 这条是错的。

修法：`String.valueOf` 换成 null-safe 取值（例如 `Objects.toString(x, null)` 或手写 `x == null ? null : String.valueOf(x)`）。

### 2.2 OAuth 邮箱未校验 `verified` + 本地注册无邮箱验证 → 账号接管

两处配合形成完整攻击链：

**A. 本地注册不验证邮箱**（`auth/service/impl/UserServiceImpl.java:32-47`）
`register()` 只做 `findByUsername` 查重后直接插库，**没有任何邮件确认环节**。任何人可以注册 `boss@company.com`。

**B. OAuth 登录会按 email 吞并已有账号**（`UserServiceImpl.java:77-85`）
```java
user = findByEmail(email);
if (user != null) {
    user.setProvider(provider);
    user.setOauthId(oauthId);   // 直接绑定到已有账号
    userMapper.updateById(user);
}
```
这里**没有任何"证明你拥有这个邮箱"的校验**。GitHub 的 `/user/emails` 返回里带 `verified` 布尔，`OAuthService.java:204-215` 的循环**只看了 `primary`，没看 `verified`** —— 未验证邮箱也会被当成有效身份。

**组合后果**：
1. 攻击者用受害者邮箱本地注册（无验证，成功），掌握密码。
2. 受害者用 GitHub/Google 登录，`findByEmail` 命中攻击者的账号 → 绑定到攻击者账号上。
3. 攻击者用自己设的密码登录 → **拿到受害者全部数据**。

反向也成立：攻击者在 GitHub 填未验证邮箱 = 受害者邮箱，可直接接管受害者的本地账号。

> 这是标准 OAuth 漏洞，Spring Security 官方 `OAuth2UserService` 默认会强制 `email_verified`。自研实现漏了这一步。
>
> 对本课程项目而言，若**明确不接入真实第三方登录、且 grad 场景不涉及**，可以降级处理：至少要在 `findByEmail` 命中时**只做关联提示并要求用户先验证**，或者干脆禁止"按邮箱自动合并"（改成"必须先登录原账号手动绑定"）。当前"静默合并"是最危险的写法。

### 2.3 `/auth/logout` 不在白名单，access_token 一过期就登不掉

文件：`application.yml:127-138`

```yaml
permit-all:
  - /health
  - /error
  - /auth/login
  - /auth/register
  - /auth/oauth/**
  - /auth/refresh
  - /doc.html
  ...
```

**没有 `/auth/logout`。**

而 `JwtAuthenticationFilter.java:94-100` 的注释明确写着"令牌无效时清空上下文继续，让白名单接口（如 /auth/logout）带过期 token 也能执行" —— **注释假设 logout 在白名单里，实际没有**。这是一个"注释与配置脱节"的典型。

实测推演：
- access_token 有效期 2h（`JWT_EXPIRE_SECONDS:7200`）。
- 用户放着页面超过 2h 再点"退出登录" → `POST /api/auth/logout` 携带已过期 Cookie → 过滤器 `clearContext()` 后继续 → `anyRequest().authenticated()` 不通过 → **401**。
- 前端 `api/auth.ts:41-49` 的 `logout()` 有 `catch` 兜底会清本地标记，但**服务端两个 httpOnly Cookie 一个都没删掉**（`Set-Cookie` 根本没执行）。
- 下次打开站点，浏览器仍发送这两个过期 Cookie，`/auth/me` 401 → 前端刷新也 401 → 跳登录页。表现为"每次都要重新登录、且有时候闪一下已登录"。

修法：`permit-all` 加 `/auth/logout`（该接口本身只清 Cookie，不需要身份）。

---

## 三、P2 级：需要修但影响有限

### 3.1 邮箱大小写不归一化，同一人会有两个账号

`UserMapper.java:16` 用 `WHERE username = #{username}`，PG 的 `=` 大小写敏感，`username` 列也没加 `CITEXT`/`LOWER()` 索引。

- 注册 `User@Example.com` → 登录 `user@example.com` → **`EMAIL_OR_PASSWORD_WRONG`**。
- 同一个人注册两遍 `User@x.com` / `user@x.com` → 两个独立账号（`username` UNIQUE 也不会拦住）。

修法：入库和查询统一 `trim().toLowerCase(Locale.ROOT)`。

### 3.2 注册并发撞唯一约束 → 500 而不是 40001

`UserServiceImpl.java:32-47` 是典型 check-then-insert，不是"先查后插"的原子操作：

```java
if (findByUsername(username) != null) throw ...;  // 检查
userMapper.insert(user);                          // 插入
```

两个请求同时通过检查 → 第二个 `insert` 抛 PG `23505` → `GlobalExceptionHandler` 兜底的 `Exception` 分支 → **HTTP 500 + code 50000**。用户看到"服务器内部错误"而不是"用户名已存在"。

项目在对话模块已经把 `23505` → `40901`（`docs/17`），auth 这里漏了。修法：捕 `DuplicateKeyException` 转 `USERNAME_EXISTS`。

### 3.3 修改密码后旧 token 仍然有效

`UserServiceImpl.java:119-130` 改完 `password` 就结束。JWT 是无状态的、没有 `pwdVersion`/`tokenVersion` 声明，所以：

- 密码被盗 → 用户改密 → **攻击者手上那个 token 还能再用满 2h**。
- 前端 `ProfilePage.tsx:81-85` 只是客户端 `setTimeout` 后 `logout()` 跳登录，纯 UI 层做的"请重新登录"，**对已泄露的 token 毫无约束力**。

修法（择一）：`user` 表加 `token_version`，签 token 时写进 claim，过滤器比对；或引入 Redis 黑名单。

### 3.4 `AUTH_ENABLED=false` 时 `/auth/me` 恒 401

`SecurityConfig.java:54-59`：

```java
if (!securityProperties.isEnabled()) {
    http.authorizeHttpRequests(registry -> registry.anyRequest().permitAll());
    return http.build();          // 提前返回，JwtAuthenticationFilter 压根没注册
}
```

过滤器没挂 → `SecurityContext` 里永远没有 Authentication → 哪怕全部接口 permitAll，`AuthController.me()` 第一行 `CurrentUserHolder.requireUserId()` 就抛 40100。

也就是说"关掉鉴权方便联调"这个开关**对 auth 模块是失效的** —— 前端登录成功后立刻 `fetchCurrentUser()` 拿 401 → 被 `request.ts` 判定为"需要刷新" → 刷新 → 还是 401 → 跳登录页。**联调模式下根本进不去 `/app`。**

修法：`AUTH_ENABLED=false` 时也要注册 `JwtAuthenticationFilter`（只放行但仍解析令牌），或在文档里明确"该开关不影响 `/auth/me`"。

### 3.5 OAuth 回调缺参数会返回 500

`OAuthController.callback` 的 `@RequestParam String provider/code/redirectUri` 三个都是必填，`GlobalExceptionHandler` **没有处理 `MissingServletRequestParameterException`**（全仓 grep 为零）。

所以 `/api/auth/oauth/callback?code=x`（漏 `provider`）→ 落到 `@ExceptionHandler(Exception.class)` → **HTTP 500 + 50000**。这明明是客户端参数错误，应该是 40000。

同类还有 `MethodArgumentTypeMismatchException`。

### 3.6 并发 401 没有单飞（single-flight）刷新

`request.ts:40-51`：

```ts
if (status === 401 && !originalRequest._retry && !isAuthUrl && !isLoginPage) {
  originalRequest._retry = true;
  await refreshToken();
  return instance(originalRequest);
}
```

`_retry` 是**挂在各自 `AxiosRequestConfig` 上的**，不是全局锁。页面同时发 3 个请求全 401（`/auth/me`、对话列表、Agent 列表）→ **3 次 `POST /auth/refresh` 并发**。

服务端不轮换 refresh token（见 3.7），所以三个都能成功，不会互相踢下线；但白白多打 2 次请求，且 `/auth/refresh` 会下发 3 组新 Cookie（`Set-Cookie` 三次，后写覆盖前写，值不同但都有效，无害但脏）。

修法：模块级 `let refreshing: Promise<...> | null`，复用同一个 Promise。

### 3.7 refresh token 不轮换

`AuthController.refresh` 每次都只 `issueCookies()` —— 但 `issueCookies` 是**同时重签 access 和 refresh**（`AuthController.java:172-181`）。所以 refresh token 实际上每次刷新都换了新的，但**旧的那个在服务端没有被作废**（无状态 JWT，没有黑名单）。

- refresh token 有效期 = `expireSeconds * 24` = **48 小时**。
- 被窃取的 refresh token 在 48h 内可以持续换新的 access token，改密码也救不回来（见 3.3）。

### 3.8 `CurrentUserVO.id` 是 JSON number，违反项目"ID 浏览器用字符串"约定

- 后端 `CurrentUserVO.java:16` → `private Long id;`，无全局 `Long→String` 序列化配置（全仓 grep `ToStringSerializer` 为空）。
- 前端 `types/auth.ts:34` → `id: number;`

AGENTS.md / `docs/17` 的硬约束是：**ID 是 BIGINT → 内部 `Long`、浏览器出入参用字符串**（因为 JS `number` 超过 2^53 会丢精度）。

当前 `id` 是 `BIGSERIAL`，短期到不了 2^53，所以**现在不会出事**。但 `conversation` 模块（`agentId`/`conversationId`/`messageId`）严格走字符串，auth 这里是唯一的例外 —— 将来某处把 `user.id` 和 `agent.createdBy` 混着比，就会出现"数字 vs 字符串"的类型不一致。

建议现在就改成 `String id`，与全项目对齐。

### 3.9 CORS `allowCredentials=false` 与 axios `withCredentials=true` 自相矛盾

- `CorsConfig.java:37,50` → `setAllowCredentials(false)`
- `request.ts:16` → `withCredentials: true`

浏览器规则：跨源请求带凭据时，响应必须同时有 `Access-Control-Allow-Origin: <具体源>`（不能是 `*`）**和** `Access-Control-Allow-Credentials: true`，否则浏览器直接丢弃响应。

当前没炸，是因为**走 Vite 代理（`/api` → `localhost:8080`）算同源**，压根不触发 CORS。但这是颗埋着的雷：

- 一旦有人把 `VITE_API_BASE_URL` 改成 `http://127.0.0.1:8080/api` 直连（排查问题时很常见的手法）→ **所有请求被浏览器拦死，报 CORS 错误，但后端日志显示 200**。这种"后端成功、前端报错"最难查。
- 生产经 Nginx 同源访问也没问题，但开发/联调阶段一定会踩。

修法：如果确定永远走同源代理，就把 `withCredentials: true` 去掉（同源本来就会带 Cookie）；如果要支持跨源，`allowCredentials` 必须改 `true`，且 `allowedOrigins` 不能是 `*`。

---

## 四、P3 级：可以攒着一起修

| # | 问题 | 位置 | 说明 |
|---|---|---|---|
| 4.1 | 登录页二次 `decodeURIComponent` | `LoginPage.tsx:25` | `useSearchParams().get()` 已解码一次，再 `decodeURIComponent` 是第二次。若错误文案含裸 `%`（如 `100%`、GitHub 的 `error_description`）→ 抛 `URIError: URI malformed`，在 `useEffect` 里未捕获 → 页面白屏。实测 `decodeURIComponent("100%")` 必抛。 |
| 4.2 | `OAuthService` 死字段 | `OAuthService.java:30,39` | `objectMapper` 注入后从未使用（grep 只有声明和赋值）。删掉可以少一个误导。 |
| 4.3 | `avatar` 无协议白名单 | `UserServiceImpl.java:110-112` | 任意字符串都能存。`<Avatar src>` 在现代浏览器里 `javascript:` 不执行，但 `data:image/svg+xml` 有 XSS 历史。建议只允许 `https://`。 |
| 4.4 | 昵称允许清空 | `UserServiceImpl.java:107-109` | `nickname.trim()` 得到 `""` 也照样存，前端展示回落到 username。行为不算错，但没有 `@NotBlank` 提示。 |
| 4.5 | 登录无限流 | `AuthController.login` | 无 IP/账号维度限流，可无限撞库。课程项目可接受，但要意识到。 |
| 4.6 | 两条 `path: '/'` 路由 | `router/index.tsx:52,56` | 第一条 WelcomePage，第二条 `GuestGuard` 布局。`/` 同时命中两条，靠 React Router 的 score 排序 + 声明顺序解析到 WelcomePage。**能跑但脆弱** —— 任何人调整顺序或加 index 子路由就会改变落地页。 |
| 4.7 | `logout` 不 await | `ProfilePage.tsx:82-85` | `setTimeout(() => { logout(); navigate('/login'); }, 1500)` —— `logout` 没 await 就跳转，请求可能被打断。`AppLayout.tsx:242-243` 是对的（有 await）。 |
| 4.8 | `docs/api.md` 与实现严重不符 | `docs/api.md:27,63,87-94` | 文档仍写"**占位登录，签发 JWT（免鉴权，不校验口令）**"、`/api/auth/me` 返回 `{username, authorities}`。实际已经是 BCrypt 校验 + 邮箱注册 + 双令牌 Cookie + `/refresh` `/logout` `/change-password`。**这份文档现在是最容易误导新人的东西**。 |

---

## 五、值得肯定的地方（别改坏了）

这几处看得出是踩过坑才写的，重构时注意保留：

1. **`refresh` 连捕 `NumberFormatException`**（`AuthController.java:105`）—— `Long.valueOf(claims.getSubject())` 抛的是它而不是 `JwtException`，漏捕就变 50000。测试 `AuthControllerRefreshTest` 专门覆盖了这条，`@DisplayName` 还标了 🔴。
2. **`CookieUtil` 手拼 `Set-Cookie` 不 `addCookie`**（`CookieUtil.java:21-35`）—— 因为 `jakarta.servlet.http.Cookie` 无法设 `SameSite`。注释明确警告"不要同时调 response.addCookie()，否则下发两次"。
3. **`JwtTokenProvider` 显式固定 `Jwts.SIG.HS256`**（`JwtTokenProvider.java:71`）—— jjwt 会按密钥长度自动选 HS256/384/512，换密钥时算法漂移会导致所有旧 token 失效且难查。
4. **内部令牌用 `MessageDigest.isEqual`**（`JwtAuthenticationFilter.java:133`）—— `String.equals` 逐字节短路，可被按耗时逐位爆破。
5. **内部通道优先于用户通道**（`JwtAuthenticationFilter.java:69-74`）—— 避免"有效用户令牌 + 错误服务令牌"因前者被放行。
6. **`prepare()` 之外不查库**这类对话模块约束没被 auth 破坏，`login` 只做一次 `selectByUsername`。
7. **`OAuthService` 的 `catch (BusinessException e) { throw e; }`**（`OAuthService.java:113-116`）—— 防止带细节的业务异常被下面的 `catch (Exception)` 吞成无信息版本。
8. **JWT 刻意不签发 username**（`JwtTokenProvider.java:58-59`）—— 改了邮箱后旧 token 里的 username 必然过期，需要用户信息就走 `/auth/me`。

---

## 六、修复优先级建议

| 顺序 | 事项 | 工作量 | 风险 |
|---|---|---|---|
| 1 | `npm install` 把 zustand 装上 | 1 分钟 | 无 |
| 2 | `permit-all` 加 `/auth/logout` | 1 行 | 无 |
| 3 | `OAuthService` Google 分支 null-safe 取值 | 4 行 | 低 |
| 4 | `GlobalExceptionHandler` 补 `MissingServletRequestParameterException` | 8 行 | 无 |
| 5 | 注册/登录邮箱 `trim().toLowerCase()` | 3 行 | 低（存量数据大小写混杂，需一次性 `UPDATE` 归一） |
| 6 | 注册捕 `DuplicateKeyException` → `USERNAME_EXISTS` | 6 行 | 无 |
| 7 | OAuth 按邮箱合并前校验 `verified`（或改为不自动合并） | 15 行 | **中，涉及产品行为** |
| 8 | `CurrentUserVO.id` 改 String + 前端 `types/auth.ts` 同步 | 5 行 | 低 |
| 9 | `request.ts` 加单飞刷新 | 15 行 | 中 |
| 10 | `token_version` 做改密失效 | 需加 Flyway 脚本 | 高，涉及表结构 |
| 11 | `docs/api.md` 重写认证章节 | 文档 | 无 |

1~6 是"改完就能交付"的量。7 需要产品确认（要不要自动合并账号）。10 涉及新迁移脚本，得先跟涛哥确认 `V1.6.x` 之后用哪个版本号（按 `docs/08` §6.1 一人一号，基础 A 归王凝，我们不该占）。

---

## 七、验证方式（避免假绿）

本项目踩过 5 次假绿，这里列具体判据：

| 结论 | 判据 | 怎么复现 |
|---|---|---|
| 前端依赖缺失 | `npx tsc --noEmit` 错误全在 `authStore.ts` 且首条是 `TS2307 Cannot find module 'zustand'` | 已实跑，10 条 |
| 后端能编译 | `./mvnw -o compile` 退出码 0 | 已实跑 |
| 后端 auth 测试绿 | `./mvnw -o test -Dtest="AuthControllerRefreshTest,UserServiceImplOAuthTest"` 退出码 0 | 已实跑，3 个用例全过 |
| Google OAuth 写 "null" | 读码即可判定，`String.valueOf((Object)null)` 行为是 JLS 保证的 | 无需运行 |
| 二次解码会抛 | `node -e 'decodeURIComponent("100%")'` → `URIError` | 已实跑确认 |
| `logout` 401 | 需要真起服务 + 过期 token 实测，**当前未验证**，属于静态推演 | 待补 |

> **明确标注**：第 6 条（logout 401）是我读码推演出来的，没有实测。因为要造一个"过期但签名有效"的 token 再打真实接口，工作量比改代码还大。如果要验证，最省事的办法是临时把 `JWT_EXPIRE_SECONDS` 设成 60，登录后等 60 秒再点退出。

---

## 八、一句话总结

**主干逻辑是对的，坑全在边界。** 优先修 1（起不来）、2.3（登不掉）、2.1（昵称显示 null）这三处 —— 前两个是用户可感知的，第三个是数据污染。`2.2 账号接管`是唯一有安全实质的问题，但取决于产品是否真的要接真实第三方登录。
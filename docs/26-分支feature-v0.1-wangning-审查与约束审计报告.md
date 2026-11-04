# 分支 `feature/v0.1/wangning` 代码审查与约束审计报告

> **审计对象**：`origin/feature/v0.1/wangning` @ `de88734`（基础 A 王凝）
> **审计基准**：`main` @ `2187b17`（已 `git pull` 最新）
> **审计日期**：2026-10-28
> **变更规模**：40 文件，+2113 / −212
> **审计视角**：是否越界修改骨架既有资产、是否重复定义已有能力、是否破坏接口兼容性、是否违反团队强制规范（`docs/08` 包结构、`docs/12` trace 方案、`docs/api.md` 契约、§5 数据库规范）

---

## 0. 一句话结论

> **方向对的，实现有 4 个会导致功能不可用的硬缺陷，其中 1 个是安全泄漏。**
>
> ✅ **无合并冲突**，可以合。但合之前必须修 **P0-1（traceId 格式与后端校验对不上）** 和 **P0-2（真实 OAuth Client ID 进仓库）**，
> 否则前端所有请求的 traceId 全部被判非法、兜底重生成 → **S1 前端携带 traceId 这条骨架约束等于没做**，
> 全链路追溯彻底失效，而且日志里根本看不出来（后端只打一条 WARN 就换号了）。

---

## 1. 变更文件清单（按模块归类）

### 1.1 后端 `minicoze-server`（13 文件，+392 / −41）

| 文件 | 类型 | 说明 |
|---|---|---|
| `auth/entity/Workspace.java` | 新增 | 个人空间实体 |
| `auth/mapper/WorkspaceMapper.java` | 新增 | 持久层，含 `selectByUserId` |
| `auth/service/WorkspaceService.java` | 新增 | 服务接口 |
| `auth/service/impl/WorkspaceServiceImpl.java` | 新增 | 实现 |
| `auth/vo/WorkspaceVO.java` | 新增 | 出参 VO |
| `auth/service/impl/UserServiceImpl.java` | 修改 | 注册/OAuth 后补建空间；`toCurrentUserVO` 挂 workspace |
| `auth/vo/CurrentUserVO.java` | 修改 | 加 `workspace` 字段；**删双参构造器** |
| `auth/controller/AuthController.java` | 修改 | `/me` 改抛异常；删 `TokenVO` import |
| `auth/vo/TokenVO.java` | **删除** | 理由：Cookie 下发方案，响应体不再返回令牌 |
| `config/OAuthProperties.java` | 修改 | **删 `redirectUri` 配置项** |
| `common/ResultException.java` | **新增** | ⚠️ 与既有 `BusinessException` 重复 |
| `db/migration/V1.6.2__create_workspace_table.sql` | 新增 | 建 `workspace` 表 + 存量补齐 |
| `test/.../UserServiceImplOAuthTest.java` | 新增 | 4 个 OAuth 分支用例 |

### 1.2 前端 `minicoze-web`（25 文件，+1721 / −171）

| 分类 | 文件 |
|---|---|
| **基础设施** | `utils/trace.ts`★新建、`utils/token.ts`★新建、`utils/request.ts`改、`utils/message.ts`改、`store/authStore.ts`★新建、`store/index.ts`改、`types/auth.ts`★新建 |
| **页面** | `pages/LoginPage.tsx`★、`RegisterPage.tsx`★、`OAuthCallbackPage.tsx`★、`ProfilePage.tsx`★、`AppWelcomePage.tsx`改、`NoFoundPage.tsx`改 |
| **组件/布局** | `layouts/AppLayout.tsx`改、`components/OAuthLoginButtons.tsx`★、`components/PageLoading.tsx`★、`components/status/index.ts`★ |
| **路由/入口** | `router/index.tsx`改、`main.tsx`改 |
| **配置** | `.env.development`改★、`.env.production`改★、`package.json`改、`package-lock.json`改 |

### 1.3 其他
`.gitignore` +3（忽略 `mcz-ck.txt` cookie jar —— 合理）

### 1.4 未触及（符合预期）✅
`common/Result`、`ErrorCode`、`GlobalExceptionHandler`、`SecurityConfig`、`TraceIdFilter`、`TraceIdContext`、`conversation/`、`agent/`、`knowledge/`、`workflow/`、`openapi/`、`plugin/` —— **全部零改动**。基础 A 没有越界碰他人模块，这一点做得对。

---

## 2. 违规项清单（按严重度排序）

### 🔴 P0-1 —— traceId 格式与后端校验完全不兼容，**S1 骨架约束被打穿**

**位置**：`minicoze-web/src/utils/trace.ts:26`（`generateTraceId`）+ `minicoze-web/src/utils/request.ts:22`

前端生成：
```ts
return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20, 32)}`;
// 产出：0192f3a1-4b2c-7d3e-8f01-23456789abcd  ← 36 字符，含 4 个连字符
```

后端校验（`TraceConstants.java:44`）：
```java
public static final Pattern HEX32 = Pattern.compile("^[0-9a-f]{32}$");
```

**后果链条**：
1. `TraceIdFilter.doFilterInternal:52` → `TraceIdContext.resolve(header)`
2. `normalize()` 正则不匹配 → 返回 `null`
3. `resolve()` 走兜底 → **`log.warn("上游 traceId 非法，已兜底重生成")`** + 换成一个新的 32 位 hex
4. **每个请求都换号** → 前端 `X-Trace-Id` 与后端实际使用的 traceId **永远不是同一个**

**为什么这是最严重的问题**：
- 骨架约束 **S1「前端每次请求携带 trace_id」** 名义上实现了，实质上**完全无效**
- 前端以为自己传递了 traceId，实际链路里跑的是后端随机生成的另一个号 → **排查时按前端日志里的 traceId 查后端，一条都查不到**
- 后端只打一条 WARN 就静默换号，**没有任何地方会报错**，联调时几乎不可能发现
- 同时污染告警：`docs/12` 与我的审计都明确「非法值才 WARN」，但现在**每个请求都 WARN** → 与当初 healthcheck 刷屏同类问题

**修复（二选一，推荐 A）**：

**A. 改前端，去掉连字符（最小改动、与契约一致）**
```ts
// trace.ts
export function generateTraceId(): string {
  // 与契约一致：32 位小写 hex（UUID 去掉横线）
  return uuidv7Bytes().map(b => b.toString(16).padStart(2, '0')).join('');
}
```
顺带：UUIDv7 的时间前缀在 hex 串里天然保序，**去掉连字符不损失任何特性**，还省 4 个字节。

**B. 放宽后端正则**（不推荐）
需要同时改 `TraceConstants.HEX32`、`docs/api.md` §0.0、`docs/12` §375、B/C/F 文档、数据库 `VARCHAR(32)` 列宽 → **跨 4 个模块的连锁改动**，为的只是兼容一个 36 字符串。

**判决：必须走 A。** 契约白纸黑字写「32 位小写 hex」，前端单方改成 UUID 格式属于破坏既有契约。

---

### 🔴 P0-2 —— 真实 GitHub OAuth Client ID 提交进仓库，**且与自己的注释自相矛盾**

**位置**：`minicoze-web/.env.development:14`

```bash
# ===== OAuth 配置（本地开发占位，真实 ID 禁止写入仓库）=====
# 如需本地测试 GitHub 登录，复制本文件为 .env.development.local（被 .gitignore 忽略），
# 然后填入你从 GitHub Developer Settings 申请的 Client ID。
VITE_GITHUB_CLIENT_ID=Ov23lirxQjGuFYzGexCh   # ← 这就是真实 ID
```

**自相矛盾**：上面的注释写「真实 ID 禁止写入仓库」「复制为 `.env.development.local` 再填」，**下面紧接着就把真实 ID 写进去了**。

**严重性说明**：
- OAuth **Client ID 本身不是密钥**（它会在浏览器授权 URL 里明文出现），泄漏的直接危害有限
- **但**：① 它绑定了固定的 `redirect_uri` 白名单，等于把团队的 GitHub OAuth 应用暴露给所有能读这个公开仓库的人；② 一旦有人用它做钓鱼授权页，追责会指向这个 Client ID；③ 更关键的是**这暴露了流程问题** —— 说明提交人认为「ID 不算秘密」，那么 **Client Secret 未来被同样处理的风险很高**
- 该 ID 已在 `9375cc1` 提交（此前历史中），**不是本次新引入**，但本次审计基准是 main，问题确实进主干

**修复**：
```bash
# .env.development
VITE_GITHUB_CLIENT_ID=            # 留空，本地用 .env.development.local

# .gitignore 已有 *.local 忽略规则的话无需再加；确认一下
```
**并且**：在 GitHub OAuth App 后台**建议轮换该 Client ID**（或至少确认 `redirect_uri` 白名单里没有多余域名）。

---

### 🔴 P0-3 —— `updated_at` 永不自动更新，`@TableField(fill = ...)` 是空承诺

**位置**：`auth/entity/Workspace.java:31-35`

```java
@TableField(fill = FieldFill.INSERT)
private LocalDateTime createdAt;

@TableField(fill = FieldFill.INSERT_UPDATE)
private LocalDateTime updatedAt;
```

**问题**：项目**没有 `MetaObjectHandler` 实现**（已全仓确认，`grep -rl MetaObjectHandler` 空结果）。MyBatis-Plus 的 `fill` 只是标记，**必须有 `MetaObjectHandler` 才会真正填充**，否则注解完全无效。

**但 `WorkspaceServiceImpl` 里手写了 `setCreatedAt` / `setUpdatedAt`**，所以「插入」这一半侥幸能用。**「更新」这一半完全失效** —— 目前没有人更新 workspace，所以现在不炸；一旦后续加「重命名空间」功能，`updatedAt` 会永远停在创建时间。

**顺带发现（既有欠账，非本分支引入）**：`auth/entity/User.java:38-42` 也有同样的 `@TableField(fill = ...)`，而 `UserServiceImpl.updateProfile` 是手写 `setUpdatedAt(LocalDateTime.now())` 的。**同一个坑，两处踩，说明缺一个全局 `MetaObjectHandler`。**

**修复（推荐）**：
```java
// common/config/MybatisMetaObjectHandler.java（基础层，一次解决两处）
@Component
public class MybatisMetaObjectHandler implements MetaObjectHandler {
    @Override
    public void insertFill(MetaObject metaObject) {
        LocalDateTime now = LocalDateTime.now();
        strictInsertFill(metaObject, "createdAt", LocalDateTime.class, now);
        strictInsertFill(metaObject, "updatedAt", LocalDateTime.class, now);
    }
    @Override
    public void updateFill(MetaObject metaObject) {
        strictUpdateFill(metaObject, "updatedAt", LocalDateTime.class, LocalDateTime.now());
    }
}
```
加上之后，`WorkspaceServiceImpl` 与 `UserServiceImpl` 里的手工 `setXxxAt` 可以删掉（`fill` 才名副其实）。

> ⚠️ 这条属**基础层改动**，需要和骨架负责人（涛哥）协调，不是王凝一个人能定的。

---

### 🔴 P0-4 —— `common/ResultException.java` 重复定义既有能力

**位置**：`common/ResultException.java`（新增 23 行）

既有的 `common/exception/BusinessException.java` 功能完全一致：
| 对比项 | `BusinessException`（既有） | `ResultException`（新增） |
|---|---|---|
| 继承 | `RuntimeException` | `RuntimeException` |
| 字段 | `ErrorCode errorCode` | `ErrorCode errorCode` |
| 构造器 | `(ErrorCode)` / `(ErrorCode, String)` | `(ErrorCode)` / `(ErrorCode, String)` |
| `getCode()` | ✅ 有（给 `Result.fail` 用） | ❌ 无 |

**更严重的是它根本没人用**：全仓 `grep -rn ResultException` → **0 处引用**。它是死代码。

**并且它放在 `common/` 根目录**，而 `docs/08` §1.1 明确写 `common/` 子包白名单只允许 `constant` / `model`，异常类既有的正确位置是 `common/exception/`。

**修复**：**直接删除 `ResultException.java`**。如果王凝在自己的分支里曾用过，统一改成 `BusinessException`（两者 API 99% 兼容，只差 `getCode()`，而 `BusinessException` 有）。

---

### 🟡 P1-1 —— 删除 `OAuthProperties.redirectUri` 属破坏性配置变更，需确认无使用方

**位置**：`config/OAuthProperties.java`（删 `redirectUri` 字段 + getter/setter）+ `application.yml:151`

**判定**：
- ✅ **技术上安全**：全仓 `grep -rn getRedirectUri` → **0 引用**（`OAuthController` 用的是 `@RequestParam String redirectUri`，不走配置）
- ⚠️ **但属破坏性变更**：`application.yml` 里删掉了 `minicoze.oauth.redirect-uri` 这个 key。如果有人（或 CI/CD 的 helm/k8s 配置）依赖这个 key 存在，会静默失效
- ⚠️ **违反变更纪律**：`config/` 是基础层，`docs/08` §1.1 明确「基础层全员共用，任何模块**都不得修改其内部结构**」。删一个配置项属结构变更

**结论**：**技术正确，流程不合规**。需在群里同步一句「`minicoze.oauth.redirect-uri` 已废弃，回调地址改由前端传参」，或者更稳的做法 —— 保留字段标 `@Deprecated`，下个迭代再删。

---

### 🟡 P1-2 —— `workspace` 表建表 SQL 违反团队数据库规范三处

**位置**：`db/migration/V1.6.2__create_workspace_table.sql`

| # | 违规点 | 团队规范（§5） | 实际写法 |
|---|---|---|---|
| 1 | **主键自增** | 「BIGINT 雪花主键（**应用层生成，DB 不自增**）」 | `id BIGSERIAL PRIMARY KEY` |
| 2 | **物理外键** | 「**不建物理外键**（含模块内），6 人并行迁移互不阻塞」 | `CONSTRAINT fk_workspace_user FOREIGN KEY (user_id) REFERENCES "user"(id) ON DELETE CASCADE` |
| 3 | **级联删除** | 「**禁 `ON DELETE CASCADE`**，级联写代码」 | `ON DELETE CASCADE` |

**现实情况（必须说清）**：
- 规范是**核心 E 落地时定的**（`MEMORY.md` §5），而 `V1.6.0__create_user_table.sql`（基础 A 自己的）**也是 `BIGSERIAL`**，实体也是 `@TableId(type = IdType.AUTO)`
- 所以「BIGSERIAL」在 `auth` 域**已是既成事实**，本分支只是延续了基础 A 自己的既有实践 —— **不算本分支新引入的违规**
- 但 **物理外键 + `ON DELETE CASCADE` 是本分支新引入的**，之前 `user` 表**没有外键**

**`ON DELETE CASCADE` 的具体风险**：
一旦用户被删（`DELETE FROM "user"`），`workspace` 行会被数据库**静默连带删除**。而团队规范要求「级联写代码」，因为：
- 数据库级联**不触发应用层日志/审计**
- 未来若 `workspace` 挂上更多子表（如 `workspace_member`），级联会**层层扩散**，一次误删整条业务链
- 与「软删统一用 `deleted_at`」冲突：软删用户时行还在，级联根本不会触发，**外键形同虚设**

**修复建议**：
```sql
-- 去掉物理外键与级联，改为应用层保证
DROP CONSTRAINT fk_workspace_user;
-- 保留 user_id 上的 UNIQUE + 普通索引即可
```
如果坚持要外键（保证引用完整性），**至少去掉 `ON DELETE CASCADE`**，改成 `ON DELETE RESTRICT`（宁可报错也不要静默删数据）。

> ⚠️ **Flyway 警告**：如果这个脚本**已经在任何环境执行过**，改动会触发 `Migration checksum mismatch` 导致全库启动失败。必须走「开新版本号 `V1.6.3__drop_workspace_fk.sql`」而不是改 `V1.6.2`。若仅在本地跑过，`DELETE FROM flyway_schema_history WHERE version='1.6.2'` + 删表后可重跑。

---

### 🟡 P1-3 —— `AuthController.me` 的异常处理改动方向正确，但有边界缺口

**位置**：`auth/controller/AuthController.java:126-136`

**改法**：
```java
// 改前：try-catch 住 BusinessException 后 return Result.fail(...) → HTTP 200
// 改后：直接 throw BusinessException → GlobalExceptionHandler 转真实 401
Long userId = CurrentUserHolder.requireUserId();
if (user == null) {
    throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户不存在");
}
```

**✅ 这个改动是对的，且注释写得专业**：
> 「直接 return 会被序列化成 HTTP 200，而前端只在 401 上触发刷新令牌与跳登录，200 会让用户卡在假登录态」

完全正确 —— 这与我此前统一 HTTP 状态码口径（E1 决策：401/403 用真状态码）的方向一致。**这是本次分支里质量最高的一处改动。**

**⚠️ 但有一个缺口**：`CurrentUserHolder.requireUserId()` 内部抛的是 `BusinessException(ErrorCode.UNAUTHORIZED)`，这个会被 `GlobalExceptionHandler` 转成 401 —— 没问题。**但 `userService.findById` 返回 null 之外的其它异常（如 DB 连接失败）会落到 `@ExceptionHandler(Exception.class)` → 500**，这是合理的。

**真正的问题**：**`/auth/me` 现在会把「用户不存在」和「令牌无效」都归成 401**，前端拿到 401 就去刷 refresh_token → 刷新成功（因为 refresh token 里的 userId 还在）→ 再拿 `/auth/me` → 还是 401 → **死循环**。

`request.ts:44` 有 `_retry` 标志防一次，但**只防单次**。如果后端持续返回 401，前端会：
```
401 → refresh（成功）→ 重试 /me → 401 → _retry=true 不再刷 → 跳登录页 ✅
```
好的，有 `_retry` 兜住。**结论：不会死循环，可以接受。**

---

### 🟡 P1-4 —— `CurrentUserVO` 删双参构造器是 breaking change，但无使用方

**位置**：`auth/vo/CurrentUserVO.java:39`

删除：
```java
public CurrentUserVO(String username, List<String> authorities) { ... }
```

**核查**：全仓 `grep -n "new CurrentUserVO("` → **只有 1 处**，是 `UserServiceImpl:145` 的 `new CurrentUserVO()` 无参构造。**无使用方，安全。**

**判定**：✅ 可接受，但属公开 API 收窄，建议在 PR 描述里点一句。

---

### 🟡 P1-5 —— `TokenVO.java` 删除，逻辑正确但需同步文档

**位置**：`auth/vo/TokenVO.java`（整文件删除）

**判定**：
- ✅ **正确**：既然改成 httpOnly Cookie 下发令牌，响应体里返回 token 反而是安全隐患（会被 JS 读到，XSS 可窃取）
- ✅ **引用已清理**：`AuthController` 的 `import TokenVO` 同时删了，全仓 `grep TokenVO` → 0 引用
- ⚠️ **但 `docs/08` §? 的迁移表里点名了 `TokenVO`**（`docs/08:178`：「`AuthController`、`LoginRequestDTO`、`TokenVO`、`CurrentUserVO` → `auth/`」），文档需同步说明它已删除

---

### 🟡 P1-6 —— 新增依赖 `styled-components` 只为 1 个组件，`zustand` 未在 `docs/08` 技术栈登记

**位置**：`minicoze-web/package.json`

```json
"styled-components": "^6.1.13",   // 仅在 AppWelcomePage.tsx 用于一个 HeaderLeft
"zustand": "^4.5.5"               // authStore 使用，合理
```

**问题**：
1. `styled-components` **只被 1 个文件、1 个组件用到**（`AppWelcomePage.tsx:280` 的 `HeaderLeft`）。为一个 `styled.div` 引入 60KB+ 的运行时 CSS-in-JS 库，**性价比极低**，用 AntD 的 `theme.useToken()` + inline style 就够了
2. 项目已用 **antd 5 + Tailwind 式 index.css**，再叠一层 CSS-in-JS 会造成三套样式体系并存
3. `docs/08` 的技术栈是**锁定版本**的（React 18.3.1 / Vite 5.4.9 / antd 5.21.6 都是精确版本），本次新增依赖**没有走登记流程**
4. `zustand` 用 `^` 前缀（`^4.5.5`），而项目**其它依赖全是精确版本**（`"axios": "1.7.7"` 无 `^`）→ **风格不一致，且 `^` 会引入不可预期的 breaking**

**修复**：
- `styled-components`：**删掉**，改 inline style 或 CSS 类
- `zustand`：**改成精确版本** `"zustand": "4.5.5"`，并在 `docs/08` 或 `README` 技术栈表补一行

---

## 3. 完整性问题（链路闭环）

### 3.1 trace 链路（S1 前端携带）—— ❌ **名义实现，实质失效**

| 环节 | 状态 | 说明 |
|---|---|---|
| 前端生成 traceId | ✅ 有实现 | `trace.ts` 生成 UUIDv7 |
| 前端注入请求头 | ✅ 有实现 | `request.ts:22` axios 拦截器注入 `X-Trace-Id` |
| **格式与契约一致** | ❌ **不一致** | 36 字符带连字符 vs 后端要求 32 位 hex → **P0-1** |
| SSE 请求带 traceId | ❌ **未覆盖** | `sse.ts` **未改造**（对比 `request.ts` 已改造）→ `POST /api/conversations/chat` 这条**主链路不带 traceId** |
| 前端读响应头 traceId | ❌ 未实现 | `CorsConfig` 已 `exposedHeaders(TraceConstants.HEADER)`，但前端没有任何地方读它 → 排查时前端拿不到后端实际使用的 traceId |

**🔴 追加发现（比 P0-1 更隐蔽）**：`main` 上 `sse.ts` 与分支上 `sse.ts` **完全一样，都没有注入 trace 头**。也就是说：
- **axios 走的普通接口** → 带 traceId（虽然格式错）
- **SSE 走的对话主链路** → **完全不带 traceId**

而 SSE 对话是核心 E 的主场景。**这意味着「前端携带 traceId」这条约束在最重要的那条链路上根本没接。**

---

### 3.2 认证链路 —— ✅ 闭环

| 环节 | 状态 |
|---|---|
| 注册 → 建用户 + 建空间（同事务） | ✅ `@Transactional` + `ensurePersonalWorkspace` |
| 登录 → Cookie 下发 | ✅ `issueCookies` |
| 401 → 刷 refresh → 重试 | ✅ `request.ts` 有 `_retry` + `noRefreshUrls` 白名单，防死循环 |
| 前端守卫 | ✅ `ProtectedRoute` / `GuestGuard` 双层 |
| 登出清理 | ✅ `finally` 里 `setAuthenticated(false)`，后端失败也跳登录 |

**唯一瑕疵**：`authStore` 用 `persist` 存 `user` 对象到 localStorage，同时 `token.ts` 另存一个 `auth_state` 布尔标志 → **两套登录态来源**。`AppLayout` 挂载时 `fetchCurrentUser()` 校准是对的，但 localStorage 里的 `user` 可能是**过期快照**（比如昵称已改），首屏会闪一下旧值。属可接受的小瑕疵。

---

### 3.3 OAuth 链路 —— ✅ 完整，含 state 防 CSRF

- `generateState()` + `sessionStorage` + `verifyOAuthState()` 消费即删 → ✅ 正确
- `handled` ref 防 React 18 StrictMode 双执行 → ✅ 细节到位
- 后端 `email_verified` **未校验**（⚠️ 既有问题，非本分支引入）：`OAuthService:207` 只取 `primary` 的 email，**不检查 `verified` 字段** → **未验证邮箱可冒充**。这是**既有安全缺口**，建议单独提 issue。

---

## 4. 合并预演

```
git merge-tree <merge-base> main origin/feature/v0.1/wangning
→ 无冲突
```

**✅ 可以直接合。** 唯一要小心的是 `application.yml`（本分支删了 oauth redirect-uri），如果 main 同期也有人改这个文件，需要复查。

---

## 5. 合入前置清单

| 优先级 | 项 | 归属 | 说明 |
|---|---|---|---|
| **P0** | **traceId 去掉连字符，改成 32 位 hex** | 基础 A（王凝） | 否则 S1 约束完全失效（§P0-1） |
| **P0** | **`.env.development` 清空真实 Client ID** | 基础 A（王凝） | 顺手建议轮换该 OAuth App（§P0-2） |
| **P0** | **删除 `common/ResultException.java`** | 基础 A（王凝） | 重复 + 死代码（§P0-4） |
| P0 | `MetaObjectHandler` 缺失 | **基础层（涛哥）** | 一次解决 `User` 与 `Workspace` 两处（§P0-3） |
| P1 | `sse.ts` 补 trace 头注入 | 基础 A + 核心 E | 对话主链路当前无 traceId（§3.1） |
| P1 | `workspace` 表去掉物理外键与 `ON DELETE CASCADE` | 基础 A | 若已执行过，**必须开 `V1.6.3` 改，不能改 `V1.6.2`**（§P1-2） |
| P1 | 删除 `styled-components`；`zustand` 改精确版本 | 基础 A | 依赖未登记（§P1-6） |
| P1 | 群内同步 `minicoze.oauth.redirect-uri` 已废弃 | 基础 A | 破坏性配置变更（§P1-1） |
| P2 | `docs/08` 迁移表补注 `TokenVO` 已删除 | 组长 | 文档同步（§P1-5） |
| P2 | `OAuthService` 补 `email_verified` 校验 | 基础 A | **既有缺口**，非本次引入，建议单独 issue |

---

## 6. 需要你确认的点

| # | 问题 | 为什么我不自己判断 |
|---|---|---|
| **Q1** | **traceId 格式到底以谁为准？** 契约写「32 位小写 hex」，王凝实现成 UUIDv7 带连字符。是前端改（推荐），还是契约放宽？ | 涉及「前端是否有权单方改变契约」这个原则问题，且放宽要改 4 个模块 |
| **Q2** | `workspace` 的 `BIGSERIAL` + 物理外键，是承认基础 A 域既有实践（`user` 表也是 BIGSERIAL），还是要求这个新表就按 §5 规范来？ | 规范与实际的分歧，你拍板 |
| **Q3** | `MetaObjectHandler` 谁来写？这是基础层改动，王凝改不动，我也可以顺手写 | 归属问题 |
| **Q4** | `sse.ts` 的 trace 头注入归谁？基础 A 提供了 `trace.ts`，但 `sse.ts` 是核心 E 的资产 | 跨模块 |
| **Q5** | 真实 OAuth Client ID + Secret 的存放流程，群里定过吗？`.env.development.local` 靠自觉，没有强制机制 | 流程问题 |

---

## 7. 优点（该说的也说）

1. **后端零越界** —— `common/` `security/` `conversation/` `agent/` 等他人模块**一个字节没碰**，基础 A 的边界意识很清楚
2. **`AuthController.me` 的改动质量高** —— 不只改对了代码，注释还把「为什么不能 return」讲透了，是本次分支最好的一处
3. **OAuth state 防 CSRF 完整** —— `sessionStorage` + 消费即删 + React 18 StrictMode 双执行防护，细节都想到了
4. **`request.ts` 的 401 刷新逻辑严谨** —— `_retry` 标志 + `noRefreshUrls` 白名单 + 登录页豁免，三道防线，没有死循环
5. **测试有真实价值** —— `UserServiceImplOAuthTest` 4 个用例覆盖了 OAuth 的全部 4 个分支，且注释写明「如果以后改成每次登录刷新昵称，这个用例会失败」，**用测试固化决策**，这是好习惯
6. **`.gitignore` 加 `mcz-ck.txt`** —— 意识到 curl cookie jar 含有效 JWT，主动加忽略，安全意识在线

---

## 8. 附：本次审计使用的核对命令（可复现）

```bash
# trace 格式对照
grep -n "0-9a-f" minicoze-server/src/main/java/com/minicoze/server/common/constant/TraceConstants.java
git show origin/feature/v0.1/wangning:minicoze-web/src/utils/trace.ts

# 重复类核查
grep -rn "ResultException" --include=*.java minicoze-server/src/   # → 0 引用

# MetaObjectHandler 缺失
grep -rln "MetaObjectHandler" --include=*.java minicoze-server/src/main/java/   # → 空

# 密钥泄漏
git grep -nE "client_secret|ghp_|sk-" origin/feature/v0.1/wangning -- minicoze-web/

# 合并冲突预演
git merge-tree $(git merge-base main origin/feature/v0.1/wangning) main origin/feature/v0.1/wangning
```
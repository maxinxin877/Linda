# 后端包结构说明（minicoze-server）

- 根包：`com.minicoze.server`
- 结构方案：`docs/09-后端包结构改造方案.md`（包结构）、`docs/08-后端包结构与命名规范.md`（命名与依赖）
- 本文件是**落到代码旁的速查版**，冲突时以`docs/09` 为准。

##两级结构：基础层 + 模块层

```
server/
├── MinicozeServerApplication.java
│
├── common/       🔒 基础层：统一响应、错误码、异常、常量、跨端契约对象
├── config/       🔒 基础层：CORS / HTTP 客户端 / 安全 / Knife4j 配置
├── security/     🔒 基础层：JWT 签发解析、认证过滤器、401/403 响应
├── system/       🔒 平台运维：健康检查
│
├── auth/         📌 认证与用户身份
├── agent/        📦 核心 A：单Agent 搭建
├── knowledge/    📦 核心 B：RAG 知识库
├── workflow/     📦 核心 C：工作流
├── openapi/      📦 核心 D：SDK / 公开 API
├── conversation/ 📦 核心 E：对话链路（对话 / 消息 / 链路）
└── plugin/       📦 核心 F：插件工具
```

🔒 基础层：全员共用，**任何模块都不得修改其内部结构**
📦 模块层：一级包 = 一个业务模块，谁改谁负责，模块内代码互不干涉
📌 认证是独立能力，不塞进 `common`

## 模块内统一六层

每个业务模块包内部结构**完全一致**：

```
<module>/
├── controller/       XxxController        接口层
├── service/          XxxService           业务接口（只放接口）
│   └── impl/         XxxServiceImpl       业务实现
├── mapper/           XxxMapper            持久层（不加 Impl 后缀）
├── entity/           XxxEntity            数据库实体
├── dto/              XxxDTO               入参
└── vo/               XxxVO                出参
```

首次在该模块写代码时，删掉对应子目录下的 `.gitkeep`。

## 依赖方向

**模块内**：`controller → service → mapper → entity`；
`dto` / `vo` 是跨层数据载体，不被下层反向依赖。

**跨模块**：

```
模块 A ──调用──▶ 模块 B
✅ 允许：模块 B 的 Service 接口，或模块 B 的对外 HTTP 接口
❌ 禁止：直接引用模块 B 的 Mapper、Entity、ServiceImpl
```

> 例：核心 E（`conversation`）需要调用核心 B 的知识库检索、核心 F 的插件执行、
> 核心 C 的工作流执行时，**只能走对方的 Service 接口或 HTTP 接口**。
> 直接引Mapper 会导致对方一改字段就编译失败，联调期扯皮无休止。

## `common` 不是垃圾桶

1. 子包白名单：只允许 `constant/` 与 `model/`
2. 业务代码禁止进入（无 Service / Mapper / Entity / Controller）
3. `common/model` 只放跨端契约对象，业务 VO 一律放模块内 `vo/`
4. 判定：只被一个模块用 → 模块内；两个以上 → common；**判不准先放模块内**

## 硬性约束

| 约束 | 内容 |
| --- | --- |
| 🔴 context-path | `server.servlet.context-path: /api`，Controller 的 `@RequestMapping` **不得再写 `/api` 前缀**，否则拼成 `/api/api/...` 直接 404 |
| 🔴 不建 MyBatis XML | `src/main/resources/mapper/` **不创建**，统一注解式 |
| 不引入 Micrometer | 链路追踪用 MDC + 手工 `traceId` 透传（`%X{traceId}`） |
| Filter 不声明为 Bean | 由 `SecurityConfig` 手动 `new` + 注册，否则会被容器重复注册导致执行两遍 |
| 不用 Lombok | DTO / VO 用 Java 17 `record`（语言特性，零环境配置风险）；Entity 手写 getter/setter，依赖用显式构造器 |
| Flyway | `V0__baseline.sql` 骨架基线不动；业务表用**各模块专属版本号**前缀，禁止占用他人版本号 |

## Flyway 版本号（团队约定：一人一个）

基线脚本为 `V0__baseline.sql`（刻意用 V0，骨架期仅 `SELECT 1` 打通链路）。
业务表由各模块负责人用**自己的专属版本号**前缀提交，**禁止占用他人版本号**，
从根本上避免多人并行提交撞版本号：

| 版本号 | 编号 | 模块 | 负责人 |
| --- | --- | --- | --- |
| `V1.0` | 核心 A | 单 Agent 搭建 | 甘家源 |
| `V1.1` | 核心 B | RAG 知识库管理 | 林陆川 |
| `V1.2` | 核心 C | 工作流（自定义节点版） | 胡梅 |
| `V1.3` | 核心 D | Agent SDK / API 封装 | 马均欣 |
| `V1.4` | 核心 E | 对话页面（后端链路） | 朱涛 |
| `V1.5` | 核心 F | 插件 / 工具调用 | 胡梅 |
| `V1.6` | 基础 A | 前端框架 + 用户身份 + 插件工具 | 王凝 |
| `V1.7` | 基础 B | 平台主设计 + 文件资源 + 知识库内容 | 刘静怡 |
| `V1.8` | 基础 C | 对话页 UI 与工作流画布 | 李想 |
| `V1.9` | 基础 D | 全链路 trace_id、模型配置管理 | 陈睿 |

同一模块需追加脚本时用 `V1.4.1` 这类三位序号（Flyway 按数值比较，`V1.4.1` > `V1.4`）。

已执行脚本**禁止修改**（Flyway 校验 checksum，改动会导致启动失败）。

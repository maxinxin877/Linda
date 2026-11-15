# miniCoze

迷你Coze —— 类 Coze 的 AI 应用平台**基础骨架**（monorepo）。本阶段只交付：目录结构、模块职责、接口占位、启动方式、部署骨架。

**明确不包含**：用户、权限、智能体、工作流、插件、知识库、模型接入等业务逻辑；不含数据库表设计、SQL、Mapper、Entity、Repository 或任何持久层业务代码。

## 1. 版本锁定

| 模块 | 技术 | 锁定版本 |
| --- | --- | --- |
| 前端 | React + TypeScript + Vite + Ant Design | React 18.3.1（不用 19）、antd 5.21.6、vite 5.4.9、typescript 5.6.3、axios 1.7.7、react-router-dom 6.26.2、Node 22 |
| 后端 | Spring Boot + Java + MyBatis-Plus（单 Maven 工程） | Spring Boot 3.3.4、Java 17、mybatis-plus-spring-boot3-starter 3.5.7（禁止 mybatis-plus-boot-starter） |
| AI 模块 | Python + FastAPI + Uvicorn | Python 3.12、fastapi 0.115.6、uvicorn[standard] 0.32.1、httpx 0.27.2、pydantic 2.9.2、pydantic-settings 2.6.1 |
| 数据库 | PostgreSQL | postgres:16-alpine |
| 数据库迁移 | Flyway | flyway-core + flyway-database-postgresql（版本由 Spring Boot 3.3.4 统一管理，**勿手写版本号**） |
| 接口鉴权 | Spring Security + JWT | spring-boot-starter-security（版本由 Boot 管理）+ jjwt 0.13.0（api 编译期、impl/jackson 运行期），算法**显式固定 HS256** |
| 容器 | JDK / Nginx / Node | eclipse-temurin:17-jdk（构建）+ eclipse-temurin:17-jre（运行）、nginx:1.27-alpine、node:22-alpine、python:3.12-slim |
| Maven Wrapper | apache/maven-wrapper | 3.3.2（distribution: apache-maven-3.9.9） |
| 接口文档 | Knife4j（OpenAPI 3 / Jakarta） | knife4j-openapi3-jakarta-spring-boot-starter 4.5.0 + springdoc-openapi-starter-webmvc-ui **2.3.0**（**不可**升到 2.4.0+：springdoc 自 2.4.0 起把 `SpringDocConfigProperties.groupConfigs` 由 `List` 改为 `Set`，Knife4j 4.5.0 会抛 `NoSuchMethodError`） |

## 2. 端口与路径约定

| 用途 | 端口 | 说明 |
| --- | --- | --- |
| 前端 Vite dev server | 3000 | vite.config.ts 显式设置（不是默认 5173），可用 WEB_PORT 覆盖 |
| Spring Boot | 8080 | 容器内 8080，`server.servlet.context-path: /api` |
| Python AI 服务 | 8000 | 容器内固定 8000；生产不发布宿主机，仅内网 `ai-service:8000` |
| Nginx（唯一对外入口） | `${NGINX_PORT:-80}` | 用变量避免宿主机 80 被占用 |
| PostgreSQL | 5432 | 开发环境映射宿主机，生产可只内网 |

路径前缀归属（严格一致，禁止出现 `/api/api`、`/ai/ai`）：

| 环节 | 处理 | 结果 |
| --- | --- | --- |
| 前端 baseURL | `VITE_API_BASE_URL=/api` | 请求 `/api/health` |
| Vite dev proxy | `/api` → `http://localhost:8080`，**不 rewrite** | 后端收到 `/api/health` |
| Spring Boot | context-path `/api` + Controller `/health` | 对外 `/api/health` |
| Nginx `/api/` | `proxy_pass http://backend:8080;`（结尾无 `/`） | 后端收到 `/api/health` |
| Spring → Python | `AI_SERVICE_URL=http://ai-service:8000`（不含 `/ai`）+ 代码内拼 `/ai/chat` | `http://ai-service:8000/ai/chat` |
| Python 路由 | `APIRouter(prefix="/ai")` | `/ai/health` |
| Nginx `/ai/` | `proxy_pass http://ai-service:8000;`（保留前缀） | AI 收到 `/ai/health`，仅供内部调试 |

## 3. 本地启动

### 3.1 准备环境变量

```bash
cp .env.example .env      # Windows: copy .env.example .env
```

### 3.2 Python AI 服务（端口 8000）

```bash
cd minicoze-ai
python -m venv .venv
# Windows: .venv\Scripts\activate      macOS/Linux: source .venv/bin/activate
pip install -r requirements.txt
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

验证：

```bash
curl http://localhost:8000/ai/health
curl -N -X POST http://localhost:8000/ai/chat/stream -H "Content-Type: application/json" -d "{\"message\":\"hi\"}"
```

### 3.3 Spring Boot（端口 8080，需本机 JDK 17）

```bash
cd minicoze-server
# Windows
mvnw.cmd spring-boot:run
# macOS / Linux（首次需 chmod +x mvnw）
./mvnw spring-boot:run
```

说明：仓库已内置 Maven Wrapper 3.3.2，宿主无需预装 Maven；首次运行会下载 wrapper jar 与 Maven 3.9.9 到 `~/.m2/wrapper`。若 `./mvnw` 报权限不足，执行 `chmod +x mvnw`；Windows 请用 `mvnw.cmd`，不要直接执行 `mvnw`。

验证：

```bash
curl http://localhost:8080/api/health
curl -N -X POST http://localhost:8080/api/chat/stream -H "Content-Type: application/json" -d "{\"message\":\"hi\"}"
```

接口文档（Knife4j，随服务启动）：

- Knife4j UI：<http://localhost:8080/api/doc.html>
- OpenAPI JSON：<http://localhost:8080/api/v3/api-docs>；分组 JSON：<http://localhost:8080/api/v3/api-docs/minicoze-server>
- 经 Nginx 网关访问即把上面的 `8080` 换成 `${NGINX_PORT}`（默认 80）
- 开关：`DOC_ENABLED`（默认 `true`，生产置 `false`）；分组与扫描包见 `application.yml` 的 `springdoc.group-configs`

### 3.4 前端（端口 3000）

```bash
cd minicoze-web
npm install
npm run dev          # http://localhost:3000
```

Vite 代理：`/api` → `http://localhost:8080`，`/ai` → `http://localhost:8000`（均保留前缀、不缓冲，`ws: false`）。

## 4. Docker Compose 启动

```bash
cp .env.example .env
docker compose up -d --build
docker compose ps          # 期望 frontend / backend / ai-service / postgres / nginx 均为 healthy
```

验收（第 0 项定义的“可运行”）：

```bash
# 三个 health 接口均返回 HTTP 200 且结构一致
curl -i http://localhost:${NGINX_PORT:-80}/api/health
curl -i http://localhost:${NGINX_PORT:-80}/ai/health
curl -s http://localhost:8000/ai/health        # 直连容器映射端口（开发环境）

# 占位登录：任意非空用户名/口令即可签发 JWT（APP_ENV=prod 时禁用）
curl -s -X POST http://localhost:${NGINX_PORT:-80}/api/auth/login \
  -H "Content-Type: application/json" -d '{"username":"demo","password":"123456"}'
```

> ⚠️ 骨架期的 `/api/chat`、`/api/chat/stream`、`/api/agents`、`/api/workflows`
> 均为零业务占位接口，已随包结构改造（见 `docs/09`）**全部删除**，不再提供。
> 流式对话接口由核心 E 在 `conversation` 模块实现。

启停与日志：

```bash
docker compose logs -f backend ai-service
docker compose down            # 保留数据卷；加 -v 会删除 pgdata
```

服务清单与依赖：`backend` 依赖 `postgres`（`service_healthy`）与 `ai-service`（`service_started`）；`nginx` 依赖三个业务容器（`service_started`）；全部接入自定义网络 `minicoze-net`；数据使用命名卷 `minicoze-pgdata`；全部容器 `restart: unless-stopped`。

**端口冲突排查**：若宿主机已有服务占用 `5432`（本机已装 PostgreSQL）或 `80`，`docker compose up -d` 会报 `Bind for 0.0.0.0:5432 failed: port is already allocated`，此时 postgres/nginx 起不来、其余容器仍会启动。在 `.env` 中改 `POSTGRES_PORT=15432`、`NGINX_PORT=8081` 后重新 `docker compose up -d` 即可；容器间通信走 `minicoze-net` 网络，不受宿主机端口影响。

### 数据库迁移（Flyway）

- **脚本目录**：`minicoze-server/src/main/resources/db/migration/`，命名 `V{版本号}__{小写描述}.sql`（如 `V1.4__create_conversation_table.sql`）。
- **启动即迁移**：后端启动时自动执行未应用的脚本，版本与 checksum 记录在 `flyway_schema_history` 表；**已执行脚本不可再修改**，改了会导致启动校验失败。
- **版本号分配**：一期为「**一人一个专属版本号**」，见 [docs/08-后端包结构与命名规范.md](docs/08-后端包结构与命名规范.md) §6.1 的团队版本号表。**禁止占用他人版本号。** 同模块追加脚本用三位序号（`V1.4.1`）。
- **二期号段（2026-11-12 组长定案）**：凡涉及**表 / 字段的创建或修改**，版本号**一律用 `2` 开头**，一期 `V1.x` 冻结。号段 `V2.0.x`~`V2.9.x` 按模块固定（核心 A=`V2.0.x` … 基础 D=`V2.9.x`），模块内 `V2.2.1`→`V2.2.2` 顺序递增，**不跳号、不占别人的号**。详见 §6.1.2。
  - 二期脚本一律写成**幂等**：`ADD COLUMN IF NOT EXISTS` / `CREATE TABLE IF NOT EXISTS` / `CREATE INDEX IF NOT EXISTS`。
  - **已执行过的脚本禁止改名**（含 `V1.x` → `V2.x`），否则 Flyway 报 `Detected applied migration not resolved locally` 并拒绝启动。
- **当前只有基线** `V0__baseline.sql`（版本号刻意用 V0，骨架期不含业务表，仅 `SELECT 1` 打通链路）。业务表由各模块负责人按自己的专属版本号拆分提交，**禁止手工连库改表**。
- **建表规范**：一律遵守团队数据库强制规范 —— BIGINT 雪花主键（应用层生成，DB 不自增）、`TIMESTAMP` 不写精度、软删字段统一 `deleted_at`、普通索引用部分索引带 `WHERE deleted_at IS NULL`、**禁 `ON DELETE CASCADE`**、枚举用 `VARCHAR + CHECK` 不用 PG ENUM、BIGINT 出参序列化为字符串。
- **开关**：`FLYWAY_ENABLED`（默认 `true`）。置 `false` 时后端不连库做迁移、可在数据库不可用时启动（纯前端联调，已实测）；生产必须为 `true`。
- **注意**：保持 `true` 时数据库不可达会**导致后端启动失败**——实测会重试约 1 分钟后进程以 `exit 1` 退出。compose 里 `backend` 已用 `postgres: service_healthy` 兜住这个竞态；本地单独跑后端时请确保库先起来，或临时置 `FLYWAY_ENABLED=false`。
- **查看已应用版本**：

  ```bash
  docker exec minicoze-postgres psql -U minicoze -d minicoze \
    -c "select version, description, success, installed_on from flyway_schema_history order by installed_rank"
  ```

### 接口鉴权（JWT）

- **开关**：`AUTH_ENABLED`（默认 `true`）。置 `false` 时所有接口放行，仅限联调/压测（已验证：非白名单路径由 401 变为 404）。
- **白名单**（`application.yml` 的 `minicoze.security.permit-all`，路径**不含** `/api` 前缀）：`/health`、`/error`、`/auth/login`、`/doc.html`、`/swagger-ui*`、`/webjars/**`、`/v3/api-docs/**`，以及 `/agents/**`、`/workflows/**`、`/chat/**`。
  ⚠️ 后三者是**骨架期占位接口**，暂时放行；接入真实业务逻辑时必须从白名单移除。
- **用法**（占位登录：任意非空用户名/口令都签发令牌）：

  ```bash
  TOKEN=$(curl -s -X POST http://localhost:8080/api/auth/login \
    -H "Content-Type: application/json" \
    -d '{"username":"demo","password":"123456"}' | sed 's/.*"accessToken":"\([^"]*\)".*/\1/')

  curl -s http://localhost:8080/api/auth/me                      # 401 + {"code":40100,...}
  curl -s http://localhost:8080/api/auth/me -H "Authorization: Bearer $TOKEN"   # 200 + 用户名与权限
  ```
- **响应约定**：认证失败 HTTP 401、授权失败 HTTP 403，body 仍是统一结构（`code` 为 `40100` / `40300`）。这是对"业务失败 HTTP 200"的**有意例外**——协议层错误用状态码表达。
- **生产要求**：`JWT_SECRET` 至少 32 字节并必须替换默认值——`APP_ENV=prod` + 默认密钥会**直接启动失败**（fail-fast，已验证）；同时占位登录接口在 `APP_ENV=prod` 下返回 `code 40300` 拒绝签发（已验证）。
- 其余 JWT 变量：`JWT_EXPIRE_SECONDS`（默认 7200）、`JWT_ISSUER`（默认 `minicoze-server`，解析时校验）、`JWT_HEADER`（默认 `Authorization`）、`JWT_PREFIX`（默认 `Bearer`）。
- 在 Knife4j 里调试受保护接口时，需要自行带上 `Authorization` 头（可在其「全局参数」中配置）。

## 5. 环境变量

见 [.env.example](.env.example)；完整清单与消费方见本仓库初始化方案的“环境变量清单表”。关键项：`NGINX_PORT`、`WEB_PORT`、`AI_SERVICE_PORT`、`POSTGRES_*`、`SPRING_DATASOURCE_URL`、`SPRING_PROFILES_ACTIVE`、`APP_ENV`、`AI_SERVICE_URL`、`AI_CONNECT_TIMEOUT`、`AI_READ_TIMEOUT`、`CORS_ALLOWED_ORIGINS`、`VITE_API_BASE_URL`、`LOG_LEVEL`、`TZ`、`DOC_ENABLED`（接口文档开关）、`FLYWAY_ENABLED`（数据库迁移开关）、`AUTH_ENABLED`、`JWT_SECRET`、`JWT_EXPIRE_SECONDS`、`JWT_ISSUER`（鉴权）。

注意：`VITE_*` 是**构建期**注入，Docker 多阶段构建必须通过 `build.args` → `Dockerfile` 的 `ARG/ENV` 传入，运行时改环境变量不生效。

## 6. 目录说明

```
minicoze/
├── minicoze-web/     # React 前端（静态资源，仅调用 /api）
├── minicoze-server/  # Spring Boot 后端（单 Maven 工程，context-path=/api）
├── minicoze-ai/      # FastAPI AI 服务（健康检查 /ai/health；业务接口 /internal/agent/run 仅 Java 可达）
├── deploy/nginx/     # 生产反向代理配置（唯一对外入口）
├── docs/api.md       # 接口协议示例（JSON 骨架）
├── docs/08-后端包结构与命名规范.md      # 后端包结构、命名规则、依赖方向、Flyway 约定
├── docs/09-后端包结构改造方案.md      # 后端包结构：基础层 + 按业务模块划分
├── docs/10-Python服务包结构改造方案.md # Python 侧包结构：基础层 + 按业务模块划分
└── docker-compose.yml
```

后端包结构为**两级：基础层 + 模块层**。一级包即业务模块，模块内统一六层
（`controller` / `service`+`service/impl` / `mapper` / `entity` / `dto` / `vo`）：

```
minicoze-server/src/main/java/com/minicoze/server/
├── common/       # 🔒 基础层：统一响应、错误码、异常、常量、跨端契约对象
├── config/       # 🔒 基础层：CORS / HTTP 客户端 / 安全 / Knife4j 配置
├── security/     # 🔒 基础层：JWT 签发解析、认证过滤器、401/403 响应
├── system/       # 🔒 平台运维：健康检查
├── auth/         # 📌 认证与用户身份
├── agent/        # 📦 核心 A：单 Agent 搭建
├── knowledge/    # 📦 核心 B：RAG 知识库
├── workflow/     # 📦 核心 C：工作流
├── openapi/      # 📦 核心 D：SDK / 公开 API
├── conversation/ # 📦 核心 E：对话链路
└── plugin/       # 📦 核心 F：插件工具
```

Python 侧同样是**基础层 + 模块层**，心智模型与 Java 一致，但不照搬六层
（Python 无数据库，故无 `mapper`/`entity`；无 Spring IoC，故无 `service/impl/`）：

```
minicoze-ai/app/
├── core/         # 🔒 基础层：config / logging / trace（trace.py 待实现）
├── client/       # 🔒 基础层：出站 HTTP 封装（knowledge.py 待实现）
├── errors.py     # 🔒 基础层：统一异常与错误码
├── system/       # 📦 平台运维：router.py（GET /ai/health）
├── agent/        # 📦 核心 E：router / schema / service / runtime（待实现）
└── knowledge/    # 📦 核心 B：service.py（占位，下一阶段）
```

完整规则（模块内依赖方向、跨模块调用边界、`common` 准入、Flyway 专属版本号分配）见
[docs/09-后端包结构改造方案.md](docs/09-后端包结构改造方案.md)；
命名规则见 [docs/08-后端包结构与命名规范.md](docs/08-后端包结构与命名规范.md)；
代码旁的速查版见 `minicoze-server/src/main/java/com/minicoze/server/README.md`。

## 7. 本阶段约定速查

- 统一响应：`{ "code": 0, "message": "ok", "data": null }`；业务失败 HTTP 200 + `code != 0`；仅未捕获系统异常 HTTP 500（body 结构不变）。
- 固定错误码：`40000` 参数校验失败、`50000` 服务器内部错误。
- 占位数据：列表类 `data: []`，单对象类 `data: null`，不混用。
- SSE：`Content-Type: text/event-stream; charset=UTF-8`、`Cache-Control: no-cache`、`X-Accel-Buffering: no`；事件类型 `message` / `done` / `error`，`data` 为统一 JSON 字符串；Nginx 与 Vite 代理均关闭缓冲。
- 前端 SSE 使用 `postSSE`（fetch + ReadableStream 手写解析，支持 POST）；`getSSE`（EventSource）仅作为 GET 示例保留。

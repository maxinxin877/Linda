# 38 · IDEA 点击启动类即可启动后端（本地直启配置说明）

> 2026-10-30 · 朱涛（核心 E）
> 目标：在 IDEA 里打开 `MinicozeServerApplication`，点左侧绿色三角就能起，不用记命令行参数。

## 一、结论先行

配置文件：**`.run/MinicozeServerApplication.run.xml`**（已创建）
IDEA 里显示名：**`MinicozeServerApplication`**

启动后应看到：
```
Tomcat started on port 8080 (http) with context path '/api'
[minicoze-server] env=dev port=8080
```
实测启动耗时 **10.6 秒**。

## 二、两条同名配置（这是本任务的关键）

IDEA 里其实有**两条** `MinicozeServerApplication`，作用不同：

| | `.run/MinicozeServerApplication.run.xml` | `.idea/workspace.xml` 里那条 |
|---|---|---|
| 谁生成 | 本文件（手写，可提交仓库共享团队）| IDEA 点绿三角时自动生成（`nameIsGenerated="true"`）|
| IDEA 运行时会覆写 | ❌ 不会 | ✅ 会（内存状态回写，外部改动丢失）|
| 默认内容 | 完整（含工作目录/编码/端口）| 只有 module + main class |

🔴 **点启动类的绿三角，走的是自动生成那条**——它默认**不带 `SERVER_PORT`**，
于是被宿主 `SERVER__PORT=59907` 顶掉，报「59907 已被占用」。
所以本次把**两条都写成了相同内容**，点绿三角也能正常起。

⚠️ **手改正在运行的 IDEA 的 `workspace.xml` 有风险**：IDEA 退出时会把内存状态回写，
可能覆盖你的改动。本次改完**必须重启 IDEA** 才确保生效（重启时它读文件，不写内存）。

## 三、三个关键配置项（都有实测依据）

### 1. 工作目录 = `$PROJECT_DIR$/minicoze-server`

`application.yml` 第 17 行：
```yaml
spring:
  config:
    import: optional:file:.env.local[.properties],optional:file:../.env.local[.properties]
```
两个候选路径，**只有一层 `../`**：

| 工作目录 | 命中的文件 |
|---|---|
| `minicoze-server/` | `./.env.local` 不存在 → 回落 `../.env.local`（仓库根，命中）|
| 仓库根 | `./.env.local` 命中 |

两种都能起来（都已实测），但**必须显式写死**，原因有两个：
- IDEA 默认工作目录是「模块根」还是「项目根」取决于导入方式，不写就会出现「同一份代码两个人跑出两种结果」。
- `LOG_FILE` 默认是相对路径 `logs/minicoze-server.log`，**随工作目录走**。不写死会出现「日志不知道写哪儿去了」。

### 2. `SERVER_PORT=8080` + `-Dserver.port=8080`（双保险）

🔴 **这是本机最坑的一项**。宿主机环境里有：
```
SERVER__PORT=59907        ← 宿主进程（WorkBuddy）自用的端口
```
Spring 的**宽松绑定**会把它解析成 `server.port`，**优先级高于 application.yml 里的 8080**，
于是启动报：
```
Web server failed to start. Port 59907 was already in use.
```
看着像「端口被别的程序占了」，实则**是自己的配置被环境变量顶掉了**。

`SERVER_PORT` 和 `SERVER__PORT` 是两个不同的 key：
- 单下划线 `_` → 名字里的分隔符
- 双下划线 `__` → 等价于 `.`

两者同时存在时，`server.port`（来自 `SERVER_PORT`）胜出。**已实测**：
故意保留 `SERVER__PORT=59907` 再设 `SERVER_PORT=8080`，日志仍输出 `port=8080`。

配置里写成两道是因为系统属性（`-D`）优先级最高，且不依赖「宽松绑定怎么解析名字」这种隐式规则：

```xml
<option name="VM_OPTIONS" value="-Dfile.encoding=UTF-8 -Dconsole.encoding=UTF-8 -Dserver.port=8080" />
<envs>
  <env name="SERVER_PORT" value="8080" />
</envs>
```
🔴 **单独任一道都够**（都验过），两道并存也只是冗余保险，不会冲突。

### 3. `-Dfile.encoding=UTF-8 -Dconsole.encoding=UTF-8`

Windows 控制台默认 GBK，而 `logback-spring.xml` 的 encoder 是 `<charset>UTF-8</charset>`。
不指定编码时，IDEA 控制台里中文日志会变成方块或乱码（`接口鉴权已开启` 这类提示全看不清）。

## 三之二、项目级 SDK 与语言等级（第四项，本次一并修了）

IDEA 的「用什么 JDK 跑」分**两层**，两层都写在 `.idea/misc.xml`：

```xml
<component name="ProjectRootManager" version="2"
           languageLevel="JDK_17"        ← 语言等级（编译器按哪个 Java 语法版本校验）
           project-jdk-name="17"         ← 项目 SDK（用哪套 JDK 的 rt/类库）
           project-jdk-type="JavaSDK">
```

🔴 **本次发现 `languageLevel` 原本是 `JDK_24`，而 `project-jdk-name` 是 `17`——两层不一致**。
这个组合的后果不报错、但会出怪事：IDE 按 Java 24 语法做检查（`var`、模式匹配、甚至
未发布特性都不警告），实际 javac 却是 17（`pom.xml` 第 22 行 `<java.version>17</java.version>`），
出现「IDE 里不红、`mvnw` 编译炸」的割裂。**已改成 `JDK_17`，与 pom 对齐。**

另外本机 `jdk.table.xml` 里注册了 **11 套 JDK**（`D:/java jdk/java17`、`D:/java jdk/jdk-1.8`、
`ms-17`、`ms-21`、`temurin-18` …），名字还带 `(2)` `(3)` 后缀，很容易选错。
本项目**必须选名字就是 `17` 的那条**（`D:/java jdk/java17`，实测 `17.0.12`）。
选成 `ms-17 (2)` 也能跑（同为 17），但选 `1.8` 或 `11` 会在编译期直接报语法错。

## 四、必须由 `.env.local` 提供的两项（本机已配好）

配置文件里**刻意不写**这两项，避免密钥进仓库。它们在 `D:\miniCoze\.env.local`：

| 变量 | 作用 | 缺失后果 |
|---|---|---|
| `MODEL_API_KEY_AES_KEY` | AES-256-GCM 主密钥，加密 `model_config.api_key_cipher` | `ApiKeyCryptoServiceImpl` 构造器 fail-fast，**应用直接起不来** |
| `AGENT_INTERNAL_TOKEN` | Java↔Python 内部通道令牌（`X-Service-Token`） | `InternalTokenProperties.validate()` 抛 `IllegalStateException`，**起不来** |

🔴 `MODEL_API_KEY_AES_KEY` 必须是「合法 Base64 + **恰好 32 字节**」。
随手编的字符串大概率长度不对，报错里会写「当前 31 字节」这种。
生成方式：`openssl rand -base64 32`
🔴 **一旦用它加密过数据就不能再换**——换了历史密文全解不开。

`.env.local` 已被 `.gitignore` 第 24 行忽略，只存在于本机。**换机器或队友拉代码后必须自己补**。

## 五、IDEA 里怎么用

**三种方式都可以，效果完全一致**（两条配置已同步为相同内容）：

1. 打开 `MinicozeServerApplication.java`，点行号旁的绿色三角 ← **最符合「点启动类就起」的诉求**
2. 右上角运行配置下拉选 `MinicozeServerApplication`
3. `Shift+F10` 直接跑上一次的配置

### 为什么两条配置要写成一样的

IDEA 有两条同名的 `MinicozeServerApplication`：
- `.run/MinicozeServerApplication.run.xml` — 共享配置（本文件，可提交仓库）
- `.idea/workspace.xml` 里 `nameIsGenerated="true"` 的那条 — IDEA 点「启动类绿三角」时**自动生成的**

🔴 点绿三角走的是**自动生成那条**，它默认只有 module + main class，**不带 `SERVER_PORT`**，
于是会被宿主机 `SERVER__PORT=59907` 顶掉、报「59907 已被占用」。
所以两条**必须同步为相同内容**——本次已同步，点绿三角能正常启动。

### 如果下拉里没看到配置
`File → Reload All from Disk`，或 `File → Invalidate Caches / Restart`。

### 如果还是报 59907 被占
说明 IDEA 内存里还留着旧配置。**重启 IDEA** 让它重新读文件即可
（`workspace.xml` 会在退出时被回写，所以改完必须重启才生效）。

## 六、启动前置条件（三个）

这三项不满足，点启动一定会失败，且报错都不指向真正原因：

| 前置 | 检查方式 | 修复 |
|---|---|---|
| **postgres 是 pgvector 镜像且扩展已装** | `docker exec minicoze-postgres psql -U minicoze -d minicoze -c "select extname from pg_extension"` 应有 `vector` | 见 `docs/36` 第一节 |
| **postgres 容器在跑** | `docker ps \| grep postgres` | `docker compose up -d postgres` |
| **Python AI 服务在跑**（只有对话才需要，启动 Java 不依赖） | `curl --noproxy '*' http://127.0.0.1:8000/ai/health` | `docker compose up -d ai-service` |

🔴 少了 pgvector 的表现是：`Migration V1.1.1__vector_index.sql failed` +
`permission denied to create extension "vector"`。**以为是权限问题，实则镜像也不对，两层都要修**。

## 七、本机环境要记的几条

- 🔴 **跑 `mvnw` 前必须先 `export JAVA_HOME=/c/Users/zhuta/.jdks/ms-17.0.20.1`**，
  否则报 `JAVA_HOME is not defined correctly`。IDEA 里则确认
  `File → Project Structure → Project` 的 SDK 是 `17`（`.idea/misc.xml` 已配 `project-jdk-name="17"`、
  `languageLevel="JDK_17"`，两处都对齐了 `pom.xml` 的 `<java.version>17</java.version>`）。
- 🔴 **`curl` 必须加 `--noproxy '*'`**，URL 用 `127.0.0.1` 而非 `localhost`。
  本机有环境代理，不加会返回 502 或 HTTP 000，**极易误判成「服务没启动」**。
- **端口验证**：`netstat -ano | grep ":8080" | grep LISTENING`
- **健康检查**：`curl --noproxy '*' http://127.0.0.1:8080/api/health`
  （注意是 `/api/health`，**actuator 没启用**，`/health` 是 404）
- 🔴 **数据库密码是 `minicoze`，不是 `minicoze123`**。用 `psycopg2` 直连或
  DataGrip 接库时写错会报 `password authentication failed`，看着像账号不存在。
  以 `.env.local` 第 28 行 `POSTGRES_PASSWORD=minicoze` 为准。
- 🔴 **`docker` 不在 Git Bash 的 PATH 里**。用完整路径：
  `export PATH="/c/Users/zhuta/AppData/Local/Programs/DockerDesktop/resources/bin:$PATH"`
- 🔴 **表名是单数 `user`（不是 `users`）；绑定表叫 `agent_kb_binding`（不是
  `agent_knowledge_binding`）**；`agent_trace` 主键是 `trace_id`（不是 `id`）；
  `model_config` 用 `provider_code` + `name` + `model_name`（**没有** `provider_id` /
  `display_name` / `model_id`）。手写 SQL 前先 `\d 表名` 或查
  `information_schema.columns`，别靠印象。

### 手工用命令行复现 IDEA 启动时的一个坑（已踩，写下来免得再踩）

想不打开 IDEA 验证配置是否生效，会写类似这样的命令：

```bash
CP="target/classes;$(cat cp.txt)"   # ← 正确，classpath 只放 target/classes
# CP="target/classes;src/main/resources;..."  ← 🔴 错误！会启动失败
```

🔴 **绝不能把 `src/main/resources` 也加进 classpath**。`mvn` 编译时资源已被复制进
`target/classes`，多挂一份会让 **MyBatis 把同一份 `*Mapper.xml` 解析两次**，报：

```
Result Maps collection already contains value for
com.minicoze.server.modelmanagement.mapper.ModelConfigMapper.ModelConfigMap
```

这个错**看着像配置写错了，实则是我自己的启动命令重复挂了资源目录**。IDEA 不会这样配，
所以 IDEA 里点绿三角不会遇到。**排错时先确认「现象是我手工环境造成的，还是代码/配置的」。**

同理，`&` 后台启动的 java 进程在本机会随 shell 结束被回收（日志显示 Started 但端口没监听），
要么用工具的后台机制，要么前台跑。

## 八、实测记录（本次验证过程）

### 8.1 配置是否生效（22:01–22:02，故意保留宿主 `SERVER__PORT=59907`）

```
22:02:20.564 Tomcat initialized with port 8080 (http)
22:02:24.353 Tomcat started on port 8080 (http) with context path '/api'
22:02:24.367 Started MinicozeServerApplication in 7.13 seconds (process running for 7.651)
22:02:24.371 [minicoze-server] env=dev port=8080
22:02:23.890 [minicoze-server] 接口鉴权已开启，免鉴权白名单 12 条
```

四项验证：
1. ✅ `SERVER_PORT=8080` 单独能盖住 `SERVER__PORT=59907`
2. ✅ `-Dserver.port=8080` 单独也能盖住（两道保险互不依赖）
3. ✅ 中文日志无乱码（`接口鉴权已开启` 正常显示，不是方块）
4. ✅ 日志落到 `minicoze-server/logs/minicoze-server.log`，该目录已被 `.gitignore:28` 忽略

### 8.2 起来之后能不能用（同一次进程内做的端到端）

| 验证 | 命令/结果 |
|---|---|
| 健康检查 | `GET /api/health` → `{"code":0,"data":{"service":"minicoze-server","status":"up"}}` |
| 登录 | `POST /api/auth/login`（`taoge@test.local` / `Test1234`）→ `id=40`，token 只在 httpOnly Cookie |
| Agent 详情 | `GET /api/agents/2116150092622565378` → `status=PUBLISHED`，`createdBy="40"` |
| 真实对话 | `POST /api/conversations/chat` 问「用一句话说明什么是SSE」 |

SSE 帧分布：`start × 1` + `token × 157` + `done × 1`
- 思考链 304 字 / 135 片（`reasoning:true`）
- 正文 54 字 / 22 片，内容：`SSE（Server-Sent Events）是一种基于 HTTP 的服务器向客户端单向实时推送数据的技术。`

`done` 帧关键字段：
```
model=deepseek-v4-pro  modelId=2116150063409238018
promptTokens=112  completionTokens=158  totalTokens=270  reasoningTokens=135
ttftMs=3396  durationMs=3615  finishReason=stop  degraded=false
```

落库核对（conversationId `2116168893539889154`）：
- `conversation.title` = 用户原文（未超 30 字不截断）
- `message` 两行：`seq=1 USER`、`seq=2 ASSISTANT`，**assistant 正文只含答案，思考链没混进去**
- `agent_trace.status=SUCCEEDED`，`model_name=deepseek-v4-pro`，token 数与 done 帧一致

日志同时确认**三路绑定为零**（这正是本次测试数据的诉求）：
```
[agent-config] 工具装配完成 plugins=0 workflows=0 total=0
[model-gateway] 下发明文凭据 modelConfigId=2116150063409238018 provider=deepseek
```

## 九、配置项速查表

| 配置项 | 值 | 为什么 |
|---|---|---|
| module | `minicoze-server` | Maven 模块名（`pom.xml` 的 `artifactId`）|
| main class | `com.minicoze.server.MinicozeServerApplication` | 启动类全限定名 |
| working dir | `$PROJECT_DIR$/minicoze-server` | 保证 `.env.local` 与 `logs/` 路径稳定 |
| VM options | `-Dfile.encoding=UTF-8 -Dconsole.encoding=UTF-8 -Dserver.port=8080` | 编码 + 端口第一道保险 |
| env: SERVER_PORT | `8080` | 端口第二道保险，盖住 `SERVER__PORT` |
| 启动前 Make | 启用 | 保证改代码后先编译再启动 |
| project SDK（`.idea/misc.xml`）| `17`（`D:/java jdk/java17`）| `pom.xml` 要求 Java 17 |
| language level（`.idea/misc.xml`）| `JDK_17` | 原为 `JDK_24`，与 SDK 不一致，已修 |

来源文件：
- `.run/MinicozeServerApplication.run.xml` ← 运行配置
- `.idea/workspace.xml` ← 绿三角实际走的那条（已同步为相同内容）
- `.idea/misc.xml` ← 项目 SDK / 语言等级 / Maven 导入入口
- `minicoze-server/src/main/resources/application.yml` ← 端口 / context-path / flyway / 日志级别
- `D:\miniCoze\.env.local` ← 本机密钥（gitignore，不进仓库）
- `minicoze-server/src/main/resources/logback-spring.xml` ← 日志格式与编码
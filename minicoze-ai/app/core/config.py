"""应用配置：使用 pydantic-settings 从环境变量读取。"""

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """全部配置项来自环境变量，不写死任何地址与口令。"""

    model_config = SettingsConfigDict(env_file=None, extra="ignore")

    app_env: str = "dev"
    ai_service_port: int = 8000
    log_level: str = "INFO"

    # ---- 日志文件 ----
    # 与 Java 侧 logback-spring.xml 的 FILE appender 对齐（滚动 50MB、保留 14 天）。
    # 之所以必须有：stdout 只在容器存活期间可读，容器重建就没了；
    # 而跨服务排障要靠 traceId 串起 Java / Python 两边的日志。
    log_file: str = "logs/minicoze-ai.log"
    log_max_bytes: int = 50 * 1024 * 1024
    log_backup_count: int = 14
    # 目录不可写时是否让应用启动失败。
    # ⚠️ 默认 False：日志落盘失败不该拖垮 AI 服务（那才是真正影响用户的功能），
    #    降级为「只有控制台日志」并打一条WARNING。
    log_file_fail_fast: bool = False

    # ---- Java 内部通道 ----
    # 路径统一由代码内常量拼接，避免出现 /api/api 这类重复前缀
    java_base_url: str = "http://minicoze-server:8080"
    java_context_path: str = "/api"

    # AGENT_INTERNAL_TOKEN：与 Java 侧 minicoze.internal.token 同源，走X-Service-Token 头。
    # ⚠️ 留空则不带该头，Java 侧 InternalAuthFilter 返回 401——这不是「无鉴权直连」，
    #    本地调试请两端设同一个值。
    agent_internal_token: str = ""

    # 回调 Java 的默认超时（秒）。知识库检索是大模型 + 向量库操作，比普通接口慢
    timeout_seconds: float = 30.0

    # ---- 大模型 ----
    # 🔴 **连接信息（base_url / api_key / model_name）不再走配置项**：
    #    它们按 Agent 动态下发 —— 来自 context.agent_config（核心 E 装配、
    #    基础 D 解密后给出）。不同 Agent 可挂不同服务商（百炼 / DeepSeek / Kimi…），
    #    用固定配置项就锁死成一家了。
    #    这里只留与服务商无关的通用参数。
    llm_timeout_seconds: float = 120.0  # 单次模型请求；整体超时由 body.timeoutSeconds 控制
    llm_temperature: float = 0.7  # AgentConfig 未指定时的兜底值
    llm_max_tokens: int = 4096

    # ---- 知识库预检索（首字延迟优化）----
    # 让模型「先决定调检索 → 看结果 → 再决定 → 最后答」的代价是每轮一次完整
    # 模型往返（实测 1.2-2.0s）。用户输入在开始时就是确定的，提前检索能省掉
    # 1-2 轮往返。默认关闭：对寒暄白跑检索是浪费，且会改变回答口吻。
    # 开关优先级：Agent 配置 extra.prefetchKnowledge > 这里的全局默认。
    knowledge_prefetch_enabled: bool = False
    # 预检索注入上下文的最大切片数。不设上限会把整段文档塞进 prompt，
    # 反而把首 token 拖慢 —— 省下的轮数又被更长的 prompt 吃回去。
    knowledge_prefetch_top_k: int = 3

    # ---- 工具并行执行 ----
    # 模型可以在同一轮返回多个 tool_calls。并发执行能把工具耗时从「累加」
    # 变成「取最大」（实测 6 个工具串行 12.8s，并行约 4.5s）。
    #
    # 两个配套限制都不可省：
    #
    # max_concurrency：防一次把下游打满。真正的瓶颈不是本地连接池
    #   （httpx max_connections=100），而是 Java 收到请求后会**同步转发**
    #   到外部 HTTP 服务（connect 3s / read 10s）。
    #   取 4 是折中：实测同轮多工具只占 11% 的对话，没必要冒更大风险。
    #   若生产观察到 plugin_invocation 失败率 > 1%，应下调。
    tool_max_concurrency: int = 4

    # tool_timeout_seconds：单个工具的执行上限。asyncio.gather 默认等最慢的，
    # 没有超时就是一个卡死拖垮整批。取 30s：Java 侧 readTimeout 是 10s，留 3 倍余量。
    tool_timeout_seconds: float = 30.0

    # ---- E2B 代码沙箱 ----
    # 模型写 Python 代码、在 E2B 云端隔离沙箱里执行、拿结果继续推理。
    #
    # 🔴 默认关闭，且必须**同时**满足「开关打开」与「API Key 非空」才生效：
    #    一旦打开，模型就能执行任意 Python 代码。在 Agent 级开关（docs/73 第七章，
    #    归 agent 模块）落地前，这是唯一的闸门。
    e2b_enabled: bool = False
    e2b_api_key: str = ""
    # 沙箱存活上限（秒）。🔴 E2B 的 timeout 单位是**秒**（JS SDK 是毫秒）。
    # 按秒计费，且 Hobby 账户单次最长 1 小时。
    # 取 60 而非放开：对话场景里没人会等一个跑一分钟的代码解释器。
    e2b_timeout_seconds: int = 60

    # ---- 工具执行回调 ----
    # 插件（核心 F）与工作流（核心 C）的执行器在 Java 侧，两个独立接口：
    #   插件 POST /tools/{toolName}/invoke → app/client/tool.py PluginClient
    #   工作流 POST /workflows/run         → app/client/tool.py WorkflowClient
    # ⚠️ Java 侧占位实现未接入核心 F/C，未就绪时返回 success=false，
    #    runtime 当「工具执行失败」回灌模型，不中断整轮对话。


settings = Settings()
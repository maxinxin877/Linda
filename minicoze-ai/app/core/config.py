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
    #    核心 D 解密后给出）。不同 Agent 可挂不同服务商（百炼 / DeepSeek / Kimi…），
    #    用固定配置项就锁死成一家了。
    #    这里只留与服务商无关的通用参数。
    llm_timeout_seconds: float = 120.0  # 单次模型请求；整体超时由 body.timeoutSeconds 控制
    llm_temperature: float = 0.7  # AgentConfig 未指定时的兜底值
    llm_max_tokens: int = 4096

    # ---- 工具执行回调 ----
    # 插件（核心 F）与工作流（核心 C）的执行器在 Java 侧，两个独立接口：
    #   插件 POST /tools/{toolName}/invoke → app/client/tool.py PluginClient
    #   工作流 POST /workflows/run         → app/client/tool.py WorkflowClient
    # ⚠️ Java 侧占位实现未接入核心 F/C，未就绪时返回 success=false，
    #    runtime 当「工具执行失败」回灌模型，不中断整轮对话。


settings = Settings()
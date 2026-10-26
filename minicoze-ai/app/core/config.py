"""应用配置：使用 pydantic-settings 从环境变量读取。"""

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """全部配置项来自环境变量，不写死任何地址与口令。"""

    model_config = SettingsConfigDict(env_file=None, extra="ignore")

    # APP_ENV：运行环境标识，用于启动日志
    app_env: str = "dev"
    # AI_SERVICE_PORT：监听端口（容器内固定 8000）
    ai_service_port: int = 8000
    # LOG_LEVEL：日志级别
    log_level: str = "INFO"

    # ---- 日志文件 ----
    # 与 Java 侧 logback-spring.xml 的 FILE appender 对齐（滚动 50MB、保留 14 天）。
    # 之所以必须有：stdout 只在容器存活期间可读，容器一旦重建就没了；
    # 而跨服务排障要靠 traceId 串起 Java / Python 两边的日志，不能只存一边。
    log_file: str = "logs/minicoze-ai.log"
    # 单文件大小上限（字节），超过即滚动
    log_max_bytes: int = 50 * 1024 * 1024
    # 滚动文件保留个数
    log_backup_count: int = 14
    # 目录不可写时是否让应用启动失败。
    # ⚠️ 默认 False：日志落盘失败不应该拖垮整个 AI 服务（那是真正影响用户的功能），
    #    降级为「只有控制台日志」并打一条醒目的 WARNING。
    log_file_fail_fast: bool = False

    # ---- Java 内部通道 ----
    # JAVA_BASE_URL：Java 服务地址，不含任何路径前缀
    # （路径由代码内常量拼接，避免出现 /api/api 这类重复前缀）
    java_base_url: str = "http://minicoze-server:8080"
    # Java 内部上下文路径（server.servlet.context-path）
    java_context_path: str = "/api"

    # AGENT_INTERNAL_TOKEN：内部通道令牌，与 Java 侧 minicoze.internal.token 同源，
    # 通过 HTTP 头 X-Service-Token 发送。
    # ⚠️ 留空则不带该头 —— Java 侧 InternalAuthFilter 会返回 401。
    #    这不是为了「无鉴权直连」；本地直连调试请两端都设置同一个值。
    agent_internal_token: str = ""

    # TIMEOUT_SECONDS：回调 Java 的默认超时（秒）。
    # 知识库检索是大模型 + 向量库操作，比普通接口慢，给得比普通 HTTP 客户端宽。
    timeout_seconds: float = 30.0


settings = Settings()
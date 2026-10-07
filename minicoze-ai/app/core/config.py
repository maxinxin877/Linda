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


settings = Settings()

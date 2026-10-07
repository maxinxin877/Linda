"""minicoze-ai 入口：仅提供健康检查与占位接口，不含任何 LLM / 工作流 / RAG 逻辑。

不配置 CORS 中间件：AI 服务只被 Spring Boot 服务端在内网调用，浏览器不直接访问，跨域无关。
"""

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.core.config import settings
from app.core.logging import setup_logging
from app.routes import chat, health

setup_logging()

logger = logging.getLogger("minicoze-ai")


@asynccontextmanager
async def lifespan(_: FastAPI):
    """启动日志形如：[minicoze-ai] env=dev port=8000。"""
    logger.info("[minicoze-ai] env=%s port=%s", settings.app_env, settings.ai_service_port)
    yield


app = FastAPI(
    title="minicoze-ai",
    version="0.1.0",
    lifespan=lifespan,
    docs_url="/ai/docs",
    openapi_url="/ai/openapi.json",
)

# 路由前缀统一为 /ai（health.router 与 chat.router 均为 APIRouter(prefix="/ai")）
app.include_router(health.router)
app.include_router(chat.router)

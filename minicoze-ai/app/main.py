"""minicoze-ai 入口：只做装配（配置 → 日志 → 挂载路由），不含任何 LLM / 工作流 / RAG 逻辑。

包结构为「基础层+ 模块层」，与 Java 侧心智模型一致：
  core/ config logging trace  🔒 基础层，全员共用，禁止塞业务
  client/                     🔒 基础层，出站 HTTP 封装
  errors.py                🔒 基础层，统一异常
  agent / system / knowledge  📦 模块层，一级包 = 一个业务模块

不配置 CORS 中间件：AI 服务只被 Spring Boot 服务端在内网调用，浏览器不直接访问，跨域无关。
"""

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.core.config import settings
from app.core.logging import setup_logging
from app.system import router as system_router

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

# 路由挂载：模块层一级包 = 一个业务模块
#   system.router → GET /ai/health（对外唯一接口，compose healthcheck 依赖）
#   agent.router  → POST /internal/agent/run（Java 专用，契约已定稿为 NDJSON，
#                   实现待 agent/router.py 落地后在此挂载）
app.include_router(system_router.router)

"""minicoze-ai 入口：只做装配（配置 → 日志 → 挂载路由），不含任何 LLM / 工作流 / RAG 逻辑。

包结构为「基础层 + 模块层」，与 Java 侧心智模型一致：
  core/ config logging trace  🔒 基础层，全员共用，禁止塞业务
  client/                     🔒 基础层，出站 HTTP 封装（含最小示例）
  agent / system              📦 模块层，一级包 = 一个业务模块

不配置 CORS 中间件：AI 服务只被 Spring Boot 服务端在内网调用，浏览器不直接访问，跨域无关。

traceId 装配（不涉及业务）：
  ① install_logging_trace() → 给root/uvicorn handler 挂 Filter + 换带 traceId 的格式
  ② install(app)            → 纯 ASGI 中间件：入站读 X-Trace-Id → contextvars → 响应头回写
两者都必须在 app 创建之后、第一个请求之前，入口文件是唯一可装配的位置。
"""

import logging
from contextlib import asynccontextmanager
from fastapi import FastAPI

# 组长的底层基建导入
from app.core.config import settings
from app.core.logging import setup_logging
from app.core.trace import install, install_logging_trace
from app.system import router as system_router

# ====== 你自己的业务路由导入 ======
from app.system.router import router as main_router
from app.system.chat_routes import router as chat_router

logger = logging.getLogger("minicoze-ai")


@asynccontextmanager
async def lifespan(_: FastAPI):
    """启动日志形如：[minicoze-ai] env=dev port=8000。"""
    logger.info("[minicoze-ai] env=%s port=%s", settings.app_env, settings.ai_service_port)
    if not settings.agent_internal_token:
        logger.warning(
            "[minicoze-ai] AGENT_INTERNAL_TOKEN 未设置，回调 Java 时不带 %s —— "
            "Java 侧会返回 401，请确认两端配置一致",
            "X-Service-Token",
        )
    yield


app = FastAPI(
    title="minicoze-ai",
    version="0.1.0",
    lifespan=lifespan,
    docs_url="/ai/docs",
    openapi_url="/ai/openapi.json",
)

# 装配组长的日志和 trace 链路追踪中间件
install_logging_trace()
install(app)

# ====== 挂载路由区 ======
# 1. 挂载组长的系统路由（健康检查等）
app.include_router(system_router.router)

# 2. 挂载你的插件主路由（包含 /ai/tools）
app.include_router(main_router)

# 3. 挂载你的大模型对话路由（注意前缀，因为你的 chat_routes 里写了 /chat）
app.include_router(chat_router, prefix="/ai")
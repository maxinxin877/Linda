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

# 1. 组长的底层基建导入
from app.core.config import settings
from app.core.http_pool import close_shared_client, close_shared_transport
from app.core.logging import setup_logging
from app.core.trace import install, install_logging_trace
from app.agent import router as agent_router

# 工作流 LLM 节点用的同步对话端点（POST /ai/chat），与 agent.router 的流式入口并存
from app.routes.chat_routes import router as chat_router

# 2. 导入组长写的总系统路由（里面包含了健康检查，以及可能已经挂载好的 /ai 前缀）
from app.system.router import router as system_router

# PDF 表格识别子服务（Java 的 Standard 解析策略调用）
from app.parsing.router import router as parsing_router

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
    try:
        yield
    finally:
        # 共享连接池是进程级资源，不关会在退出时刷一串 "Unclosed client session"，
        # 把真正的关停错误淹掉。
        await close_shared_client()
        await close_shared_transport()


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

# 路由挂载：模块层一级包 = 一个业务模块
#   system.router → GET /ai/health（对外唯一接口，compose healthcheck 依赖）
#                  + /ai/tools/*（核心 F 插件工具执行）
#   agent.router  → POST /internal/agent/run（Java 专用，契约定稿为 NDJSON）
#   chat_routes   → POST /ai/chat（工作流 LLM 节点专用，同步一问一答）
#
# 🔴 两条对话入口并存是刻意的，不是重复实现：
#    - agent.router 是**核心 E 的对话入口**（流式 NDJSON），
#      支撑流式渲染、/chat/stop 中断、断流续写、终态回填、TTFT 统计，不可替换。
#    - chat_routes 是**工作流 LlmNodeExecutor 的同步调用端**：
#      Java 侧 LlmNodeExecutor 走 RestTemplate.postForObject 拿单个 JSON（读 reply 字段），
#      那条链路不需要也不想解析 NDJSON。砍掉任何一个都会有功能整段 404：
#      砍 agent.router → 主对话链路全挂；砍 chat_routes → 所有 LLM 节点执行全挂。
#    两者请求体、响应体、并发模型都不同，故不做合并。
app.include_router(system_router)
app.include_router(agent_router.router)
app.include_router(chat_router, prefix="/ai")
# PDF 表格识别（/internal/parse/pdf-tables）：Java 的 Standard 策略按需调用，浏览器不直接访问
app.include_router(parsing_router)

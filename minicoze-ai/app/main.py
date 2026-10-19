"""minicoze-ai 入口：仅提供健康检查与占位接口，不含任何 LLM / 工作流 / RAG 逻辑。

不配置 CORS 中间件：AI 服务只被 Spring Boot 服务端在内网调用，浏览器不直接访问，跨域无关。
"""

from fastapi import FastAPI

# 导入组长写的总路由（里面包含了 /ai 前缀和健康检查）
from app.system.router import router as main_router
from app.system.chat_routes import router as chat_router

app = FastAPI(title="MiniCoze AI 引擎", docs_url="/docs", openapi_url="/openapi.json")

# 挂载总路由
app.include_router(main_router)
app.include_router(chat_router, prefix="/ai")

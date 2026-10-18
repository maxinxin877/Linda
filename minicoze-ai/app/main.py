"""minicoze-ai 入口：仅提供健康检查与占位接口，不含任何 LLM / 工作流 / RAG 逻辑。

不配置 CORS 中间件：AI 服务只被 Spring Boot 服务端在内网调用，浏览器不直接访问，跨域无关。
"""

from fastapi import FastAPI
# 导入咱们刚才写的工具路由
from app.routes.plugin_routes import router as plugin_router

app = FastAPI(
    title="MiniCoze AI 引擎", 
    description="负责核心 C (工作流执行) 和 核心 F (插件工具调用)",
    version="1.0.0"
)

# 注册咱们的工具路由
app.include_router(plugin_router)

@app.get("/health", tags=["健康检查"])
def health_check():
    return {"status": "ok", "message": "MiniCoze AI 引擎已就绪"}
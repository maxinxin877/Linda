"""系统总路由：汇总所有子模块的路由。"""

from fastapi import APIRouter
# 导入你的工具路由
from app.system.plugin_routes import router as plugin_router

# 创建主路由，统一加上 /ai 前缀
router = APIRouter(prefix="/ai")

# 注册组长的健康检查
@router.get("/health", tags=["health"])
async def health() -> dict:
    """返回与 Java 侧 Result 完全一致的统一结构。"""
    return {"code": 0, "message": "ok", "data": {"service": "minicoze-ai", "status": "up"}}

# 注册你的插件工具路由
router.include_router(plugin_router)
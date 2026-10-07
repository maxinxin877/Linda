"""健康检查占位路由：GET /ai/health。"""

from fastapi import APIRouter

router = APIRouter(prefix="/ai", tags=["health"])


@router.get("/health")
async def health() -> dict:
    """返回与 Java 侧 Result 完全一致的统一结构。"""
    # 统一响应：{"code": 0, "message": "ok", "data": {...}}
    return {"code": 0, "message": "ok", "data": {"service": "minicoze-ai", "status": "up"}}

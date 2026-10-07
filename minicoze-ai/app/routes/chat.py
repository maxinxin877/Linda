"""对话占位路由：POST /ai/chat、POST /ai/chat/stream。

本阶段不实现 LLM 调用、工作流执行、RAG，仅提供可端到端验证的占位帧。
"""

import asyncio
import json
from typing import AsyncGenerator

from fastapi import APIRouter
from fastapi.responses import StreamingResponse

from app.schemas.chat import ChatRequest

router = APIRouter(prefix="/ai", tags=["chat"])

# SSE 响应头：Content-Type / Cache-Control / X-Accel-Buffering（Nginx 侧同时关闭缓冲）
SSE_HEADERS = {
    "Content-Type": "text/event-stream; charset=UTF-8",
    "Cache-Control": "no-cache",
    "X-Accel-Buffering": "no",
    "Connection": "keep-alive",
}


def _frame(event: str, payload: dict) -> str:
    """构造标准 SSE 帧：event 字段 + data 为统一 JSON 字符串。"""
    return f"event: {event}\ndata: {json.dumps(payload, ensure_ascii=False)}\n\n"


@router.post("/chat")
async def chat(payload: ChatRequest) -> dict:
    """同步对话占位：不接入任何模型，单对象占位统一返回 null。"""
    return {"code": 0, "message": "ok", "data": None}


@router.post("/chat/stream")
async def chat_stream(payload: ChatRequest) -> StreamingResponse:
    """流式对话占位：依次发送 3 帧 message + 1 帧 done，让整条 SSE 链路可验证。"""

    async def event_generator() -> AsyncGenerator[str, None]:
        # 心跳说明：真实实现每 15s 发送注释帧 ": ping\n\n" 保持连接；
        # 占位流很快结束，不需要真实定时器。
        for index in range(1, 4):
            yield _frame(
                "message",
                {"code": 0, "message": "ok", "data": {"delta": f"占位文本 {index}"}},
            )
            await asyncio.sleep(0.05)
        yield _frame("done", {"code": 0, "message": "ok", "data": {"finishReason": "stop"}})

    # error 帧结构（真实实现异常时）：{"code":50000,"message":"internal error","data":null}
    return StreamingResponse(event_generator(), media_type="text/event-stream", headers=SSE_HEADERS)

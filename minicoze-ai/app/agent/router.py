"""``POST /internal/agent/run``：Java → Python 的唯一业务入口。

———— 协议：NDJSON，不是 SSE ————
响应是**一行一个 JSON**（``{"type":"token","data":{...}}``），
**没有** ``event:`` / ``data:`` 前缀。Java 侧用 ``readLine()`` + ``readTree()``
逐行解析。

⚠️ 别和「链路 A 的 SSE」搞混：浏览器↔Java 用 SSE（前端用 fetch + ReadableStream），
Java↔Python 用 NDJSON。两套协议互不影响。

———— 为什么用 StreamingResponse 而不是一次性返回 ————
必须逐帧推给 Java（Java 再转成 SSE 给前端）。若等全部收完再返回，
用户会看到「转圈几十秒然后一次性出现全文」。

⚠️ **Content-Type 必须是 ``application/x-ndjson``**：
Java 侧用 ``bodyToFlux(String.class)`` 按行切分，靠的就是这个类型；
写成 ``application/json`` 会被当成一个整体 JSON 解析，直接失败。
"""

from __future__ import annotations

import logging
from typing import AsyncIterator

from fastapi import APIRouter, Request
from fastapi.responses import StreamingResponse

from app.agent.schema import AgentRunRequest, SseEventType
from app.agent.service import run_agent
from app.core.trace import current_trace_id
from app.errors import ErrorCode

logger = logging.getLogger("minicoze-ai.agent.router")

router = APIRouter(prefix="/internal/agent", tags=["agent"])


@router.post("/run")
async def run(request: Request) -> StreamingResponse:
    """执行一次 Agent 运行，返回 NDJSON 流。

    ⚠️ **参数错误也要走 NDJSON 返回**，而不是抛 HTTP 400：
    Java 侧是流式消费，拿到的是响应体里的帧。
    若这里抛 400，Java 只会看到「上游返回异常」，拿不到具体原因。
    所以把错误包成 ``error`` 帧，正常结束流。
    """
    try:
        payload = await request.json()
    except Exception as exc:  # noqa: BLE001 —— 请求体不是合法 JSON
        logger.warning("[agent] 请求体解析失败 traceId=%s reason=%s",
                       current_trace_id() or "-", exc)
        return _ndjson_response(_error_stream(
            ErrorCode.PARAM_INVALID, f"请求体不是合法 JSON: {exc}"))

    try:
        agent_request = AgentRunRequest.model_validate(payload)
    except Exception as exc:  # noqa: BLE001 —— 字段不合法
        logger.warning("[agent] 请求体校验失败 traceId=%s reason=%s",
                       current_trace_id() or "-", exc)
        return _ndjson_response(_error_stream(
            ErrorCode.PARAM_INVALID, f"请求体字段不合法: {exc}"))

    logger.info("[agent] 开始执行 traceId=%s agentId=%s messages=%d tools=%d",
                current_trace_id() or "-",
                agent_request.context.agent_config.agent_id if agent_request.context.agent_config else None,
                len(agent_request.context.messages),
                len(agent_request.context.tools))

    return _ndjson_response(_event_stream(agent_request))


async def _event_stream(agent_request: AgentRunRequest) -> AsyncIterator[str]:
    """把服务层事件转成 NDJSON 行。

    🔴 **任何异常都要转成 error 帧**：Java 侧是流式消费，
    若这里直接抛异常，响应体会在中途结束且**没有任何错误信息** ——
    Java 只看到「流断了」，拿不到错误码，用户侧表现为「点了没反应」。
    """
    try:
        async for event in run_agent(agent_request):
            # 🔴 每帧都要 ``\\n`` 结尾 —— 这是 NDJSON 的行分隔符，
            #    漏了会让 Java 的 readLine() 一直等下一帧，表现为「卡住」。
            yield event.to_line() + "\n"
    except Exception as exc:  # noqa: BLE001 —— 兜底，不能让流裸奔中断
        logger.exception("[agent] 执行流异常 traceId=%s", current_trace_id() or "-")
        from app.agent.schema import AgentStreamEvent

        yield AgentStreamEvent(type=SseEventType.ERROR, data={
            "code": ErrorCode.INTERNAL_ERROR,
            "message": f"Agent 执行异常: {exc}",
        }).to_line() + "\n"


async def _error_stream(code: int, message: str) -> AsyncIterator[str]:
    """产出一帧 error 事件。"""
    from app.agent.schema import AgentStreamEvent

    yield AgentStreamEvent(type=SseEventType.ERROR,
                           data={"code": code, "message": message}).to_line() + "\n"


def _ndjson_response(generator: AsyncIterator[str]) -> StreamingResponse:
    """包装成 NDJSON 流式响应。

    ⚠️ **加 ``X-Accel-Buffering: no``**：Nginx 开启缓冲会把整段流攒起来一次性下发，
    流式效果全无。虽然内部链路不经 Nginx，但加上它零成本且防踩坑。
    """
    return StreamingResponse(
        generator,
        media_type="application/x-ndjson",
        headers={
            "Cache-Control": "no-cache",
            "X-Accel-Buffering": "no",
        },
    )

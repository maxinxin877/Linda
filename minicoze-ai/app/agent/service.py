"""Agent 编排门面：把「一次执行」这件事收口到一个方法里。

分层（见 ``docs/10`` §4.1）：

.. code-block:: text

    router.py  →  service.py  →  runtime.py
                     ↓
                client/（跨模块调用时）
                     ↓
                 schema.py（只被依赖，不依赖别人）

所以本文件只做三件事：
1. **参数校验**（空 context、空 messages 这类，挡在 runtime 之前）；
2. **调用 runtime 并把事件转成对外契约**（``{type, data}``）；
3. **统一超时控制**。

⚠️ **不在这里拼 prompt、不在这里调模型** —— 那些是 runtime 的活。
本文件若开始拼 prompt，说明分层已经烂了。
"""

from __future__ import annotations

import asyncio
import logging
from typing import AsyncIterator

from app.agent.runtime import AgentRuntime, RuntimeEvent
from app.agent.schema import AgentRunRequest, AgentStreamEvent, SseEventType
from app.core.trace import current_trace_id
from app.errors import AgentError, ErrorCode

logger = logging.getLogger("minicoze-ai.agent.service")

__all__ = ["AgentService", "run_agent"]


class AgentService:
    """编排门面。无状态，可安全复用。"""

    async def run(self, request: AgentRunRequest) -> AsyncIterator[AgentStreamEvent]:
        """执行一次 Agent 运行，产出对外契约事件流。

        Args:
            request: 已解析的请求体。

        Yields:
            :class:`AgentStreamEvent` —— 每帧形如 ``{"type": "...", "data": {...}}``。

        Raises:
            ValueError: 请求体不合法（空 context / 空 messages）。
        """
        try:
            self._validate(request)
        except AgentError as exc:
            # 🔴 校验失败也要走 error 帧，不能让异常裸奔：
            #    Java 侧靠 error 帧收尾落库，直接抛异常会断流且拿不到错误码。
            logger.warning("[service] 请求校验失败 code=%s message=%s traceId=%s",
                           exc.code, exc.message, current_trace_id() or "-")
            yield AgentStreamEvent(type=SseEventType.ERROR, data=exc.to_payload())
            return

        runtime = AgentRuntime(request)
        timeout = request.timeout_seconds_or_default()

        try:
            # 🔴 整体超时用 ``asyncio.timeout`` 包住**整个生成器**：
            #    逐帧 wait_for 会每次都重置计时，总耗时变成「帧数 × timeout」，
            #    等于没有超时。
            async with asyncio.timeout(timeout):
                async for event in runtime.run():
                    yield AgentStreamEvent(type=event.type, data=event.data)
        except TimeoutError:
            logger.warning("[service] 执行超时(%ss) traceId=%s", timeout, current_trace_id() or "-")
            # 超时也要发 error 帧：Java 侧靠它收尾落库，否则链路永远停在 RUNNING
            yield AgentStreamEvent(type=SseEventType.ERROR, data={
                "code": ErrorCode.AGENT_TIMEOUT,
                "message": f"Agent 执行超时（{timeout}s）",
            })

    @staticmethod
    def _validate(request: AgentRunRequest) -> None:
        """请求体校验。

        🔴 **空 messages 直接拒绝**：没有用户输入的对话没有意义，
        而让模型「自己开个头」会消耗 token 且结果不可预期。

        🔴 **抛 ``AgentError`` 而不是 ``ValueError``**：错误码要能
        区分「参数问题(40001)」与「内部故障(50000)」——
        前者是用户/调用方的错，后者是我们的错，处置方式不同。
        """
        if request.context is None:
            raise AgentError("context 不能为空", code=ErrorCode.PARAM_INVALID)
        if not request.context.messages:
            raise AgentError("messages 不能为空", code=ErrorCode.PARAM_INVALID)


#: 模块级单例。**无状态**，可安全共享。
_service = AgentService()


async def run_agent(request: AgentRunRequest) -> AsyncIterator[AgentStreamEvent]:
    """便捷入口：执行一次 Agent 运行。"""
    async for event in _service.run(request):
        yield event

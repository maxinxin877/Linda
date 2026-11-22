"""工具轮数触顶后的降级标记测试。

背景：``degraded`` 只在 done 帧里临时可见，Java 侧 ``AgentRunSummary``
并不落库它 —— 所以「本轮是被工具轮数上限限制掉的」这个事实**全靠
finishReason 承载**。若 finishReason 显示 stop，链路页会把这个回答
和「正常一轮说完」完全等同起来，排查时看不出它本该继续调工具。

真实缺陷（2026-11-12）：`test_tool_limit_degrades_to_direct_answer` 只覆盖了
「模型在被禁用工具后仍请求工具」的分支（走 tool_limit），漏了更常见的
「模型被禁用工具后直接收手」分支 —— 那条路掉进 else 取了 "stop"，
降级信息丢失且没有任何测试发现。
"""

from __future__ import annotations

import os
import sys
from typing import Any, Dict, List

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from app.agent.runtime import AgentRuntime
from app.agent.schema import AgentRunRequest, SseEventType
from app.client.llm import LlmDelta, ToolCallDelta


class FakeLlm:
    def __init__(self, rounds: List[List[LlmDelta]]) -> None:
        self.rounds = rounds
        self.calls: List[Dict[str, Any]] = []

    async def stream_chat(self, **kwargs: Any):
        index = min(len(self.calls), len(self.rounds) - 1)
        self.calls.append(kwargs)
        for delta in self.rounds[index]:
            yield delta


def build_request(tool_call_limit: int) -> AgentRunRequest:
    payload: Dict[str, Any] = {
        "context": {
            "agentConfig": {
                "agentId": 1001,
                "modelName": "qwen-plus",
                "baseUrl": "https://example.invalid/v1",
                "apiKey": "sk-test",
                "systemPrompt": "你是助手。",
                "extra": {},
            },
            "messages": [{"role": "USER", "content": "查天气"}],
            "tools": [{
                "name": "weather__get_weather__weather__get_weather",
                "description": "查天气",
                "parameters": {"type": "object", "properties": {}},
                "refId": 200,
                "pluginCode": "weather__get_weather",
            }],
            "variables": {},
            "traceId": "d" * 32,
        },
        "toolCallLimit": tool_call_limit,
        "timeoutSeconds": 30,
    }
    return AgentRunRequest.model_validate(payload)


def done_event(events: List[Any]) -> Dict[str, Any]:
    for event in events:
        if event.type == SseEventType.DONE:
            return event.data
    raise AssertionError("没有 done 事件")


@pytest.mark.asyncio
async def test_degraded_round_model_stops_by_itself_still_marks_tool_limit(monkeypatch):
    """触顶后模型**自己收手**（不请求工具），finishReason 仍必须是 tool_limit。

    这是此前漏测的分支：degraded=True 但 tool_calls 为空。
    """
    from app.client import tool as tool_module

    class _Ok:
        def __init__(self, **kwargs: Any) -> None:
            pass

        async def invoke(self, **kwargs: Any):
            return {"success": True, "data": {"temp": 20}, "error": None}

        async def aclose(self) -> None:
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _Ok)

    # 第 1 轮：正常调工具；第 2 轮（触顶，已禁用工具）：模型直接作答，不请求工具
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c1", name="weather__get_weather__weather__get_weather",
            arguments="{}", index=0)], finish_reason="tool_calls")],
        [LlmDelta(content="今天 20 度", finish_reason="stop")],
    ])

    request = build_request(tool_call_limit=1)
    rt = AgentRuntime(request)
    rt.llm = llm  # type: ignore[assignment]

    events = [e async for e in rt.run()]
    payload = done_event(events)

    assert payload["degraded"] is True, "第 2 轮应处于降级状态"
    assert payload["finishReason"] == "tool_limit", (
        f"降级轮即使模型自己收手，也必须标 tool_limit；"
        f"实际是 {payload['finishReason']!r} —— "
        "degraded 不落库，这个信息只靠 finishReason 承载"
    )


@pytest.mark.asyncio
async def test_non_degraded_round_keeps_model_finish_reason(monkeypatch):
    """对照用例：未降级的正常结束必须保留模型的 stop，不能被改成 tool_limit。

    没有这条，「无条件写 tool_limit」也会让上一条通过（假绿）。
    """
    from app.client import tool as tool_module

    class _Ok:
        def __init__(self, **kwargs: Any) -> None:
            pass

        async def invoke(self, **kwargs: Any):
            return {"success": True, "data": {}, "error": None}

        async def aclose(self) -> None:
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _Ok)

    # 只有一轮且直接作答，没碰工具上限
    llm = FakeLlm([[LlmDelta(content="直接回答", finish_reason="stop")]])

    request = build_request(tool_call_limit=3)
    rt = AgentRuntime(request)
    rt.llm = llm  # type: ignore[assignment]

    events = [e async for e in rt.run()]
    payload = done_event(events)

    assert payload["degraded"] is False
    assert payload["finishReason"] == "stop", "未降级时不能篡改模型的结束原因"


@pytest.mark.asyncio
async def test_configured_limit_six_allows_four_tool_rounds(monkeypatch):
    """用固定模型回应验证配置值决定触顶位置，不依赖真实模型。"""
    from app.client import tool as tool_module

    class _Ok:
        calls = 0

        def __init__(self, **kwargs: Any) -> None:
            pass

        async def invoke(self, **kwargs: Any):
            type(self).calls += 1
            return {"success": True, "data": {}, "error": None}

        async def aclose(self) -> None:
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _Ok)

    tool_name = "weather__get_weather__weather__get_weather"
    scripted_rounds = [
        [LlmDelta(tool_calls=[ToolCallDelta(
            id=f"c{i}", name=tool_name, arguments="{}", index=0)],
            finish_reason="tool_calls")]
        for i in range(1, 5)
    ] + [[LlmDelta(content="四轮检索完成", finish_reason="stop")]]

    async def run_with_limit(limit: int):
        llm = FakeLlm(scripted_rounds)
        runtime = AgentRuntime(build_request(tool_call_limit=limit))
        runtime.llm = llm  # type: ignore[assignment]
        events = [event async for event in runtime.run()]
        return llm, done_event(events)

    _Ok.calls = 0
    limit_six_llm, limit_six_done = await run_with_limit(6)

    assert len(limit_six_llm.calls) == 5
    assert all(call.get("tools") for call in limit_six_llm.calls[:4])
    assert _Ok.calls == 4
    assert limit_six_done["degraded"] is False
    assert limit_six_done["finishReason"] == "stop"

    _Ok.calls = 0
    limit_three_llm, limit_three_done = await run_with_limit(3)

    # 第 4 轮触顶且模型只返回工具调用时，运行时会再补一次无工具作答。
    assert len(limit_three_llm.calls) == 5
    assert all(call.get("tools") for call in limit_three_llm.calls[:3])
    assert limit_three_llm.calls[3].get("tools") is None
    assert limit_three_llm.calls[4].get("tools") is None
    assert _Ok.calls == 3, "第 4 轮处于降级状态，不应执行工具"
    assert limit_three_done["degraded"] is True
    assert limit_three_done["finishReason"] == "tool_limit"

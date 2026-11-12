"""工具失败计数的回归测试。

背景：``toolCallCount`` 只表示"工具被调用了几次"，全失败时它也 > 0。
于是「调用 3 次、失败 3 次」和「调用 3 次、全成功」在链路上一模一样，
排查时只能逐个点开 tool_result 才能发现。

本测试钉住 ``toolFailedCount`` 的口径：
- 工具失败 → 计入失败数，且不中断整轮
- 工具成功 → 不计入
- 失败发生在调用 Java 之前（如缺 refId）也要计入 —— 这类失败
  连 plugin_invocation 都写不进去，链路计数是唯一可见的痕迹
"""

from __future__ import annotations

import os
import sys
from typing import Any, Dict, List, Optional

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from app.agent import runtime as runtime_module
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


def build_request(tools: List[Dict[str, Any]]) -> AgentRunRequest:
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
            "messages": [{"role": "USER", "content": "算一下 45*3"}],
            "tools": tools,
            "variables": {},
            "traceId": "c" * 32,
        },
        "toolCallLimit": 3,
        "timeoutSeconds": 30,
    }
    return AgentRunRequest.model_validate(payload)


def done_event(events: List[Any]) -> Dict[str, Any]:
    for event in events:
        if event.type == SseEventType.DONE:
            return event.data
    raise AssertionError("没有 done 事件")


@pytest.fixture()
def failing_plugin_client(monkeypatch: pytest.MonkeyPatch):
    """让插件执行抛 ToolExecutionUnavailable（模拟核心 F 返回 404）。"""
    from app.client import tool as tool_module

    class _Fail:
        def __init__(self, **kwargs: Any) -> None:
            pass

        async def invoke(self, **kwargs: Any):
            raise tool_module.ToolExecutionUnavailable(
                "插件执行返回 HTTP 404: 该插件下工具不存在"
            )

        async def aclose(self) -> None:
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _Fail)


@pytest.fixture()
def ok_plugin_client(monkeypatch: pytest.MonkeyPatch):
    """让插件执行成功。"""
    from app.client import tool as tool_module

    class _Ok:
        def __init__(self, **kwargs: Any) -> None:
            pass

        async def invoke(self, **kwargs: Any):
            return {"success": True, "data": {"result": 135}, "error": None}

        async def aclose(self) -> None:
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _Ok)


@pytest.mark.asyncio
async def test_failed_tool_is_counted(failing_plugin_client):
    """工具失败必须计入 toolFailedCount，同时不中断整轮。"""
    request = build_request([{
        "name": "math__calculator__math__calculator",
        "description": "计算器",
        "parameters": {"type": "object", "properties": {}},
        "refId": 2000000000000000005,
        "pluginCode": "math__calculator",
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c1", name="math__calculator__math__calculator",
            arguments='{"expression":"45*3"}', index=0)],
            finish_reason="tool_calls")],
        [LlmDelta(content="算不了", finish_reason="stop")],
    ])
    rt = AgentRuntime(request)
    rt.llm = llm  # type: ignore[assignment]

    events = [e async for e in rt.run()]
    payload = done_event(events)

    assert payload["toolCallCount"] == 1, "调用一次"
    assert payload["toolFailedCount"] == 1, "失败一次必须被记录"
    # 失败不中断整轮：仍应有 token 与 done
    assert any(e.type == SseEventType.TOKEN for e in events)


@pytest.mark.asyncio
async def test_successful_tool_not_counted_as_failed(ok_plugin_client):
    """工具成功时失败数必须为 0 —— 反向对照，防止无条件累加。"""
    request = build_request([{
        "name": "math__calculator__math__calculator",
        "description": "计算器",
        "parameters": {"type": "object", "properties": {}},
        "refId": 2000000000000000005,
        "pluginCode": "math__calculator",
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c1", name="math__calculator__math__calculator",
            arguments='{"expression":"45*3"}', index=0)],
            finish_reason="tool_calls")],
        [LlmDelta(content="135", finish_reason="stop")],
    ])
    rt = AgentRuntime(request)
    rt.llm = llm  # type: ignore[assignment]

    events = [e async for e in rt.run()]
    payload = done_event(events)

    assert payload["toolCallCount"] == 1
    assert payload["toolFailedCount"] == 0, "成功不应计入失败"


@pytest.mark.asyncio
async def test_failure_before_calling_java_still_counted():
    """缺 refId 时工具根本没调到 Java，也要计入失败。

    这类失败连 plugin_invocation 都写不进去（Java 收不到请求），
    链路里的 toolFailedCount 是唯一可见的痕迹。
    """
    request = build_request([{
        "name": "math__calculator__math__calculator",
        "description": "计算器",
        "parameters": {"type": "object", "properties": {}},
        # 故意不给 refId
        "pluginCode": "math__calculator",
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c1", name="math__calculator__math__calculator",
            arguments='{"expression":"45*3"}', index=0)],
            finish_reason="tool_calls")],
        [LlmDelta(content="算不了", finish_reason="stop")],
    ])
    rt = AgentRuntime(request)
    rt.llm = llm  # type: ignore[assignment]

    events = [e async for e in rt.run()]
    payload = done_event(events)

    assert payload["toolFailedCount"] == 1, "调用 Java 之前失败也必须计入"


@pytest.mark.asyncio
async def test_business_failure_counts_as_failed(monkeypatch):
    """Java 返回 success=false（工具跑了但业务失败）必须计入 toolFailedCount。

    背景（2026-11-12 实测）：原实现只在异常分支计失败。
    插件/工作流正常返回 HTTP 200 但 body.success=false 时，走的是成功分支：
    tool_result 的 status 写 SUCCESS、toolFailedCount 不增，
    而 output 里却带着 {"error": ...}。
    结果链路页显示「这轮工具全部成功」，实际上一个都没成。
    """
    import app.client.tool as tool_module
    from app.agent.runtime import AgentRuntime

    class _BusinessFail:
        def __init__(self, **kwargs: Any) -> None:
            pass

        async def invoke(self, **kwargs: Any):
            return {"success": False, "data": None, "error": "目标服务返回 500"}

        async def aclose(self) -> None:
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _BusinessFail)

    request = build_request([{
        "name": "math__calculator__math__calculator",
        "description": "计算器",
        "parameters": {"type": "object", "properties": {}},
        "refId": 2000000000000000005,
        "pluginCode": "math__calculator",
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c1", name="math__calculator__math__calculator",
            arguments='{"expression":"1+1"}', index=0)],
            finish_reason="tool_calls")],
        [LlmDelta(content="工具没成功", finish_reason="stop")],
    ])
    rt = AgentRuntime(request)
    rt.llm = llm  # type: ignore[assignment]

    events = [e async for e in rt.run()]
    payload = done_event(events)

    assert payload["toolCallCount"] == 1
    assert payload["toolFailedCount"] == 1, "业务失败必须计入失败次数"

    # tool_result 的 status 也必须是 FAILED —— Java 侧据此落 plugin_invocation
    results = [e for e in events if e.type == SseEventType.TOOL_RESULT]
    assert len(results) == 1
    assert results[0].data["status"] == "FAILED"
    assert results[0].data["error"] == "目标服务返回 500"
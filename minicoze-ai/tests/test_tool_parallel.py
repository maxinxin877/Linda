"""工具并行执行的测试。

———— 为什么这个文件必须存在 ————
「并行改完了、测试都过了」是典型的**假绿**场景：串行实现同样能让所有
功能用例通过。真正要验证的是**耗时**：

    两个各 sleep 0.5s 的工具，并行总耗时应 < 0.8s；
    串行则约 1.0s。

只断言「两个工具都成功了」等于没测并行。

———— 另一个必须守的点 ————
事件顺序。并行执行后如果直接把事件按完成顺序吐出去，
前端「tool_result 之后紧跟 reference」的假设会被破坏，
引用会挂到错误的工具卡片上。所以断言：事件顺序 = tool_calls 原始顺序。
"""

from __future__ import annotations

import asyncio
import time

import pytest

from app.agent.runtime import AgentRuntime
from app.agent.schema import AgentRunRequest, SseEventType
from app.client.llm import LlmDelta, ToolCallDelta


class FakeLlm:
    def __init__(self, rounds):
        self.rounds = rounds
        self.calls = []

    async def stream_chat(self, **kwargs):
        index = min(len(self.calls), len(self.rounds) - 1)
        self.calls.append(kwargs)
        for delta in self.rounds[index]:
            yield delta


def build_request(tools, tool_call_limit: int = 3) -> AgentRunRequest:
    payload = {
        "context": {
            "agentConfig": {
                "agentId": 1001,
                "modelName": "qwen-plus",
                "baseUrl": "https://example.invalid/v1",
                "apiKey": "sk-test",
                "systemPrompt": "你是助手。",
                "extra": {},
            },
            "messages": [{"role": "USER", "content": "并行测试"}],
            "tools": tools,
            "variables": {},
            "traceId": "e" * 32,
        },
        "toolCallLimit": tool_call_limit,
        "timeoutSeconds": 30,
    }
    return AgentRunRequest.model_validate(payload)


def _spec(name: str, ref_id: int) -> dict:
    return {
        "name": name,
        "description": "测试工具",
        "parameters": {"type": "object", "properties": {}},
        "refId": ref_id,
        "pluginCode": name.split("__")[0],
    }


def _tool_call(index: int, name: str) -> ToolCallDelta:
    return ToolCallDelta(id=f"c{index}", name=name, arguments="{}", index=index)


@pytest.mark.asyncio
async def test_tools_run_in_parallel_measured_by_time(monkeypatch):
    """🔴 用**耗时**证明并行，而不是用「都成功了」。

    两个各 sleep 0.5s 的假工具：
      串行 ≈ 1.0s，并行 ≈ 0.5s。
    阈值取 0.8s：足以区分两者，又留了调度抖动余量。
    """
    from app.client import tool as tool_module

    class _SlowTool:
        def __init__(self, **kwargs):
            pass

        async def invoke(self, *, tool_name, **kwargs):
            await asyncio.sleep(0.5)
            return {"success": True, "data": {"tool": tool_name}, "error": None}

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _SlowTool)

    names = ["p__a__a", "p__b__b"]
    llm = FakeLlm([
        [LlmDelta(tool_calls=[
            _tool_call(0, names[0]),
            _tool_call(1, names[1]),
        ], finish_reason="tool_calls")],
        [LlmDelta(content="完成", finish_reason="stop")],
    ])
    request = build_request([_spec(n, 200 + i) for i, n in enumerate(names)])
    rt = AgentRuntime(request)
    rt.llm = llm

    started = time.monotonic()
    events = [e async for e in rt.run()]
    elapsed = time.monotonic() - started

    assert elapsed < 0.8, (
        f"两个各 0.5s 的工具耗时 {elapsed:.2f}s，说明仍是串行（并行应 < 0.8s）"
    )
    results = [e for e in events if e.type == SseEventType.TOOL_RESULT]
    assert len(results) == 2, "两个工具都必须产出 tool_result"


@pytest.mark.asyncio
async def test_event_order_follows_tool_call_order(monkeypatch):
    """事件顺序必须等于 tool_calls 原始顺序，而不是完成顺序。

    让第一个工具更慢，若按完成顺序发事件，第二个会先出现。
    """
    from app.client import tool as tool_module

    class _UnevenTool:
        def __init__(self, **kwargs):
            pass

        async def invoke(self, *, tool_name, **kwargs):
            # a 慢、b 快：完成顺序会是 b、a
            await asyncio.sleep(0.3 if "_a" in tool_name else 0.05)
            return {"success": True, "data": {}, "error": None}

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _UnevenTool)

    names = ["p__a__a", "p__b__b"]
    llm = FakeLlm([
        [LlmDelta(tool_calls=[
            _tool_call(0, names[0]),
            _tool_call(1, names[1]),
        ], finish_reason="tool_calls")],
        [LlmDelta(content="完成", finish_reason="stop")],
    ])
    request = build_request([_spec(n, 200 + i) for i, n in enumerate(names)])
    rt = AgentRuntime(request)
    rt.llm = llm

    events = [e async for e in rt.run()]

    result_ids = [
        e.data["toolCallId"]
        for e in events if e.type == SseEventType.TOOL_RESULT
    ]
    assert result_ids == ["c0", "c1"], (
        f"事件顺序是 {result_ids}，应保持 tool_calls 原始顺序 ['c0','c1']。"
        "按完成顺序发事件会破坏前端「tool_result 紧跟 reference」的假设。"
    )


@pytest.mark.asyncio
async def test_one_failure_does_not_block_the_other(monkeypatch):
    """一个工具失败不能影响另一个（失败隔离）。"""
    from app.client import tool as tool_module

    class _MixedTool:
        def __init__(self, **kwargs):
            pass

        async def invoke(self, *, tool_name, **kwargs):
            await asyncio.sleep(0.05)
            if "_bad" in tool_name:
                raise tool_module.ToolExecutionUnavailable("模拟失败")
            return {"success": True, "data": {"ok": True}, "error": None}

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _MixedTool)

    names = ["p__bad__bad", "p__good__good"]
    llm = FakeLlm([
        [LlmDelta(tool_calls=[
            _tool_call(0, names[0]),
            _tool_call(1, names[1]),
        ], finish_reason="tool_calls")],
        [LlmDelta(content="完成", finish_reason="stop")],
    ])
    request = build_request([_spec(n, 200 + i) for i, n in enumerate(names)])
    rt = AgentRuntime(request)
    rt.llm = llm

    events = [e async for e in rt.run()]

    done = next(e for e in events if e.type == SseEventType.DONE)
    assert done.data["toolCallCount"] == 2
    assert done.data["toolFailedCount"] == 1, (
        "失败数必须是 1；并行下若用实例属性存储会互相覆盖导致统计为 0"
    )


@pytest.mark.asyncio
async def test_counts_are_correct_under_parallel(monkeypatch):
    """并行下的计数必须准确 —— 这是实例状态改为事件载荷的直接原因。"""
    from app.client import tool as tool_module

    class _Tool:
        def __init__(self, **kwargs):
            pass

        async def invoke(self, *, tool_name, **kwargs):
            await asyncio.sleep(0.02)
            if "_bad" in tool_name:
                raise tool_module.ToolExecutionUnavailable("失败")
            return {"success": True, "data": {}, "error": None}

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _Tool)

    # 3 个工具：2 成功 1 失败
    names = ["p__ok1__ok1", "p__bad__bad", "p__ok2__ok2"]
    llm = FakeLlm([
        [LlmDelta(tool_calls=[_tool_call(i, n) for i, n in enumerate(names)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="完成", finish_reason="stop")],
    ])
    request = build_request([_spec(n, 200 + i) for i, n in enumerate(names)])
    rt = AgentRuntime(request)
    rt.llm = llm

    events = [e async for e in rt.run()]
    done = next(e for e in events if e.type == SseEventType.DONE)

    assert done.data["toolCallCount"] == 3
    assert done.data["toolFailedCount"] == 1

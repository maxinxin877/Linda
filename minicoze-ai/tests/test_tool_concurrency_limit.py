"""工具并发的上限与超时保护测试。

并行的两个配套限制，缺一个都会引入新故障：

1. **并发上限**：不限制的话，10 个工具会同时打到下游。
   本地连接池（httpx max_connections=100）不是瓶颈，
   真正被打爆的是 Java 之后的外部 HTTP 服务。

2. **单工具超时**：asyncio.gather 默认等最慢的。
   没有超时，一个卡死的工具会把整轮对话拖到整体超时。
"""

from __future__ import annotations

import asyncio
import time

import pytest

from app.agent.runtime import AgentRuntime
from app.agent.schema import AgentRunRequest, SseEventType
from app.core.config import settings


class FakeLlm:
    def __init__(self, rounds):
        self.rounds = rounds
        self.calls = []

    async def stream_chat(self, **kwargs):
        index = min(len(self.calls), len(self.rounds) - 1)
        self.calls.append(kwargs)
        for delta in self.rounds[index]:
            yield delta


def build_request(tools) -> AgentRunRequest:
    return AgentRunRequest.model_validate({
        "context": {
            "agentConfig": {
                "agentId": 1001, "modelName": "m", "baseUrl": "https://x.invalid/v1",
                "apiKey": "sk", "systemPrompt": "", "extra": {},
            },
            "messages": [{"role": "USER", "content": "并发测试"}],
            "tools": tools, "variables": {}, "traceId": "f" * 32,
        },
        "toolCallLimit": 3, "timeoutSeconds": 60,
    })


def _spec(name: str, i: int) -> dict:
    return {"name": name, "description": "d",
            "parameters": {"type": "object", "properties": {}},
            "refId": 300 + i, "pluginCode": name.split("__")[0]}


@pytest.mark.asyncio
async def test_concurrency_is_capped(monkeypatch):
    """同时在执行的工具数不得超过 settings.tool_max_concurrency。"""
    from app.client import tool as tool_module
    from app.client.llm import LlmDelta, ToolCallDelta

    peak = {"current": 0, "max": 0}

    class _CountingTool:
        def __init__(self, **kwargs):
            pass

        async def invoke(self, *, tool_name, **kwargs):
            peak["current"] += 1
            peak["max"] = max(peak["max"], peak["current"])
            await asyncio.sleep(0.1)
            peak["current"] -= 1
            return {"success": True, "data": {}, "error": None}

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _CountingTool)
    monkeypatch.setattr(settings, "tool_max_concurrency", 2)

    names = [f"p__t{i}__t{i}" for i in range(6)]
    llm = FakeLlm([
        [LlmDelta(tool_calls=[
            ToolCallDelta(id=f"c{i}", name=n, arguments="{}", index=i)
            for i, n in enumerate(names)
        ], finish_reason="tool_calls")],
        [LlmDelta(content="完成", finish_reason="stop")],
    ])
    rt = AgentRuntime(build_request([_spec(n, i) for i, n in enumerate(names)]))
    rt.llm = llm

    await asyncio.wait_for(
        _drain(rt.run()), timeout=10
    )

    assert peak["max"] <= 2, (
        f"峰值并发 {peak['max']} 超过上限 2 —— 会一次把下游打满"
    )


async def _drain(agen):
    """消费异步生成器到底（只是为了让它跑完）。"""
    async for _ in agen:
        pass


@pytest.mark.asyncio
async def test_single_tool_timeout_does_not_block_batch(monkeypatch):
    """一个工具卡死，超时后标记失败，其余工具结果照常返回。"""
    from app.client import tool as tool_module
    from app.client.llm import LlmDelta, ToolCallDelta

    class _MixedTool:
        def __init__(self, **kwargs):
            pass

        async def invoke(self, *, tool_name, **kwargs):
            if "_hang" in tool_name:
                await asyncio.sleep(10)  # 远超超时阈值
            else:
                await asyncio.sleep(0.05)
            return {"success": True, "data": {}, "error": None}

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _MixedTool)
    monkeypatch.setattr(settings, "tool_timeout_seconds", 0.3)

    names = ["p__hang__hang", "p__fast__fast"]
    llm = FakeLlm([
        [LlmDelta(tool_calls=[
            ToolCallDelta(id=f"c{i}", name=n, arguments="{}", index=i)
            for i, n in enumerate(names)
        ], finish_reason="tool_calls")],
        [LlmDelta(content="完成", finish_reason="stop")],
    ])
    rt = AgentRuntime(build_request([_spec(n, i) for i, n in enumerate(names)]))
    rt.llm = llm

    started = time.monotonic()
    events = [e async for e in rt.run()]
    elapsed = time.monotonic() - started

    assert elapsed < 3, f"超时保护未生效，耗时 {elapsed:.1f}s"

    results = {e.data["toolCallId"]: e.data["status"]
               for e in events if e.type == SseEventType.TOOL_RESULT}
    assert results.get("c0") == "FAILED", "卡死的工具应标记为失败"
    assert results.get("c1") == "SUCCESS", "另一个工具不受影响"

    done = next(e for e in events if e.type == SseEventType.DONE)
    assert done.data["toolFailedCount"] == 1


@pytest.mark.asyncio
async def test_timeout_message_is_actionable(monkeypatch):
    """超时错误信息要说清是超时，不能只给一个空错误。"""
    from app.client import tool as tool_module
    from app.client.llm import LlmDelta, ToolCallDelta

    class _HangTool:
        def __init__(self, **kwargs):
            pass

        async def invoke(self, **kwargs):
            await asyncio.sleep(10)

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _HangTool)
    monkeypatch.setattr(settings, "tool_timeout_seconds", 0.2)

    llm = FakeLlm([
        [LlmDelta(tool_calls=[
            ToolCallDelta(id="c0", name="p__hang__hang", arguments="{}", index=0)
        ], finish_reason="tool_calls")],
        [LlmDelta(content="完成", finish_reason="stop")],
    ])
    rt = AgentRuntime(build_request([_spec("p__hang__hang", 0)]))
    rt.llm = llm

    events = [e async for e in rt.run()]
    result = next(e for e in events if e.type == SseEventType.TOOL_RESULT)

    assert "超时" in (result.data.get("error") or ""), (
        f"超时错误信息不可读: {result.data.get('error')!r}"
    )

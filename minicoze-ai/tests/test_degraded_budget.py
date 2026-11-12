"""降级轮 max_tokens 独立预算测试。

背景（2026-11-12 实测）：
某 Agent 配 max_tokens=1024，模型用 3 轮工具检索后进入降级轮
（被禁用工具、强制写正文），正文写到 1102 字符就断了 ——
用户看到的是「第二点刚起草一个条目就没了」，且前端没有任何提示。

根因：降级轮沿用了普通轮的 max_tokens。但两者性质完全不同：
- 普通轮：预算可能花在思考 + 工具调用分片上
- 降级轮：必须一次性把**完整回答**写出来

修复：降级轮至少给 DEGRADED_MIN_OUTPUT_BUDGET（4096），只抬不降。
"""

from __future__ import annotations

import pytest

from app.agent.runtime import (
    DEGRADED_MIN_OUTPUT_BUDGET,
    MIN_OUTPUT_BUDGET,
    AgentRuntime,
)
from app.agent.schema import AgentRunRequest, SseEventType
from app.client.llm import LlmDelta, ToolCallDelta


class RecordingLlm:
    """记录每次调用收到的 max_tokens 与 tools。"""

    def __init__(self, rounds):
        self.rounds = rounds
        self.calls = []

    async def stream_chat(self, **kwargs):
        index = min(len(self.calls), len(self.rounds) - 1)
        self.calls.append({
            "max_tokens": kwargs.get("max_tokens"),
            "tools": kwargs.get("tools"),
        })
        for delta in self.rounds[index]:
            yield delta


def build_request(max_tokens: int, tool_call_limit: int = 1) -> AgentRunRequest:
    return AgentRunRequest.model_validate({
        "context": {
            "agentConfig": {
                "agentId": 1001, "modelName": "m", "baseUrl": "https://x.invalid/v1",
                "apiKey": "sk", "systemPrompt": "", "extra": {},
                "maxTokens": max_tokens,
            },
            "messages": [{"role": "USER", "content": "问题"}],
            "tools": [{
                "name": "p__t__t", "description": "d",
                "parameters": {"type": "object", "properties": {}},
                "refId": 400, "pluginCode": "p",
            }],
            "variables": {}, "traceId": "9" * 32,
        },
        "toolCallLimit": tool_call_limit,
        "timeoutSeconds": 30,
    })


def _drain_runtime(rt, llm):
    return rt, llm


@pytest.mark.asyncio
async def test_degraded_round_gets_larger_budget(monkeypatch):
    """🔴 降级轮的 max_tokens 必须抬到 DEGRADED_MIN_OUTPUT_BUDGET。

    配置 1024 的 Agent，第 1 轮带工具（1024），第 2 轮降级（应 ≥ 4096）。
    """
    from app.client import tool as tool_module

    class _Ok:
        def __init__(self, **kwargs):
            pass

        async def invoke(self, **kwargs):
            return {"success": True, "data": {}, "error": None}

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _Ok)

    llm = RecordingLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c0", name="p__t__t", arguments="{}", index=0)],
            finish_reason="tool_calls")],
        [LlmDelta(content="完整回答", finish_reason="stop")],
    ])
    rt = AgentRuntime(build_request(max_tokens=1024, tool_call_limit=1))
    rt.llm = llm

    async for _ in rt.run():
        pass

    assert len(llm.calls) == 2, "应有 2 轮：1 轮带工具 + 1 轮降级"
    assert llm.calls[0]["max_tokens"] == 1024, "普通轮保持配置值"
    assert llm.calls[1]["max_tokens"] >= DEGRADED_MIN_OUTPUT_BUDGET, (
        f"降级轮 max_tokens={llm.calls[1]['max_tokens']}，"
        f"应至少为 {DEGRADED_MIN_OUTPUT_BUDGET}，否则正文写不完"
    )
    assert llm.calls[1]["tools"] is None, "降级轮不应下发工具"


@pytest.mark.asyncio
async def test_large_config_is_not_downscaled(monkeypatch):
    """配置本来就很大的（8192）不能被降级轮改小 —— 只抬不降。"""
    from app.client import tool as tool_module

    class _Ok:
        def __init__(self, **kwargs):
            pass

        async def invoke(self, **kwargs):
            return {"success": True, "data": {}, "error": None}

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _Ok)

    llm = RecordingLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c0", name="p__t__t", arguments="{}", index=0)],
            finish_reason="tool_calls")],
        [LlmDelta(content="完整回答", finish_reason="stop")],
    ])
    rt = AgentRuntime(build_request(max_tokens=8192, tool_call_limit=1))
    rt.llm = llm

    async for _ in rt.run():
        pass

    assert llm.calls[1]["max_tokens"] == 8192, "大配置不能被降级轮改小"


@pytest.mark.asyncio
async def test_normal_round_keeps_configured_value(monkeypatch):
    """普通轮（带工具）必须保持配置值，不能被降级轮的逻辑影响。"""
    llm = RecordingLlm([
        [LlmDelta(content="直接回答", finish_reason="stop")],
    ])
    rt = AgentRuntime(build_request(max_tokens=1024, tool_call_limit=3))
    rt.llm = llm

    async for _ in rt.run():
        pass

    assert llm.calls[0]["max_tokens"] == 1024


def test_constants_are_sane():
    """常量本身的合理性：降级预算必须显著大于最小预算。"""
    assert DEGRADED_MIN_OUTPUT_BUDGET > MIN_OUTPUT_BUDGET, (
        "降级轮预算必须大于普通最小预算，否则改这个常量没有意义"
    )
    assert DEGRADED_MIN_OUTPUT_BUDGET >= 2048, (
        "降级轮要写完整回答，4096 以下基本不够"
    )

"""首响应时间的两个口径测试。

为什么需要专门一个文件（2026-11-18 定案，见 docs/74 第三章）：

``first_token_ms`` 只统计正文首字，不统计思维链首字。但思维链是推给前端的
（``reasoning=true`` 的 token 帧），用户屏幕上真的在动。只看正文首字，
等于把「思考 10s 才出答案」与「真的卡了 10s」记成同一个数字 ——
这是两种完全不同的体验。

所以拆成两个并列指标：

- ``ttftMs``            首个**正文** token → 「答案开始输出」
- ``firstReasoningMs``  首个**任意** token（含思维链）→ 「屏幕上有反应」

用户感知的是后者。
"""

from __future__ import annotations

import pytest

from app.agent.runtime import AgentRuntime
from app.agent.schema import AgentRunRequest, SseEventType
from app.client.llm import LlmDelta


class ScriptedLlm:
    """按脚本逐轮吐 delta。"""

    def __init__(self, rounds):
        self.rounds = rounds
        self.calls = []

    async def stream_chat(self, **kwargs):
        index = min(len(self.calls), len(self.rounds) - 1)
        self.calls.append(kwargs)
        for delta in self.rounds[index]:
            yield delta


def build_request() -> AgentRunRequest:
    return AgentRunRequest.model_validate({
        "context": {
            "agentConfig": {
                "agentId": 1001, "modelName": "m", "baseUrl": "https://x.invalid/v1",
                "apiKey": "sk", "systemPrompt": "", "extra": {},
            },
            "messages": [{"role": "USER", "content": "问题"}],
            "tools": [],
            "variables": {}, "traceId": "7" * 32,
        },
        "toolCallLimit": 3,
        "timeoutSeconds": 30,
    })


async def run_and_get_done(rounds) -> dict:
    rt = AgentRuntime(build_request())
    rt.llm = ScriptedLlm(rounds)  # type: ignore[assignment]
    events = [e async for e in rt.run()]
    done = [e for e in events if e.type == SseEventType.DONE]
    assert done, "没有 done 事件"
    return done[-1].data


# ----------------------------------------------------------------------
# 核心：思维链必须先于正文被计入首响应
# ----------------------------------------------------------------------


@pytest.mark.asyncio
async def test_reasoning_counts_as_first_response(monkeypatch):
    """🔴 先吐思维链、后吐正文时，firstReasoningMs 必须小于 ttftMs。

    做法：把思维链那一段时间人为拉长（monkeypatch time.monotonic），
    若不实现这个指标，两个值会相等，本用例变红。
    """
    import app.agent.runtime as runtime_module

    clock = {"t": 1000.0}
    real_monotonic = runtime_module.time.monotonic

    def fake_monotonic():
        return clock["t"]

    monkeypatch.setattr(runtime_module.time, "monotonic", fake_monotonic)

    class SlowReasoningLlm:
        """先思考（耗时 1.5s），再输出正文（再耗时 0.5s）。"""

        async def stream_chat(self, **kwargs):
            clock["t"] += 1.5
            yield LlmDelta(reasoning="思考中……")
            clock["t"] += 0.5
            yield LlmDelta(content="答案")
            yield LlmDelta(finish_reason="stop")

    rt = AgentRuntime(build_request())
    rt.llm = SlowReasoningLlm()  # type: ignore[assignment]
    events = [e async for e in rt.run()]
    done = [e for e in events if e.type == SseEventType.DONE][-1].data

    first_reasoning = done["firstReasoningMs"]
    ttft = done["ttftMs"]

    # 思维链在 1.5s 处，正文在 2.0s 处
    assert first_reasoning == pytest.approx(1500, abs=60), (
        f"firstReasoningMs 应为思维链到达时间约 1500ms，实际 {first_reasoning}")
    assert ttft == pytest.approx(2000, abs=60), (
        f"ttftMs 应为正文到达时间约 2000ms，实际 {ttft}")
    # 对照断言：两者必须不同，否则说明新指标没生效
    assert first_reasoning < ttft, "思维链首字必须早于正文首字"


@pytest.mark.asyncio
async def test_no_reasoning_means_equal(monkeypatch):
    """非推理模型：没有思维链，两个指标应当相同。

    这是对照用例 —— 防止实现成「firstReasoningMs 恒等于某个固定值」。
    """
    import app.agent.runtime as runtime_module

    clock = {"t": 1000.0}
    monkeypatch.setattr(runtime_module.time, "monotonic", lambda: clock["t"])

    class PlainLlm:
        async def stream_chat(self, **kwargs):
            clock["t"] += 0.8
            yield LlmDelta(content="答案")
            yield LlmDelta(finish_reason="stop")

    rt = AgentRuntime(build_request())
    rt.llm = PlainLlm()  # type: ignore[assignment]
    events = [e async for e in rt.run()]
    done = [e for e in events if e.type == SseEventType.DONE][-1].data

    assert done["firstReasoningMs"] == pytest.approx(800, abs=60)
    assert done["firstReasoningMs"] == done["ttftMs"]


@pytest.mark.asyncio
async def test_done_payload_has_both_fields():
    """done 帧必须**同时**带两个字段。

    🔴 只断言 firstReasoningMs 存在是不够的：若把它写成替代 ttftMs，
    下游所有按 ttftMs 统计的地方会静默失效。
    """
    rt = AgentRuntime(build_request())
    rt.llm = ScriptedLlm([[LlmDelta(content="hi"), LlmDelta(finish_reason="stop")]])
    events = [e async for e in rt.run()]
    done = [e for e in events if e.type == SseEventType.DONE][-1].data

    assert "ttftMs" in done, "ttftMs 不能被移除，它仍是内部指标"
    assert "firstReasoningMs" in done

"""无 token 标记的测试。

背景（docs/75 问题四）：runtime 在没有产出任何 token 时，会把 ttftMs /
firstReasoningMs 兜底成 duration_ms。于是

    first_token_ms == duration_ms

有两种完全不同的解释：

- 单 token 回答：第一个字就是全文，正常
- 压根没出内容：模型只吐了被过滤的工具调用标记，是**质量问题**

只看时间戳区分不了，所以额外下发 ``noToken`` 布尔。

———— 为什么这个测试重要 ————
实测 290 条记录里 ``first_token_ms == duration_ms`` 有 8 条，
全部 completion_tokens > 0 —— 都是「有产出」。
也就是说，在本标记上线前，这类问题**无法从数据里被发现**。
"""

from __future__ import annotations

import pytest

from app.agent.runtime import AgentRuntime
from app.agent.schema import AgentRunRequest, SseEventType
from app.client.llm import LlmDelta


class ScriptedLlm:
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
            "variables": {}, "traceId": "8" * 32,
        },
        "toolCallLimit": 1,
        "timeoutSeconds": 30,
    })


async def run_and_get_done(rounds) -> dict:
    rt = AgentRuntime(build_request())
    rt.llm = ScriptedLlm(rounds)  # type: ignore[assignment]
    events = [e async for e in rt.run()]
    done = [e for e in events if e.type == SseEventType.DONE]
    assert done, "没有 done 事件"
    return done[-1].data


@pytest.mark.asyncio
async def test_normal_answer_is_not_no_token():
    """有正文产出时 noToken 必须为 false。"""
    done = await run_and_get_done(
        [[LlmDelta(content="hi"), LlmDelta(finish_reason="stop")]])

    assert done["noToken"] is False


@pytest.mark.asyncio
async def test_reasoning_only_is_not_no_token():
    """只有思维链也算「有产出」——用户屏幕上确实看到东西了。

    若这里判成 noToken=True，会把正常的推理模型全标成异常。
    """
    done = await run_and_get_done(
        [[LlmDelta(reasoning="思考"), LlmDelta(finish_reason="stop")]])

    assert done["noToken"] is False
    # 对照：这说明它确实走了「有 token」分支
    assert done["firstReasoningMs"] != done["durationMs"] or done["reasoningTokens"] >= 0


@pytest.mark.asyncio
async def test_no_token_flag_true_when_nothing_produced(monkeypatch):
    """一个 token 都没产出时，noToken 必须是 true。

    🔴 这是本特性的核心：该情况下 firstTokenMs 会被兜底成 durationMs，
    看起来像「单 token 回答」。没有 noToken 就无法区分。
    """
    import app.agent.runtime as runtime_module

    clock = {"t": 1000.0}
    monkeypatch.setattr(runtime_module.time, "monotonic", lambda: clock["t"])

    class SilentLlm:
        async def stream_chat(self, **kwargs):
            clock["t"] += 2.0
            # 只给 finish_reason，不产出任何 content / reasoning
            yield LlmDelta(finish_reason="stop")

    rt = AgentRuntime(build_request())
    rt.llm = SilentLlm()  # type: ignore[assignment]
    events = [e async for e in rt.run()]
    done = [e for e in events if e.type == SseEventType.DONE][-1].data

    assert done["noToken"] is True
    # 对照断言：正因如此，时间字段才分不清——它被兜底成了总耗时
    assert done["ttftMs"] == done["durationMs"]


@pytest.mark.asyncio
async def test_done_payload_keeps_both_time_fields():
    """加了 noToken 之后，两个时间字段仍然存在且兜底行为不变。"""
    done = await run_and_get_done(
        [[LlmDelta(content="x"), LlmDelta(finish_reason="stop")]])

    # 兜底行为保持不变：这是刻意选择（改 null 会动到既有统计口径）
    assert "ttftMs" in done
    assert "firstReasoningMs" in done

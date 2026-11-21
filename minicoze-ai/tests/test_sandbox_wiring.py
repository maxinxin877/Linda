"""代码沙箱工具的接线测试：开关、暴露、执行、失败回灌。

与 ``test_sandbox.py`` 的分工：
- 那个测 :class:`SandboxRunner` 自身的契约（kill / 截断 / 不抛）
- 这个测**接进 ReAct 循环之后**的行为 —— 工具是否真的传给模型、
  调用后是否真的产出 tool_call + tool_result、失败是否真的不中断整轮

———— 为什么这层必须单独测 ————
``test_sandbox.py`` 全绿只能证明「Runner 是好的」，
完全不能证明「模型能用到它」。中间还隔着三道闸门与一次工具分发，
任何一处接错（工具名拼错、definitions 没加、elif 分支漏了），
Runner 的单测依然全绿。

跑法::

    python -m pytest tests/test_sandbox_wiring.py -v
"""

from __future__ import annotations

import os
import sys
from typing import Any, Dict, List

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from app.agent import runtime as runtime_module
from app.agent import sandbox as sandbox_mod
from app.agent.runtime import AgentRuntime
from app.agent.schema import AgentRunRequest, SseEventType
from app.client.llm import LlmDelta


class FakeLlm:
    """按脚本逐轮返回增量，并记录模型实际收到的 tools。"""

    def __init__(self, rounds: List[List[LlmDelta]]) -> None:
        self.rounds = rounds
        self.calls: List[Dict[str, Any]] = []

    async def stream_chat(self, **kwargs: Any):
        index = min(len(self.calls), len(self.rounds) - 1)
        self.calls.append(kwargs)
        for delta in self.rounds[index]:
            yield delta


def build_request(*, user_text: str = "帮我算 1 到 100 的和") -> AgentRunRequest:
    payload: Dict[str, Any] = {
        "context": {
            "agentConfig": {
                "agentId": 1001,
                "modelName": "qwen-plus",
                "baseUrl": "https://example.invalid/v1",
                "apiKey": "sk-test-key",
                "systemPrompt": "你是助手。",
                "extra": {},
            },
            "messages": [{"role": "USER", "content": user_text}],
            "tools": [],
            "variables": {},
            "traceId": "c" * 32,
            "conversationId": 2001,
        },
        "toolCallLimit": 3,
        "timeoutSeconds": 30,
    }
    return AgentRunRequest.model_validate(payload)


def tool_names(fake_llm: FakeLlm) -> List[str]:
    """模型第一轮实际收到的工具名列表。"""
    tools = fake_llm.calls[0].get("tools") or []
    return [t["function"]["name"] for t in tools]


def sandbox_call_rounds() -> List[List[LlmDelta]]:
    """第 1 轮：模型请求执行代码；第 2 轮：模型给出文字结论。"""
    from app.client.llm import ToolCallDelta

    return [
        [
            # 🔴 tool_calls 必须用关键字传：LlmDelta 的第一个位置参数是 content，
            #    传成 LlmDelta(tool_calls=[...]) 才对；写成 LlmDelta([...]) 会把
            #    列表塞进 content，报 'ToolCallDelta' object has no attribute 'content'
            LlmDelta(tool_calls=[
                ToolCallDelta(
                    index=0,
                    id="call_1",
                    name=sandbox_mod.SANDBOX_TOOL_NAME,
                    arguments='{"code": "print(sum(range(101)))"}',
                )
            ]),
            LlmDelta(finish_reason="tool_calls"),
        ],
        [LlmDelta(content="结果是 5050。"), LlmDelta(finish_reason="stop")],
    ]


def _tool_call_delta(*, index: int, id: str, name: str, arguments: str) -> Any:
    from app.client.llm import ToolCallDelta

    return ToolCallDelta(id=id, name=name, arguments=arguments, index=index)


async def collect(runtime: AgentRuntime) -> List[Any]:
    return [event async for event in runtime.run()]


# ----------------------------------------------------------------------
# 三重闸门：任一不满足都不能暴露工具
# ----------------------------------------------------------------------


@pytest.mark.asyncio
async def test_tool_hidden_when_service_disabled(monkeypatch):
    """默认关闭 → 模型根本看不到这个工具，也就不会产生沙箱计费。"""
    monkeypatch.setattr(runtime_module.settings, "e2b_enabled", False)
    monkeypatch.setattr(runtime_module.settings, "e2b_api_key", "e2b_test")
    monkeypatch.setattr(runtime_module, "sandbox_is_available", lambda: True)

    fake = FakeLlm([[LlmDelta(content="hi"), LlmDelta(finish_reason="stop")]])
    rt = AgentRuntime(build_request())
    rt.llm = fake  # type: ignore[assignment]

    await collect(rt)
    assert sandbox_mod.SANDBOX_TOOL_NAME not in tool_names(fake)


def test_tool_hidden_without_api_key(monkeypatch):
    """开了开关但没有 Key → 不暴露。露出来只会每次都失败，是噪音。"""
    monkeypatch.setattr(runtime_module.settings, "e2b_enabled", True)
    monkeypatch.setattr(runtime_module.settings, "e2b_api_key", "")
    monkeypatch.setattr(runtime_module, "sandbox_is_available", lambda: True)

    rt = AgentRuntime(build_request())
    assert rt._sandbox_enabled() is False


def test_tool_hidden_when_sdk_missing(monkeypatch):
    """SDK 没装 → 不暴露，而不是露出来再报「未安装」。"""
    monkeypatch.setattr(runtime_module.settings, "e2b_enabled", True)
    monkeypatch.setattr(runtime_module.settings, "e2b_api_key", "e2b_test")
    monkeypatch.setattr(runtime_module, "sandbox_is_available", lambda: False)

    rt = AgentRuntime(build_request())
    assert rt._sandbox_enabled() is False


def test_tool_exposed_when_all_gates_pass(monkeypatch):
    """三重闸门全开 → 工具定义必须真的进到模型请求里。"""
    monkeypatch.setattr(runtime_module.settings, "e2b_enabled", True)
    monkeypatch.setattr(runtime_module.settings, "e2b_api_key", "e2b_test")
    monkeypatch.setattr(runtime_module, "sandbox_is_available", lambda: True)

    rt = AgentRuntime(build_request())
    definitions = rt._build_tool_definitions()

    names = [d["function"]["name"] for d in definitions]
    assert sandbox_mod.SANDBOX_TOOL_NAME in names
    target = next(d for d in definitions
                  if d["function"]["name"] == sandbox_mod.SANDBOX_TOOL_NAME)
    assert "code" in target["function"]["parameters"]["required"]


# ----------------------------------------------------------------------
# 执行链路：tool_call → tool_result
# ----------------------------------------------------------------------


@pytest.mark.asyncio
async def test_sandbox_call_produces_tool_events(monkeypatch):
    """调用沙箱工具时，SSE 事件流里必须出现 tool_call 与 tool_result。

    🔴 断言 status 而不是只断言「有事件」：
    工具失败也会产出 tool_result，只查事件存在等于没测。
    """
    monkeypatch.setattr(runtime_module.settings, "e2b_enabled", True)
    monkeypatch.setattr(runtime_module.settings, "e2b_api_key", "e2b_test")
    monkeypatch.setattr(runtime_module, "sandbox_is_available", lambda: True)

    async def fake_run(self: Any, code: str) -> Dict[str, Any]:
        return {"stdout": "5050\n", "durationMs": 12}

    monkeypatch.setattr(sandbox_mod.SandboxRunner, "run", fake_run)

    fake = FakeLlm(sandbox_call_rounds())
    rt = AgentRuntime(build_request())
    rt.llm = fake  # type: ignore[assignment]

    events = await collect(rt)

    calls = [e for e in events if e.type == SseEventType.TOOL_CALL]
    results = [e for e in events if e.type == SseEventType.TOOL_RESULT]

    assert len(calls) == 1
    assert calls[0].data["toolName"] == sandbox_mod.SANDBOX_TOOL_NAME
    assert calls[0].data["arguments"]["code"] == "print(sum(range(101)))"

    assert len(results) == 1
    assert results[0].data["status"] == "SUCCESS"
    assert "5050" in str(results[0].data["output"])


@pytest.mark.asyncio
async def test_sandbox_failure_does_not_break_turn(monkeypatch):
    """沙箱失败 → 整轮照常结束（有 done），失败以 tool_result 回灌。

    这是 tools.py 第一条硬约束：工具失败不中断整轮。
    """
    monkeypatch.setattr(runtime_module.settings, "e2b_enabled", True)
    monkeypatch.setattr(runtime_module.settings, "e2b_api_key", "e2b_test")
    monkeypatch.setattr(runtime_module, "sandbox_is_available", lambda: True)

    async def fake_run(self: Any, code: str) -> Dict[str, Any]:
        return {"error": "沙箱创建失败", "durationMs": 3}

    monkeypatch.setattr(sandbox_mod.SandboxRunner, "run", fake_run)

    fake = FakeLlm(sandbox_call_rounds())
    rt = AgentRuntime(build_request())
    rt.llm = fake  # type: ignore[assignment]

    events = await collect(rt)

    results = [e for e in events if e.type == SseEventType.TOOL_RESULT]
    assert results and results[0].data["status"] == "FAILED"
    # 对照断言：必须还有 done，不能因为工具失败就把整轮吞掉
    assert any(e.type == SseEventType.DONE for e in events)


@pytest.mark.asyncio
async def test_empty_code_marks_failed(monkeypatch):
    """模型传了空 code → FAILED 回灌，不是静默成功。"""
    monkeypatch.setattr(runtime_module.settings, "e2b_enabled", True)
    monkeypatch.setattr(runtime_module.settings, "e2b_api_key", "e2b_test")
    monkeypatch.setattr(runtime_module, "sandbox_is_available", lambda: True)

    rounds = [
        [
            # 🔴 tool_calls 用关键字传（LlmDelta 第一个位置参数是 content）
            LlmDelta(tool_calls=[_tool_call_delta(
                index=0, id="c1", name=sandbox_mod.SANDBOX_TOOL_NAME,
                arguments='{"code": "  "}')]),
            LlmDelta(finish_reason="tool_calls"),
        ],
        [LlmDelta(content="好"), LlmDelta(finish_reason="stop")],
    ]
    fake = FakeLlm(rounds)
    rt = AgentRuntime(build_request())
    rt.llm = fake  # type: ignore[assignment]

    events = await collect(rt)

    results = [e for e in events if e.type == SseEventType.TOOL_RESULT]
    assert results and results[0].data["status"] == "FAILED"

"""预检索（prefetchKnowledge）的单元测试。

为什么单独一个文件：这是唯一会**改变模型看到的上下文**的优化，
不测清楚就会静默改变 Agent 的回答行为 —— 出了问题是"答案变怪了"，
而不是报错，最难排查。

覆盖的判定点：
1. 开关关闭（默认）→ 一次检索都不发，模型看到的消息与改造前一致；
2. 开关开启 + 有命中 → 检索只发一次、结果进 system、reference 先于答案发出；
3. 开关开启 + 无命中 → 不注入任何 system 消息，不伪造内容；
4. 检索抛异常 → 整轮照常完成（降级），不把异常冒给用户；
5. 开关开启但 Agent 没绑知识库 → 不预检索（避免空跑）。

跑法（在 minicoze-ai 目录下）::

    python -m pytest tests/test_knowledge_prefetch.py -v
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
from app.client.llm import LlmDelta


class FakeLlm:
    """按脚本逐轮返回增量，并记录模型实际收到的 messages。"""

    def __init__(self, rounds: List[List[LlmDelta]]) -> None:
        self.rounds = rounds
        self.calls: List[Dict[str, Any]] = []

    async def stream_chat(self, **kwargs: Any):
        index = min(len(self.calls), len(self.rounds) - 1)
        self.calls.append(kwargs)
        for delta in self.rounds[index]:
            yield delta


def build_request(*, extra: Optional[Dict[str, Any]] = None,
                  user_text: str = "定制商品能退吗",
                  kb_ids: Optional[List[int]] = None) -> AgentRunRequest:
    merged_extra: Dict[str, Any] = dict(extra or {})
    if kb_ids is not None:
        merged_extra["kbIds"] = kb_ids
    payload: Dict[str, Any] = {
        "context": {
            "agentConfig": {
                "agentId": 1001,
                "modelName": "qwen-plus",
                "baseUrl": "https://example.invalid/v1",
                "apiKey": "sk-test-key",
                "systemPrompt": "你是助手。",
                "extra": merged_extra,
            },
            "messages": [{"role": "USER", "content": user_text}],
            "tools": [],
            "variables": {},
            "traceId": "b" * 32,
            "conversationId": 2001,
        },
        "toolCallLimit": 3,
        "timeoutSeconds": 30,
    }
    return AgentRunRequest.model_validate(payload)


def plain_rounds() -> List[List[LlmDelta]]:
    """模型只吐一句话就结束，不调工具。"""
    return [[LlmDelta(content="可以的。"), LlmDelta(finish_reason="stop")]]


async def collect(runtime: AgentRuntime) -> List[Any]:
    return [event async for event in runtime.run()]


@pytest.fixture()
def search_calls(monkeypatch: pytest.MonkeyPatch) -> List[Dict[str, Any]]:
    """把检索替换成计数桩，默认返回一条命中。"""
    calls: List[Dict[str, Any]] = []

    async def fake_search(**kwargs: Any) -> Dict[str, Any]:
        calls.append(kwargs)
        return {
            "available": True,
            "chunks": [
                {
                    "chunkId": 9001,
                    "documentName": "退换货政策",
                    "content": "定制类商品不支持无理由退货。",
                    "score": 0.93,
                }
            ],
        }

    monkeypatch.setattr(runtime_module.knowledge_service, "search_for_agent", fake_search)
    return calls


def system_messages(runtime: AgentRuntime, fake_llm: FakeLlm) -> List[str]:
    """取模型第一轮实际收到的 system 消息内容。"""
    sent = fake_llm.calls[0]["messages"]
    return [m["content"] for m in sent if m["role"] == "system"]


@pytest.mark.asyncio
async def test_prefetch_disabled_by_default_does_not_search(
    search_calls: List[Dict[str, Any]]
) -> None:
    """默认（未打开开关）必须一次检索都不发 —— 这是与改造前行为一致的判据。"""
    runtime = AgentRuntime(build_request(kb_ids=[7001]))
    fake = FakeLlm(plain_rounds())
    runtime.llm = fake  # type: ignore[assignment]

    await collect(runtime)

    assert search_calls == [], "默认关闭时不应发起任何预检索"


@pytest.mark.asyncio
async def test_prefetch_enabled_injects_hits_into_system(
    search_calls: List[Dict[str, Any]]
) -> None:
    """打开开关后：检索一次、命中内容进 system 且第一条仍是原 system prompt。"""
    runtime = AgentRuntime(
        build_request(extra={"prefetchKnowledge": True}, kb_ids=[7001])
    )
    fake = FakeLlm(plain_rounds())
    runtime.llm = fake  # type: ignore[assignment]

    await collect(runtime)

    assert len(search_calls) == 1, "预检索应当只发一次"
    systems = system_messages(runtime, fake)
    assert systems[0] == "你是助手。", "原 system prompt 必须仍在第一位，不能被顶掉"
    assert any("定制类商品不支持无理由退货" in text for text in systems), \
        "命中的切片内容必须进入上下文，否则模型看不到"


@pytest.mark.asyncio
async def test_prefetch_sends_reference_before_answer(
    search_calls: List[Dict[str, Any]]
) -> None:
    """reference 事件必须早于第一个 token，前端据此把引用挂在答案上方。"""
    runtime = AgentRuntime(
        build_request(extra={"prefetchKnowledge": True}, kb_ids=[7001])
    )
    fake = FakeLlm(plain_rounds())
    runtime.llm = fake  # type: ignore[assignment]

    events = await collect(runtime)
    types = [event.type for event in events]

    assert SseEventType.REFERENCE in types, "命中后必须发 reference 事件"
    assert types.index(SseEventType.REFERENCE) < types.index(SseEventType.TOKEN), \
        "reference 必须排在第一个 token 之前"


@pytest.mark.asyncio
async def test_prefetch_skips_when_no_hits(
    monkeypatch: pytest.MonkeyPatch
) -> None:
    """没命中时不注入任何预检索 system 消息，也不能编造内容。"""

    async def empty_search(**kwargs: Any) -> Dict[str, Any]:
        return {"available": True, "chunks": []}

    monkeypatch.setattr(
        runtime_module.knowledge_service, "search_for_agent", empty_search
    )
    runtime = AgentRuntime(
        build_request(extra={"prefetchKnowledge": True}, kb_ids=[7001])
    )
    fake = FakeLlm(plain_rounds())
    runtime.llm = fake  # type: ignore[assignment]

    events = await collect(runtime)

    systems = system_messages(runtime, fake)
    assert systems == ["你是助手。"], "没命中就不该多出 system 消息"
    assert all(event.type != SseEventType.REFERENCE for event in events)


@pytest.mark.asyncio
async def test_prefetch_failure_degrades_without_breaking_turn(
    monkeypatch: pytest.MonkeyPatch
) -> None:
    """检索抛异常时整轮仍要正常完成 —— 预检索是加速手段，不是依赖。"""

    async def boom(**kwargs: Any) -> Dict[str, Any]:
        raise RuntimeError("检索服务炸了")

    monkeypatch.setattr(runtime_module.knowledge_service, "search_for_agent", boom)
    runtime = AgentRuntime(
        build_request(extra={"prefetchKnowledge": True}, kb_ids=[7001])
    )
    fake = FakeLlm(plain_rounds())
    runtime.llm = fake  # type: ignore[assignment]

    events = await collect(runtime)
    types = [event.type for event in events]

    assert SseEventType.ERROR not in types, "预检索失败不应让整轮报错"
    assert SseEventType.DONE in types, "整轮必须正常收尾"
    assert any(event.type == SseEventType.TOKEN for event in events)


@pytest.mark.asyncio
async def test_prefetch_requires_knowledge_binding(
    search_calls: List[Dict[str, Any]]
) -> None:
    """开了开关但没绑知识库 → 不检索：没有库可查，空跑只会白等。"""
    runtime = AgentRuntime(build_request(extra={"prefetchKnowledge": True}))
    fake = FakeLlm(plain_rounds())
    runtime.llm = fake  # type: ignore[assignment]

    await collect(runtime)

    assert search_calls == [], "未绑定知识库时不应发起预检索"


@pytest.mark.asyncio
async def test_global_switch_enables_prefetch(
    search_calls: List[Dict[str, Any]], monkeypatch: pytest.MonkeyPatch
) -> None:
    """服务级总闸打开时，Agent 未显式配置也应预检索（便于全局试用）。"""
    monkeypatch.setattr(runtime_module.settings, "knowledge_prefetch_enabled", True)
    runtime = AgentRuntime(build_request(kb_ids=[7001]))
    fake = FakeLlm(plain_rounds())
    runtime.llm = fake  # type: ignore[assignment]

    await collect(runtime)

    assert len(search_calls) == 1, "全局开关打开后应当预检索一次"


@pytest.mark.asyncio
async def test_agent_level_false_overrides_global_switch(
    search_calls: List[Dict[str, Any]], monkeypatch: pytest.MonkeyPatch
) -> None:
    """Agent 显式关闭必须能压掉全局开关 —— 单 Agent 回退的逃生门。"""
    monkeypatch.setattr(runtime_module.settings, "knowledge_prefetch_enabled", True)
    runtime = AgentRuntime(
        build_request(extra={"prefetchKnowledge": False}, kb_ids=[7001])
    )
    fake = FakeLlm(plain_rounds())
    runtime.llm = fake  # type: ignore[assignment]

    await collect(runtime)

    assert search_calls == [], "Agent 显式关闭时，即使全局打开也不应预检索"


@pytest.mark.asyncio
async def test_prefetch_respects_top_k_limit(
    search_calls: List[Dict[str, Any]]
) -> None:
    """预检索必须传 top_k：不限制会把整段文档塞进 prompt，反而更慢。"""
    runtime = AgentRuntime(
        build_request(extra={"prefetchKnowledge": True}, kb_ids=[7001])
    )
    fake = FakeLlm(plain_rounds())
    runtime.llm = fake  # type: ignore[assignment]

    await collect(runtime)

    assert search_calls[0]["top_k"] == runtime_module.settings.knowledge_prefetch_top_k
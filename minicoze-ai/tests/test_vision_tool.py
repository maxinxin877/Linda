"""视觉即工具的接线。

钉三件事：
1. 工具名注册在正确的常量上，且和 Java 注入的名字一致
2. messageId 必须来自服务端上下文，不能由模型通过 args 指定
3. 「视觉不可用」要当成功结果回给模型，而不是抛成工具失败
"""

from __future__ import annotations

from typing import Any, Dict

import pytest

from app.agent import tools as tools_module
from app.agent.events import RuntimeEvent
from app.agent.schema import AgentConfig, AgentRuntimeContext, AgentTool, SseEventType
from app.agent.tools import VISION_TOOL_NAME, ToolExecutor
from app.core.turn import reset_user_message_id, set_user_message_id


def _executor() -> ToolExecutor:
    """构造执行器。字段全部可空，这里只满足构造签名即可 ——
    视觉分支不读 config / context / agent_id，只用服务端上下文的 messageId。"""
    return ToolExecutor(
        config=AgentConfig(),
        context=AgentRuntimeContext(),
        agent_id=None,
    )


class _Call:
    """最小 ToolCallDelta 替身。"""

    def __init__(self, name: str, arguments: Dict[str, Any]):
        self.name = name
        self._arguments = arguments

    def parsed_arguments(self) -> Dict[str, Any]:
        return self._arguments


async def _collect(executor: ToolExecutor, call, specs=None):
    events = []
    async for event in executor.execute(call, specs or {}, "call_1"):
        events.append(event)
    return events


def test_vision_tool_name_matches_java_contract():
    """名字必须与 Java 注入的一致：两边写错一个字符，模型调的就是一个没人认的工具。"""
    assert VISION_TOOL_NAME == "vision__describe_image"
    # 与既有工具保持同一种形态：plugin__tool，且两层都不含 __ 之外的拼接歧义
    assert VISION_TOOL_NAME.count("__") == 1


async def test_vision_tool_without_context_raises(monkeypatch):
    """没有 messageId 上下文时必须失败并回灌，而不是静默查一个空 message。"""
    executor = _executor()
    events = await _collect(executor, _Call(VISION_TOOL_NAME, {"question": "第三行是什么"}))

    assert events[0].type == SseEventType.TOOL_CALL
    result = events[-1]
    assert result.type == SseEventType.TOOL_RESULT
    assert result.data["status"] == "FAILED"
    assert "上下文" in str(result.data.get("error"))


async def test_vision_tool_rejects_empty_question(monkeypatch):
    """question 为空要报错：没有具体问题就调视觉，等于又退化成通用转述。"""
    token = set_user_message_id(11)
    try:
        executor = _executor()
        events = await _collect(executor, _Call(VISION_TOOL_NAME, {"question": "   "}))
        result = events[-1]
        assert result.data["status"] == "FAILED"
        assert "question" in str(result.data.get("error"))
    finally:
        reset_user_message_id(token)


async def test_vision_unavailable_is_a_result_not_a_failure(monkeypatch):
    """Agent 没配视觉模型时：应返回结构化结果让模型自己解释，而不是记成工具失败。"""

    async def fake_describe(**kwargs):
        assert kwargs["message_id"] == 11
        assert kwargs["question"] == "第三行是什么"
        return {"available": False, "text": None, "reason": "当前 Agent 未配置视觉模型"}

    monkeypatch.setattr(tools_module, "describe_image", fake_describe)

    token = set_user_message_id(11)
    try:
        executor = _executor()
        events = await _collect(executor, _Call(VISION_TOOL_NAME, {"question": "第三行是什么"}))
        result = events[-1]
        assert result.data["status"] != "FAILED", "不可用被误记为工具失败，模型会反复重试"
        assert result.data["output"]["available"] is False
        assert "未配置视觉模型" in result.data["output"]["reason"]
    finally:
        reset_user_message_id(token)


async def test_vision_success_passes_question_and_index(monkeypatch):
    captured = {}

    async def fake_describe(**kwargs):
        captured.update(kwargs)
        return {"available": True, "text": "第三行是 30000", "reason": None}

    monkeypatch.setattr(tools_module, "describe_image", fake_describe)

    token = set_user_message_id(11)
    try:
        executor = _executor()
        events = await _collect(executor, _Call(
            VISION_TOOL_NAME, {"question": "第三行是什么", "image_index": 2}))
        result = events[-1]
        assert result.data["output"]["answer"] == "第三行是 30000"
        assert captured["image_index"] == 2
        assert captured["message_id"] == 11
    finally:
        reset_user_message_id(token)


def test_message_id_cannot_come_from_args(monkeypatch):
    """即使模型在 args 里塞 messageId，也不能影响实际查询的那一条。

    这是安全边界：args 是模型可控的，允许它指定 messageId 就等于允许它
    指向别人的消息去读图。

    用正则而不是字符串匹配：此前写成 ``'arguments.get("messageId")' not in src``，
    有人把引号改成单引号就能绕过 —— 反向验证时实测漏网，属于典型的假绿。
    """
    import inspect
    import re

    src = inspect.getsource(tools_module.ToolExecutor._run_vision_tool)

    assert "current_user_message_id()" in src, "工具没有从服务端上下文取 messageId"
    # 单双引号、message_id / messageId 两种写法都要拦住
    forbidden = re.search(r"arguments\s*\.\s*get\(\s*['\"]message_?id['\"]",
                          src, re.IGNORECASE)
    assert forbidden is None, f"messageId 可以从 args 覆盖，存在越权读图风险：{forbidden.group(0)}"
"""拆分后的工具执行器与消息回灌的单元测试。

背景：``runtime.py`` 从 934 行拆成 runtime(673) + tools(222) + messages(79) + events(20)。
拆分本身不该改变行为，所以原有测试（``test_agent_runtime.py`` 等）仍然守整体行为；
本文件补的是**新模块自身的契约** —— 它们现在能被单独构造，不必先造一个完整的
AgentRuntime（含 LLM 客户端、计时器、计数器等无关状态）。

为什么值得单独测：这些逻辑过去只能通过「跑一整轮 ReAct」间接覆盖，
失败时报错位置离真正的缺陷很远（表现为「没有 done 事件」而不是「参数传错」）。
"""

from __future__ import annotations

import json

import pytest

from app.agent.messages import (
    assistant_tool_call_message,
    merge_tool_calls,
    tool_result_message,
)
from app.client.llm import ToolCallDelta


def _call(index: int, *, id: str = "", name: str = "", arguments: str = "") -> ToolCallDelta:
    return ToolCallDelta(id=id, name=name, arguments=arguments, index=index)


# ---------------- merge_tool_calls ----------------


def test_merge_fragments_by_index():
    """流式下同一次调用的分片必须按 index 归并，不能按到达顺序拼。"""
    first = [_call(0, id="c0", name="math__", arguments='{"ex')]
    second = [_call(0, name="calculator", arguments='p":"1+1"}')]

    merged = merge_tool_calls(first, second)

    assert len(merged) == 1
    assert merged[0].id == "c0"
    # name 与 arguments 都是逐帧拼接的
    assert merged[0].name == "math__calculator"
    assert merged[0].arguments == '{"exp":"1+1"}'


def test_merge_two_calls_keeps_order():
    """两个并行工具调用按 index 排序返回，不因到达顺序错乱。"""
    first = [_call(1, id="c1", name="b"), _call(0, id="c0", name="a")]
    merged = merge_tool_calls(first, [])

    assert [c.index for c in merged] == [0, 1]
    assert [c.name for c in merged] == ["a", "b"]


def test_merge_id_does_not_duplicate():
    """id 重复到达时不能被拼接成 'c0c0'。

    🔴 两帧**都带 id** 才测得出：若第二帧 id 为空，``if call.id:`` 直接跳过，
    走不到拼接分支，测试会假绿（2026-11-12 实测：把赋值改成 ``+=`` 仍然 11 passed）。
    """
    first = [_call(0, id="c0", name="x")]
    second = [_call(0, id="c0", name="y")]

    merged = merge_tool_calls(first, second)

    assert merged[0].id == "c0", f"id 被重复拼接: {merged[0].id!r}"


# ---------------- assistant_tool_call_message ----------------


def test_assistant_message_uses_empty_object_for_missing_arguments():
    """arguments 缺省时必须给 {}，不是空串 —— 部分端点会拒绝空串。"""
    msg = assistant_tool_call_message([_call(0, id="c0", name="t")], "")

    assert msg["role"] == "assistant"
    assert msg["content"] is None, "空正文应为 None 而不是空串"
    assert msg["tool_calls"][0]["function"]["arguments"] == "{}"


def test_assistant_message_generates_id_when_absent():
    """没有 id 时用 call_{index} 兜底：tool_call_id 不能为 None。"""
    msg = assistant_tool_call_message([_call(3, name="t")], "正文")

    assert msg["tool_calls"][0]["id"] == "call_3"


# ---------------- tool_result_message ----------------


def test_tool_result_content_is_always_string():
    """content 必须是字符串：给 dict 会被 OpenAI 兼容接口拒绝。"""
    for output in ({"a": 1}, [1, 2], "纯文本", 42):
        msg = tool_result_message(_call(0, id="c0", name="t"), output)
        assert isinstance(msg["content"], str), f"output={output!r} 的 content 不是字符串"


def test_tool_result_none_becomes_explicit_failure():
    """output=None 表示工具失败，必须回灌明确说明。

    回灌空串会让模型以为「工具成功但没内容」，从而编造答案。
    """
    msg = tool_result_message(_call(0, id="c0", name="t"), None)

    assert msg["content"] != ""
    payload = json.loads(msg["content"])
    assert "error" in payload


def test_tool_result_passes_string_through_verbatim():
    """字符串结果原样透传，不做 JSON 二次编码（否则模型看到带引号的文本）。"""
    msg = tool_result_message(_call(0, id="c0", name="t"), "135")

    assert msg["content"] == "135"


def test_tool_result_dict_is_serialized():
    msg = tool_result_message(_call(0, id="c0", name="t"), {"temp": 20})

    assert json.loads(msg["content"]) == {"temp": 20}


# ---------------- ToolExecutor 构造 ----------------


def test_tool_executor_does_not_require_full_runtime():
    """工具执行器只依赖 config/context/agent_id 三项，可独立构造。

    这是拆分的核心收益：过去测工具参数传递必须先造完整 AgentRuntime。
    """
    from app.agent.schema import AgentConfig, AgentRuntimeContext
    from app.agent.tools import ToolExecutor

    executor = ToolExecutor(
        config=AgentConfig(agent_id=1001),
        context=AgentRuntimeContext(),
        agent_id=1001,
    )

    assert executor.agent_id == 1001


def test_tool_executor_is_stateless():
    """🔴 执行器必须无状态 —— 这是工具并行执行的前提。

    此前有 reference_count / tool_failed 两个实例属性，在串行下没问题，
    但并行时两个协程会互相覆盖（A 失败置 True，B 开始执行又置 False，
    失败就丢了）。结果改为随 TOOL_RESULT 事件产出，实例不再持有可变状态。

    这条用例守的就是「不许把结果塞回实例属性」。
    """
    from app.agent.schema import AgentConfig, AgentRuntimeContext
    from app.agent.tools import ToolExecutor

    executor = ToolExecutor(
        config=AgentConfig(agent_id=1001),
        context=AgentRuntimeContext(),
        agent_id=1001,
    )

    mutable = {k: v for k, v in vars(executor).items() if not k.startswith("__")}
    # 只允许构造时注入的三个只读依赖
    assert set(mutable.keys()) == {"config", "context", "agent_id"}, (
        f"执行器上出现了意料外的状态: {set(mutable.keys())}。"
        "并行执行时这些状态会互相覆盖，请改为随事件产出。"
    )


def test_tool_executor_ref_id_missing_raises_with_actionable_message():
    """缺 refId 必须报错且提示 Java 侧要带 id —— 静默发工具名当 id 会查错对象。"""
    from app.agent.schema import AgentConfig, AgentRuntimeContext, AgentTool
    from app.agent.tools import ToolExecutor

    executor = ToolExecutor(
        config=AgentConfig(agent_id=1001),
        context=AgentRuntimeContext(),
        agent_id=1001,
    )
    spec = AgentTool(name="plugin__demo__demo", description="d", parameters={})

    with pytest.raises(ValueError) as exc:
        executor._ref_id_of("plugin__demo__demo", {"plugin__demo__demo": spec}, what="插件")

    assert "refId" in str(exc.value)
    assert "插件 id" in str(exc.value)

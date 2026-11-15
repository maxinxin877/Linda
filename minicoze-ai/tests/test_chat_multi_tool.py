"""工作流 LLM 节点多工具调用的回归测试。

背景：``/ai/chat`` 原实现只处理 model 返回的 ``tool_calls[0]``：

    tool_call = response_message.tool_calls[0]
    messages.append(response_message)          # 带着全部 tool_calls
    messages.append({... 只回一个 tool ...})

OpenAI 协议要求 assistant 消息里的**每一个** ``tool_call_id`` 后面都必须跟一条
对应的 tool 消息。模型一旦返回 2 个 tool_calls（实测 deepseek-flash 会同时
发起多个检索），下一次请求直接 400：

    An assistant message with 'tool_calls' must be followed by tool messages
    responding to each 'tool_call_id'

用户看到的是工作流「运行失败：500 Internal Server Error」。

本测试用假模型把「多工具」「工具不存在」「重复调用」三种情形钉住，
防止再次退化。
"""

from __future__ import annotations

import json
import os
import sys
from types import SimpleNamespace

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from app.routes import chat_routes


def _tool_call(call_id: str, name: str, arguments: str = "{}"):
    """构造一个与 OpenAI SDK 结构一致的 tool_call。"""
    return SimpleNamespace(
        id=call_id,
        function=SimpleNamespace(name=name, arguments=arguments),
    )


def _assistant(tool_calls=None, content=None):
    """构造一个与 OpenAI SDK 响应结构一致的 ChatCompletion：

    真实返回是 ``response.choices[0].message``，
    所以这里要包一层 choices 数组，否则桩和真实结构不一致，
    测试通过也不代表代码能跑。
    """
    return SimpleNamespace(
        choices=[
            SimpleNamespace(
                message=SimpleNamespace(content=content, tool_calls=tool_calls)
            )
        ]
    )


class _FakeCompletions:
    """按脚本依次返回预设的响应，并记录每次请求的 messages。"""

    def __init__(self, scripted: list):
        self._scripted = list(scripted)
        self.calls: list[dict] = []

    def create(self, **kwargs):
        self.calls.append(kwargs)
        if not self._scripted:
            raise AssertionError("模型被调用的次数超出预期")
        return self._scripted.pop(0)


class _FakeClient:
    def __init__(self, scripted: list):
        self.chat = SimpleNamespace(completions=_FakeCompletions(scripted))


@pytest.fixture
def registered_tools(monkeypatch):
    """注册两个可控工具，避免依赖真实工具实现。"""
    calls: list[str] = []

    class _Tool:
        def __init__(self, name):
            self._name = name

        def to_openai_schema(self):
            # 路由开头会把所有工具转成 OpenAI schema，桩必须实现这个入口，
            # 否则走到真实代码就 AttributeError
            return {
                "type": "function",
                "function": {"name": self._name, "parameters": {"type": "object"}},
            }

        def invoke(self, args):
            calls.append(self._name)
            return {"ok": self._name, "args": args}

    monkeypatch.setitem(chat_routes.AVAILABLE_TOOLS, "test__alpha", _Tool("alpha"))
    monkeypatch.setitem(chat_routes.AVAILABLE_TOOLS, "test__beta", _Tool("beta"))
    return calls


def _patch_client(monkeypatch, scripted: list) -> _FakeClient:
    client = _FakeClient(scripted)
    monkeypatch.setattr(chat_routes, "_build_client", lambda request: client)
    return client


def _request(enable_tools: bool = True) -> "chat_routes.ChatRequest":
    """默认开启工具：本文件全部用例都在测工具回填逻辑。

    ``/ai/chat`` 现在默认不注入工具（工作流 LLM 节点是纯补全场景），
    所以测工具链路的用例必须显式打开开关。
    """
    return chat_routes.ChatRequest(message="你好", model="fake-model", enable_tools=enable_tools)


def _tool_message_ids(messages: list) -> list[str]:
    """从请求 messages 里取出所有 tool 消息的 tool_call_id。

    messages 里既有 dict（我们自己构造的 tool / system / user 消息），
    也有模型返回的 SimpleNamespace（assistant 消息），所以不能直接 .get()。
    """
    ids: list[str] = []
    for m in messages:
        role = m.get("role") if isinstance(m, dict) else getattr(m, "role", None)
        if role == "tool" and isinstance(m, dict):
            ids.append(m.get("tool_call_id"))
    return ids


def _tool_messages(messages: list) -> list[dict]:
    return [m for m in messages if isinstance(m, dict) and m.get("role") == "tool"]


class TestMultipleToolCalls:
    """一个 assistant 消息带多个 tool_calls 时必须逐个回填。"""

    def test_two_tool_calls_both_get_tool_messages(self, monkeypatch, registered_tools):
        """核心回归：2 个 tool_calls 必须产生 2 条 tool 消息。"""
        client = _patch_client(monkeypatch, [
            _assistant(tool_calls=[
                _tool_call("call_1", "test__alpha", '{"q": 1}'),
                _tool_call("call_2", "test__beta", '{"q": 2}'),
            ]),
            _assistant(content="两个工具都调完了"),
        ])

        result = chat_routes.chat_with_tools(_request())

        assert result.reply == "两个工具都调完了"
        assert result.tool_used == "test__alpha,test__beta"
        # 两个工具都真的执行了
        assert registered_tools == ["alpha", "beta"]

        # 第二次请求里，assistant 的每个 tool_call_id 都应有对应的 tool 消息
        second_messages = client.chat.completions.calls[1]["messages"]
        assert _tool_message_ids(second_messages) == ["call_1", "call_2"], (
            "每个 tool_call_id 必须有一条 tool 消息，否则 OpenAI 直接 400")

    def test_unknown_tool_still_gets_tool_message(self, monkeypatch, registered_tools):
        """工具找不到也要回一条 tool 消息，否则同样触发 400。"""
        client = _patch_client(monkeypatch, [
            _assistant(tool_calls=[
                _tool_call("call_1", "test__alpha"),
                _tool_call("call_2", "不存在的工具"),
            ]),
            _assistant(content="抱歉，有个工具没找到"),
        ])

        result = chat_routes.chat_with_tools(_request())

        assert result.reply == "抱歉，有个工具没找到"
        second_messages = client.chat.completions.calls[1]["messages"]
        tool_msgs = _tool_messages(second_messages)
        assert len(tool_msgs) == 2
        # 找不到的那条要把错误回给模型，而不是留空
        assert "未找到工具" in tool_msgs[1]["content"]

    def test_bad_json_arguments_do_not_crash(self, monkeypatch, registered_tools):
        """参数不是合法 JSON 时回错误，不让整轮崩掉。"""
        _patch_client(monkeypatch, [
            _assistant(tool_calls=[_tool_call("call_1", "test__alpha", "not-json")]),
            _assistant(content="参数有误，我换个方式回答"),
        ])

        result = chat_routes.chat_with_tools(_request())
        assert result.reply == "参数有误，我换个方式回答"
        # 工具没有被真的调用
        assert registered_tools == []

    def test_tool_exception_becomes_error_result(self, monkeypatch):
        """工具自己抛异常时转成错误结果，不中断对话。"""
        class _Boom:
            def to_openai_schema(self):
                return {
                    "type": "function",
                    "function": {"name": "test__boom", "parameters": {"type": "object"}},
                }

            def invoke(self, args):
                raise RuntimeError("boom")

        monkeypatch.setitem(chat_routes.AVAILABLE_TOOLS, "test__boom", _Boom())
        client = _patch_client(monkeypatch, [
            _assistant(tool_calls=[_tool_call("call_1", "test__boom")]),
            _assistant(content="工具挂了，但对话还在"),
        ])

        result = chat_routes.chat_with_tools(_request())
        assert result.reply == "工具挂了，但对话还在"
        second_messages = client.chat.completions.calls[1]["messages"]
        tool_msg = _tool_messages(second_messages)[0]
        assert "工具执行失败" in tool_msg["content"]


class TestMultiRoundTools:
    """多轮工具调用。"""

    def test_two_rounds_then_answer(self, monkeypatch, registered_tools):
        """模型连续两轮各调一个工具，第三轮给答案。"""
        _patch_client(monkeypatch, [
            _assistant(tool_calls=[_tool_call("c1", "test__alpha")]),
            _assistant(tool_calls=[_tool_call("c2", "test__beta")]),
            _assistant(content="查完了"),
        ])

        result = chat_routes.chat_with_tools(_request())

        assert result.reply == "查完了"
        assert registered_tools == ["alpha", "beta"]
        assert result.tool_used == "test__alpha,test__beta"

    def test_round_cap_forces_final_answer(self, monkeypatch, registered_tools):
        """无限调用工具时，达到上限后强制收尾，不能死循环。"""
        # 每一轮都要求调工具，永远不给答案
        endless = [
            _assistant(tool_calls=[_tool_call(f"c{i}", "test__alpha")])
            for i in range(chat_routes.MAX_TOOL_ROUNDS)
        ]
        # 第 MAX_TOOL_ROUNDS+1 次调用是强制收尾那次（tool_choice="none"）
        endless.append(_assistant(content="被迫收尾的答案"))
        client = _patch_client(monkeypatch, endless)

        result = chat_routes.chat_with_tools(_request())

        assert result.reply == "被迫收尾的答案"
        # 模型调用次数 = 轮数上限 + 1 次收尾，不能更多（否则就是死循环）
        assert len(client.chat.completions.calls) == chat_routes.MAX_TOOL_ROUNDS + 1
        # 收尾那次请求必须禁用工具，否则模型可能继续要求调用
        assert client.chat.completions.calls[-1]["tool_choice"] == "none"


class TestNoTools:
    """不调工具的普通对话不受影响。"""

    def test_direct_answer(self, monkeypatch):
        _patch_client(monkeypatch, [_assistant(content="直接回答")])

        result = chat_routes.chat_with_tools(_request())

        assert result.reply == "直接回答"
        assert result.tool_used is None

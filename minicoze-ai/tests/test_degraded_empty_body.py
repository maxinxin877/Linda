"""触顶降级轮必须真的产出正文。

背景（2026-11-13 实测）：某 Agent 的 toolCallLimit=3，模型在降级轮（tools 已被禁用）
不返回结构化 tool_calls，而是把「我还想调 web_search」当成普通文本吐出来：

    <｜｜DSML｜｜ calls>
    <｜｜DSML｜｜ invoke name="search__search__web_search">
    ...
    </｜｜DSML｜｜ calls>

text_guard 会把这段标记整块丢掉（这是对的），但丢完之后 assistant_text 是空的 ——
用户看到的是一个**完全空白的气泡**，只有底部一行「工具调用已达上限」。

也就是说：text_guard 解决了「乱码」，但没解决「没有内容」。

本文件守的就是后者：降级轮拿到空正文时必须补一次「用已有信息作答」的机会，
而不是把一个空气泡丢给用户。
"""

from __future__ import annotations

import pytest

from app.agent.runtime import AgentRuntime
from app.agent.schema import AgentRunRequest, SseEventType
from app.client.llm import LlmDelta, ToolCallDelta

#: 实测的漏网形态：模型把调用意图当正文吐出（外层是 calls，非 tool_calls）
MARKUP_ONLY = (
    "<｜｜DSML｜｜ calls>\n"
    '<｜｜DSML｜｜ invoke name="search__search__web_search">\n'
    '<｜｜DSML｜｜ parameter name="query" string="true">英伟达 算力</｜｜DSML｜｜ parameter>\n'
    "</｜｜DSML｜｜ invoke>\n"
    "</｜｜DSML｜｜ calls>\n"
)


class RecordingLlm:
    """记录每次调用的参数，并按 rounds 依次产出 delta。"""

    def __init__(self, rounds):
        self.rounds = rounds
        self.calls = []

    async def stream_chat(self, **kwargs):
        index = min(len(self.calls), len(self.rounds) - 1)
        self.calls.append({
            "max_tokens": kwargs.get("max_tokens"),
            "tools": kwargs.get("tools"),
            "messages": kwargs.get("messages"),
        })
        for delta in self.rounds[index]:
            yield delta


def build_request(tool_call_limit: int = 1) -> AgentRunRequest:
    return AgentRunRequest.model_validate({
        "context": {
            "agentConfig": {
                "agentId": 1001, "modelName": "m", "baseUrl": "https://x.invalid/v1",
                "apiKey": "sk", "systemPrompt": "", "extra": {},
                "maxTokens": 8192,
            },
            "messages": [{"role": "USER", "content": "帮我查一下最近的 AI 新闻"}],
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


def _install_ok_plugin(monkeypatch):
    """让工具调用走成功桩，避免依赖真实插件服务。"""
    from app.client import tool as tool_module

    class _Ok:
        def __init__(self, **kwargs):
            pass

        async def invoke(self, **kwargs):
            return {"success": True, "data": {}, "error": None}

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", _Ok)


async def _run(rt):
    """跑完 runtime，返回 (正文, 全部事件)。"""
    text_parts = []
    events = []
    async for event in rt.run():
        events.append(event)
        if event.type == SseEventType.TOKEN and not event.data.get("reasoning"):
            text_parts.append(event.data.get("text", ""))
    return "".join(text_parts), events


@pytest.mark.asyncio
async def test_degraded_round_retries_when_body_is_empty(monkeypatch):
    """降级轮只吐标记、正文为空时，必须补一次调用并产出真实回答。

    这是本文件的核心用例：不补的话用户拿到的是空气泡。
    """
    _install_ok_plugin(monkeypatch)

    llm = RecordingLlm([
        # 第 1 轮：正常调工具
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c0", name="p__t__t", arguments="{}", index=0)],
            finish_reason="tool_calls")],
        # 第 2 轮：降级轮，只吐标记，没有正文
        [LlmDelta(content=MARKUP_ONLY, finish_reason="stop")],
        # 第 3 轮：补调用的那次，必须产出正文
        [LlmDelta(content="根据已检索到的信息，近期 AI 领域的重点是……", finish_reason="stop")],
    ])
    rt = AgentRuntime(build_request(tool_call_limit=1))
    rt.llm = llm

    text, events = await _run(rt)

    assert text.strip(), "降级轮正文为空时必须补一次作答，否则用户看到空气泡"
    assert "近期 AI 领域的重点" in text, f"补调用应产出真实回答，实际={text!r}"
    assert len(llm.calls) == 3, f"应有 3 次调用（含 1 次补偿），实际 {len(llm.calls)}"
    # 补调用依然不能带工具：否则等于绕过轮数上限
    assert llm.calls[2]["tools"] is None

    done = [e for e in events if e.type == SseEventType.DONE]
    assert done, "必须发 done 帧"
    assert done[0].data.get("finishReason") == "tool_limit", (
        "补偿轮仍是因触顶而收尾，finishReason 不能被改写成 stop"
    )


@pytest.mark.asyncio
async def test_degraded_round_with_real_content_does_not_retry(monkeypatch):
    """对照组：降级轮本来就有正文时，不能多调一次（否则平白多花钱）。"""
    _install_ok_plugin(monkeypatch)

    llm = RecordingLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c0", name="p__t__t", arguments="{}", index=0)],
            finish_reason="tool_calls")],
        [LlmDelta(content="正常的一段回答，没有触发标记过滤。", finish_reason="stop")],
    ])
    rt = AgentRuntime(build_request(tool_call_limit=1))
    rt.llm = llm

    text, _ = await _run(rt)

    assert "正常的一段回答" in text
    assert len(llm.calls) == 2, (
        f"正文非空时不该补偿调用，实际调用了 {len(llm.calls)} 次"
    )


@pytest.mark.asyncio
async def test_compensation_only_happens_once(monkeypatch):
    """补偿只有一次机会：连续两轮空正文也不能无限重试。"""
    _install_ok_plugin(monkeypatch)

    llm = RecordingLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c0", name="p__t__t", arguments="{}", index=0)],
            finish_reason="tool_calls")],
        [LlmDelta(content=MARKUP_ONLY, finish_reason="stop")],
        # 补偿轮又是空正文（只有空白）
        [LlmDelta(content="   ", finish_reason="stop")],
    ])
    rt = AgentRuntime(build_request(tool_call_limit=1))
    rt.llm = llm

    await _run(rt)

    assert len(llm.calls) == 3, (
        f"补偿最多一次，不应继续重试；实际调用 {len(llm.calls)} 次"
    )


@pytest.mark.asyncio
async def test_empty_body_flag_still_reports(monkeypatch):
    """补偿后仍拿不到正文时，done 帧的 emptyBody 必须为 true。

    前端据此提示「模型未返回任何内容」，而不是给用户一个没有任何解释的空白。
    """
    _install_ok_plugin(monkeypatch)

    llm = RecordingLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="c0", name="p__t__t", arguments="{}", index=0)],
            finish_reason="tool_calls")],
        [LlmDelta(content=MARKUP_ONLY, finish_reason="stop")],
        [LlmDelta(content="", finish_reason="stop")],
    ])
    rt = AgentRuntime(build_request(tool_call_limit=1))
    rt.llm = llm

    _, events = await _run(rt)

    done = [e for e in events if e.type == SseEventType.DONE]
    assert done, "必须发 done 帧"
    assert done[0].data.get("emptyBody") is True, (
        "补偿后仍无正文，必须标 emptyBody，前端才能给出可理解的提示"
    )

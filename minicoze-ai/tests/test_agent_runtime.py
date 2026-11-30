"""核心编排的端到端测试（不打真实大模型）。

跑法（在 ``minicoze-ai`` 目录下）::

    python -m pytest tests/ -v

⚠️ **不连百炼**：用假客户端顶替 :class:`app.client.llm.LlmClient`，
这样测试不花钱、不依赖网络、结果确定。
被测的逻辑（消息组装、变量替换、工具归并、回灌、降级、done 统计）都在本地。

覆盖的场景：
1. 纯对话：只有 token + done
2. 变量替换与角色名归一
3. 工具调用：tool_call / tool_result / reference 事件 + 回灌
4. 工具失败：不中断整轮，错误回灌给模型
5. 工具轮数触顶：降级为直接回答（degraded=True）
6. 未知工具：报错但不崩
7. done 载荷字段名与 Java 侧 AgentRunSummary 对齐
"""

from __future__ import annotations

import json
import os
import sys
from typing import Any, Dict, List, Optional

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from app.agent import runtime as runtime_module
from app.agent.runtime import KNOWLEDGE_TOOL_NAME, AgentRuntime
from app.agent.schema import AgentRunRequest, SseEventType
from app.client.llm import LlmDelta, ToolCallDelta


class FakeLlm:
    """假的 LLM 客户端：按预设脚本逐轮返回。

    ``rounds`` 是「每一轮返回什么」的列表：每项是若干 :class:`LlmDelta`。
    轮次用完就重复最后一轮。
    """

    def __init__(self, rounds: List[List[LlmDelta]]) -> None:
        self.rounds = rounds
        self.calls: List[Dict[str, Any]] = []

    async def stream_chat(self, **kwargs: Any):
        index = min(len(self.calls), len(self.rounds) - 1)
        self.calls.append(kwargs)
        for delta in self.rounds[index]:
            yield delta


def build_request(**overrides: Any) -> AgentRunRequest:
    """构造一个最小可用的请求体。"""
    payload: Dict[str, Any] = {
        "context": {
            "agentConfig": {
                "agentId": 1001,
                "versionId": 7,
                "modelId": 3,
                "modelName": "qwen-plus",
                "baseUrl": "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "apiKey": "sk-test-key",
                "systemPrompt": "你是助手。当前时间 {{now}}",
                "temperature": 0.7,
                "maxTokens": 1024,
                "extra": {},
            },
            "messages": [{"role": "USER", "content": "你好"}],
            "tools": [],
            "variables": {"now": "2026-10-20 17:00:00"},
            "traceId": "a" * 32,
        },
        "toolCallLimit": 3,
        "timeoutSeconds": 30,
    }
    payload.update(overrides)
    return AgentRunRequest.model_validate(payload)


def build_request_with_tools(tools: List[Dict[str, Any]],
                              *, extra: Optional[Dict[str, Any]] = None,
                              tool_call_limit: Optional[int] = None,
                              user_message_id: Optional[int] = None) -> AgentRunRequest:
    """构造带工具的请求体。

    🔴 **必须走 ``model_validate``**：直接给已校验的模型赋 dict 列表会绕过
    pydantic 转换，``context.tools`` 里就变成裸 dict 而非 :class:`AgentTool`，
    运行时会 AttributeError。生产链路也是先 validate 再进 runtime。
    """
    payload: Dict[str, Any] = {
        "context": {
            "agentConfig": {
                "agentId": 1001,
                "versionId": 7,
                "modelId": 3,
                "modelName": "qwen-plus",
                "baseUrl": "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "apiKey": "sk-test-key",
                "systemPrompt": "你是助手。当前时间 {{now}}",
                "temperature": 0.7,
                "maxTokens": 1024,
                "extra": extra or {},
            },
            "messages": [{"role": "USER", "content": "你好"}],
            "tools": tools,
            "variables": {"now": "2026-10-20 17:00:00"},
            "traceId": "a" * 32,
            # Java 下发的本轮 user 消息 id；None 表示未下发（容错）
            "userMessageId": user_message_id,
        },
        "toolCallLimit": tool_call_limit if tool_call_limit is not None else 3,
        "timeoutSeconds": 30,
    }
    return AgentRunRequest.model_validate(payload)


async def collect(request: AgentRunRequest, llm: FakeLlm) -> List[Dict[str, Any]]:
    """跑一次并收集事件。"""
    runtime = AgentRuntime(request)
    runtime.llm = llm
    events: List[Dict[str, Any]] = []
    async for event in runtime.run():
        events.append({"type": event.type, "data": event.data})
    return events


@pytest.fixture(autouse=True)
def _patch_knowledge(monkeypatch):
    """把知识库检索替换成可控的假实现，避免测试打 Java。

    🔴 ``conversation_id`` 必须显式声明（哪怕不用）：runtime 会透传它，
    少一个参数就是 TypeError —— 而 TypeError 会被 runtime 的
    「工具失败不中断」兜住，表现为「检索静默失败」而非报错，极难定位。
    """
    calls: List[Dict[str, Any]] = []

    async def fake_search(*, query, agent_id=None, kb_ids=None, top_k=None,
                          conversation_id=None):
        calls.append({
            "query": query,
            "agent_id": agent_id,
            "top_k": top_k,
            # 🔴 断言用：验证会话 ID 真的透传下去了（RAG 文档 §2.12 对账通道）
            "conversation_id": conversation_id,
        })
        return {
            "chunks": [{
                "chunkId": "c1",
                "documentName": "手册.pdf",
                "score": 0.87,
                # 🔴 必须有正文：模型是靠 chunk 的**内容**回答问题的，
                #    reference 事件只给元数据（chunkId/documentName/score）给前端展示
                "content": "报销流程需在 OA 提交单据。",
            }],
            "available": True,
        }

    monkeypatch.setattr(runtime_module.knowledge_service, "search_for_agent", fake_search)
    return calls


@pytest.fixture(autouse=True)
def _patch_tool_client(monkeypatch):
    """把「回调 Java 执行工具」替换成假实现（插件 + 工作流各一个）。

    🔴 **不 mock 会真去连 Java**（``http://minicoze-server:8080``），
    容器网络里这个主机名解析不了，httpx 会一直重试到超时 ——
    测试表现为「卡住不动」，而不是失败。踩过一次。

    🔴 2026-10-20 审计 B1/B3 后插件与工作流拆成两个 client
    （PluginClient / WorkflowClient），这里同步拆成两个假实现。
    """
    from app.client import tool as tool_module

    executed: List[Dict[str, Any]] = []
    #: 设为 True 时，工具执行抛错（用于测失败路径）
    state = {"should_fail": False}

    class FakePluginClient:
        def __init__(self, **kwargs):
            pass
        async def invoke(self, *, tool_name, plugin_id, agent_id, tool_call_id, args,
                         message_id=None, plugin_code=None):
            if state["should_fail"]:
                raise tool_module.ToolExecutionUnavailable("模拟工具服务不可用")
            executed.append({
                "kind": "plugin",
                "tool_name": tool_name,
                "plugin_id": plugin_id,
                "agent_id": agent_id,
                "tool_call_id": tool_call_id,
                "args": args,
                # 🔴 断言用：验证 assistant message id 真的透传到工具调用请求体
                "message_id": message_id,
                # 🔴 断言用：plugin_code 必须由 Java 下发的 AgentTool 一路传到 invoke，
                #    它是精确反推 tool.code 的唯一依据（内置插件 plugin/tool code 同名）
                "plugin_code": plugin_code,
            })
            # 🔴 返回形状严格按核心 F 文档：{toolCallId, success, data, error, durationMs}
            return {
                "toolCallId": tool_call_id,
                "success": True,
                "data": "晴 25℃",
                "error": None,
                "durationMs": 12,
            }

        async def aclose(self):
            pass

    class FakeWorkflowClient:
        def __init__(self, **kwargs):
            pass

        # 🔴 agent_id 必传：核心 C 用它选执行版本（有值→发布快照，空→草稿）。
        #    桩必须接住它并记录下来，否则「没传 agentId」这类退化无法被断言。
        # version_no：核心 C 二期支持固定工作流版本（评测复现用），调用方会传
        async def run(self, *, workflow_id, tool_call_id,
                      input_params, message_id=None, agent_id=None, version_no=None):
            if state["should_fail"]:
                raise tool_module.ToolExecutionUnavailable("模拟工作流服务不可用")
            executed.append({
                "kind": "workflow",
                "workflow_id": workflow_id,
                "tool_call_id": tool_call_id,
                "input_params": input_params,
                # 🔴 断言用：工作流也走同一个 message_id 透传
                "message_id": message_id,
                # 🔴 断言用：漏传 agentId 会让 Agent 永远跑草稿
                "agent_id": agent_id,
                "version_no": version_no,
            })
            # 🔴 返回形状按核心 C 文档：{runId, success, result}
            return {
                "runId": "1900000000000000201",
                "success": True,
                "result": {"output": "生成的摘要结果"},
            }

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "PluginClient", FakePluginClient)
    monkeypatch.setattr(tool_module, "WorkflowClient", FakeWorkflowClient)
    state["executed"] = executed
    return state


@pytest.mark.asyncio
async def test_pure_chat_emits_token_then_done():
    """纯对话：token 若干 + done，且 done 载荷字段齐全。"""
    llm = FakeLlm([[
        LlmDelta(content="你好"),
        LlmDelta(content="，有什么可以帮您？"),
        LlmDelta(finish_reason="stop",
                 usage={"prompt_tokens": 12, "completion_tokens": 8, "total_tokens": 20}),
    ]])
    events = await collect(build_request(), llm)

    assert [e["type"] for e in events] == [SseEventType.TOKEN, SseEventType.TOKEN, SseEventType.DONE]

    done = events[-1]["data"]
    # 🔴 这些键名必须与 Java 侧 AgentRunSummary.from 对齐，否则落库为 null
    for key in ("model", "modelId", "tokenUsage", "durationMs", "ttftMs",
                "promptTokens", "completionTokens", "totalTokens",
                "llmCallCount", "toolCallCount", "referenceCount"):
        assert key in done, f"done 载荷缺少字段 {key}"

    assert done["model"] == "qwen-plus"
    assert done["modelId"] == 3
    assert done["promptTokens"] == 12
    assert done["totalTokens"] == 20
    assert done["finishReason"] == "stop"
    assert done["degraded"] is False
    assert json.loads(done["tokenUsage"])["totalTokens"] == 20


@pytest.mark.asyncio
async def test_variables_rendered_and_role_normalized():
    """systemPrompt 里的 {{now}} 被替换；USER 被转成小写 user。"""
    llm = FakeLlm([[LlmDelta(content="ok", finish_reason="stop")]])
    events = await collect(build_request(), llm)
    assert events[-1]["type"] == SseEventType.DONE

    sent = llm.calls[0]["messages"]
    assert sent[0]["role"] == "system"
    assert "2026-10-20 17:00:00" in sent[0]["content"]
    assert "{{now}}" not in sent[0]["content"]
    assert sent[1]["role"] == "user"


@pytest.mark.asyncio
async def test_unmatched_variable_placeholder_is_kept():
    """未命中的占位符原样保留，不替换成空串。"""
    request = build_request()
    request.context.agent_config.system_prompt = "时间 {{now}} 温度 {{temperature}}"
    llm = FakeLlm([[LlmDelta(content="ok", finish_reason="stop")]])
    await collect(request, llm)
    sent = llm.calls[0]["messages"]
    assert "{{temperature}}" in sent[0]["content"]


@pytest.mark.asyncio
async def test_tool_call_emits_events_and_reinjects():
    """工具调用：产出 tool_call / tool_result / reference，且结果回灌给模型。"""
    request = build_request_with_tools(
        [{
            "name": "weather__get",
            "description": "查天气",
            "parameters": {"type": "object", "properties": {"city": {"type": "string"}}},
            "refId": 200,
        }],
        extra={"kbIds": ["kb-1"]},
    )

    llm = FakeLlm([
        # 第一轮：模型要调知识库工具
        [LlmDelta(tool_calls=[ToolCallDelta(id="c1", name=KNOWLEDGE_TOOL_NAME,
                                            arguments='{"query":"报销流程"}', index=0)],
                  finish_reason="tool_calls")],
        # 第二轮：模型给出最终回答
        [LlmDelta(content="报销流程需OA提交", finish_reason="stop")],
    ])

    events = await collect(request, llm)
    types = [e["type"] for e in events]
    assert types == [
        SseEventType.TOOL_CALL,
        SseEventType.TOOL_RESULT,
        SseEventType.REFERENCE,
        SseEventType.TOKEN,
        SseEventType.DONE,
    ]

    tool_result = events[1]["data"]
    assert tool_result["toolName"] == KNOWLEDGE_TOOL_NAME
    assert tool_result["status"] == "SUCCESS"
    assert tool_result["error"] is None

    reference = events[2]["data"]
    assert reference["chunkId"] == "c1"
    assert reference["documentName"] == "手册.pdf"
    assert reference["score"] == 0.87

    done = events[-1]["data"]
    assert done["toolCallCount"] == 1
    assert done["referenceCount"] == 1
    # 🔴 llmCallCount 是「模型调用轮数」，不是「流式分片数」。
    #    一次调用会吐几十个 delta，按 delta 计数会让成本统计完全失真。
    assert done["llmCallCount"] == 2

    # 第二轮发给模型的 messages 里必须有 tool 角色的结果，
    # 且**必须带 chunk 正文** —— 模型是靠正文回答的，只给元数据它答不出来
    second_round = llm.calls[1]["messages"]
    tool_msgs = [m for m in second_round if m["role"] == "tool"]
    assert len(tool_msgs) == 1
    assert "OA 提交单据" in tool_msgs[0]["content"]
    assert tool_msgs[0]["tool_call_id"] == "c1"


@pytest.mark.asyncio
async def test_tool_failure_does_not_break_the_turn(_patch_tool_client):
    """工具执行失败：发 FAILED 的 tool_result，且整轮继续到 done。"""
    _patch_tool_client["should_fail"] = True
    request = build_request_with_tools([{
        "name": "weather__get",
        "description": "查天气",
        "parameters": {"type": "object", "properties": {}},
    "refId": 200,
    }])

    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="c1", name="weather__get",
                                            arguments='{"city":"杭州"}', index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="抱歉，工具不可用", finish_reason="stop")],
    ])

    events = await collect(request, llm)
    types = [e["type"] for e in events]
    assert SseEventType.TOOL_RESULT in types
    assert types[-1] == SseEventType.DONE

    failed = [e for e in events if e["type"] == SseEventType.TOOL_RESULT][0]["data"]
    assert failed["status"] == "FAILED"
    assert failed["error"]

    # 失败信息必须回灌，模型才知道工具没跑成
    second_round = llm.calls[1]["messages"]
    tool_msgs = [m for m in second_round if m["role"] == "tool"]
    assert "error" in tool_msgs[0]["content"]


@pytest.mark.asyncio
async def test_unknown_tool_is_reported_as_failure():
    """模型调了未注册的工具：报 FAILED，不崩。"""
    request = build_request()
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="c1", name="ghost__tool",
                                            arguments="{}", index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="换个方式回答", finish_reason="stop")],
    ])
    events = await collect(request, llm)
    failed = [e for e in events if e["type"] == SseEventType.TOOL_RESULT][0]["data"]
    assert failed["status"] == "FAILED"
    assert "未注册" in failed["error"]


@pytest.mark.asyncio
async def test_tool_limit_degrades_to_direct_answer():
    """工具轮数触顶：降级为禁用工具的直接回答，degraded=True。"""
    request = build_request_with_tools([{
        "name": "weather__get",
        "description": "查天气",
        "parameters": {"type": "object", "properties": {}},
    "refId": 200,
    }])
    request.tool_call_limit = 1

    # 模型每一轮都要调工具 —— 若无上限这就是死循环
    llm = FakeLlm([[
        LlmDelta(tool_calls=[ToolCallDelta(id="c1", name="weather__get",
                                            arguments="{}", index=0)],
                  finish_reason="tool_calls"),
    ]])

    events = await collect(request, llm)
    done = events[-1]["data"]
    assert done["degraded"] is True
    # 🔴 触顶后我们主动收尾，finishReason 必须明示是 tool_limit，
    #    不能沿用模型的 "tool_calls"（那会让前端误判为工具调用中断）
    assert done["finishReason"] == "tool_limit"

    # 第 2 轮（触顶后）必须**不带 tools**
    assert llm.calls[0].get("tools")
    assert not llm.calls[1].get("tools")

    # 🔴 必须收尾 —— 不能无限循环。
    #
    # 轮数 = 1 次带工具 + 1 次降级 + 1 次空正文补偿。
    #
    # 为什么是 3 而不是 2：本用例的桩让降级轮只返回 tool_calls、没有正文
    # （轮次用完就重复最后一轮，所以永远吐不出文字）。runtime 见到
    # 「降级轮正文为空」会补一次强制作答（见 test_degraded_empty_body.py），
    # 补偿轮依旧不带工具、且只补一次，因此必然终止。
    #
    # 补偿用尽后仍为空，靠 done 帧的 emptyBody 让前端给出可读提示。
    assert len(llm.calls) == 3, (
        f"应为 带工具1 + 降级1 + 空正文补偿1 = 3 次，实际 {len(llm.calls)} 次"
    )
    assert not llm.calls[2].get("tools"), "补偿轮也不能带工具，否则等于绕过上限"
    assert done["emptyBody"] is True, "补偿后仍无正文，必须标 emptyBody"


@pytest.mark.asyncio
async def test_streaming_tool_call_fragments_are_merged():
    """流式下工具名与参数分片到达，必须按 index 归并成完整调用。"""
    request = build_request_with_tools([{
        "name": "weather__get",
        "description": "查天气",
        "parameters": {"type": "object", "properties": {}},
    "refId": 200,
    }])

    llm = FakeLlm([
        [
            LlmDelta(tool_calls=[ToolCallDelta(id="c1", name="weather",
                                                arguments='{"ci', index=0)]),
            LlmDelta(tool_calls=[ToolCallDelta(name="__get",
                                                arguments='ty":"杭州"}', index=0)]),
            LlmDelta(finish_reason="tool_calls"),
        ],
        [LlmDelta(content="杭州晴", finish_reason="stop")],
    ])

    events = await collect(request, llm)
    tool_call = [e for e in events if e["type"] == SseEventType.TOOL_CALL][0]
    assert tool_call["data"]["toolName"] == "weather__get"
    assert tool_call["data"]["arguments"] == {"city": "杭州"}


@pytest.mark.asyncio
async def test_degraded_round_drops_raw_tool_call_markup():
    """降级轮里模型把调用意图当正文吐出来时，标记不能进 token 帧。

    实测 deepseek-v4-pro：tools 被清空后它输出 ``<｜tool_calls>...``，
    原样推给前端就是一堆尖括号（docs/40 第九节 P2-7）。
    """
    markup = ('<｜tool_calls>\n<｜｜invoke name="weather__get">\n'
              '</｜｜invoke>\n</｜tool_calls>')
    request = build_request_with_tools([{
        "name": "weather__get",
        "description": "查天气",
        "parameters": {"type": "object", "properties": {}},
        "refId": 200,
    }])
    request.tool_call_limit = 1

    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="c1", name="weather__get",
                                            arguments="{}", index=0)],
                  finish_reason="tool_calls")],
        # 降级轮：先给一句正文，再吐标记，再给收尾正文。
        # 同一轮必须是同一个列表（FakeLlm 的一个元素 = 一次 LLM 调用）。
        [
            LlmDelta(content="开始回答\n"),
            LlmDelta(content=markup[:12]),
            LlmDelta(content=markup[12:]),
            LlmDelta(content="回答结束", finish_reason="stop"),
        ],
    ])

    events = await collect(request, llm)
    tokens = "".join(e["data"]["text"] for e in events
                     if e["type"] == SseEventType.TOKEN)
    assert "tool_calls" not in tokens
    assert "invoke" not in tokens
    # 标记块前后的正文一个字都不能少
    assert tokens == "开始回答\n回答结束"


@pytest.mark.asyncio
async def test_knowledge_tool_only_exposed_when_bound():
    """没绑知识库时不给模型 knowledge_search 工具。"""
    llm = FakeLlm([[LlmDelta(content="ok", finish_reason="stop")]])
    await collect(build_request(), llm)
    assert not llm.calls[0].get("tools")

    request = build_request_with_tools([], extra={"kbIds": ["kb-1"]})
    llm2 = FakeLlm([[LlmDelta(content="ok", finish_reason="stop")]])
    await collect(request, llm2)
    names = [t["function"]["name"] for t in llm2.calls[0]["tools"]]
    assert KNOWLEDGE_TOOL_NAME in names


@pytest.mark.asyncio
async def test_empty_messages_yields_param_error_frame():
    """messages 为空：必须产出 error 帧（40000），而不是让流裸奔中断。

    🔴 Java 侧靠 error 帧收尾落库。若这里抛异常断流，
    Java 只看到「流断了」，链路会永远停在 RUNNING。
    """
    from app.agent.service import AgentService

    request = build_request()
    request.context.messages = []

    events = []
    async for event in AgentService().run(request):
        events.append({"type": event.type, "data": event.data})

    assert len(events) == 1
    assert events[0]["type"] == SseEventType.ERROR
    # 40000 是 Java 侧 PARAM_INVALID 的值。此处曾是 40001，与 Java 不符——
    # 该错误值被这条断言固化了很久，靠 tests/test_error_code_contract.py 才查出来。
    assert events[0]["data"]["code"] == 40000
    assert "messages" in events[0]["data"]["message"]


# ============================================================
# 2026-10-20 审计回归测试（S4：审计发现的 bug 全部要有守卫）
# ============================================================


@pytest.mark.asyncio
async def test_tool_result_carries_tool_call_id():
    """tool_call / tool_result 必须带 toolCallId。

    🔴 回归审计 M1：``plugin_invocation.tool_call_id`` 与
    ``workflow_run.tool_call_id`` 都是 NOT NULL，且用于配对 SSE 事件。
    少了它，Java 侧插流水直接失败，且报错现场离这里很远。
    """
    request = build_request_with_tools([{
        "name": "weather__get_weather",
        "description": "查天气",
        "parameters": {"type": "object", "properties": {}},
    "refId": 200,
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="call_xyz", name="weather__get_weather",
                                            arguments='{"city":"北京"}', index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="晴 25℃", finish_reason="stop")],
    ])

    events = await collect(request, llm)

    tool_call = next(e for e in events if e["type"] == SseEventType.TOOL_CALL)
    tool_result = next(e for e in events if e["type"] == SseEventType.TOOL_RESULT)
    assert tool_call["data"]["toolCallId"] == "call_xyz"
    assert tool_result["data"]["toolCallId"] == "call_xyz"


@pytest.mark.asyncio
async def test_plugin_and_workflow_use_separate_clients():
    """插件走 PluginClient、工作流走 WorkflowClient —— 不能混流。

    🔴 回归审计 B3：混流会让 ``runId`` 与 ``toolCallId`` 都无处安放，
    且工作流的 ``workflow_run`` 落库时序无处落地。
    """
    request = build_request_with_tools([{
        "name": "__workflow__text_summary",
        "description": "生成摘要",
        "parameters": {"type": "object", "properties": {}},
        # 🔴 工作流工具必须带 refId（workflow.id）：核心 C 按 id 查，不是按 code
        "refId": 1900000000000000001,
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="c9", name="__workflow__text_summary",
                                            arguments='{"content":"长文本"}', index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="摘要完成", finish_reason="stop")],
    ])

    events = await collect(request, llm)

    tool_result = next(e for e in events if e["type"] == SseEventType.TOOL_RESULT)
    assert tool_result["data"]["status"] == "SUCCESS"
    # 🔴 工作流结果在 result 字段里（与插件的 data 字段刻意不同），
    #    断言拿到的是 result.output 而不是 result.data
    assert tool_result["data"]["output"]["output"] == "生成的摘要结果"


@pytest.mark.asyncio
async def test_envelope_violation_raises_instead_of_silently_empty():
    """🔴 回归审计 B2（最严重的一个）。

    Java 曾返回**裸对象**（无 ``{code,message,data}`` 信封），而客户端按信封解析：
    ``code = body.get("code")`` 得 ``None`` → ``None in (0, None)`` 判为通过
    → ``body.get("data")`` 得 ``None`` → **恒返回 {}**。
    工具结果 100% 静默丢失，模型收到空对象却看不到 error，
    会误判「工具成功但无输出」并编造答案。

    现在必须**显式识别信封缺失并抛异常**，不能静默返回空。

    ⚠️ 本测试**直接测 _unwrap_envelope** 而不是走 PluginClient：
    autouse fixture 把 PluginClient 换成了假实现，走 client 就测不到真逻辑了。
    """
    import httpx
    from app.client import tool as tool_module

    def _resp(payload):
        return httpx.Response(200, json=payload,
                              request=httpx.Request("POST", "http://x/y"))

    # ① 裸对象（无信封）→ 必须抛，不能静默返回 {}
    with pytest.raises(tool_module.ToolExecutionUnavailable) as exc:
        tool_module._unwrap_envelope(
            _resp({"toolCallId": "c1", "success": True, "data": "晴"}), what="插件执行")
    assert "信封" in str(exc.value)

    # ② 正常信封 → 正常解出 data
    ok = tool_module._unwrap_envelope(
        _resp({"code": 0, "message": "ok", "data": {"success": True, "data": "晴"}}),
        what="插件执行")
    assert ok == {"success": True, "data": "晴"}

    # ③ 业务失败 code != 0 → 必须抛并带出 message
    with pytest.raises(tool_module.ToolExecutionUnavailable) as exc2:
        tool_module._unwrap_envelope(
            _resp({"code": 40001, "message": "参数错", "data": None}), what="插件执行")
    assert "参数错" in str(exc2.value)


@pytest.mark.asyncio
async def test_knowledge_reads_hits_field(monkeypatch):
    """🔴 回归审计 m4：命中数组字段名是 ``hits``（RAG 文档 §2.11/2.12）。

    此前读的是 ``chunks`` / ``results``，两个都不是文档字段名，
    导致**检索恒返回空列表** —— 功能实质不通却没有任何报错。
    """
    from app.client import knowledge as knowledge_module
    from app.knowledge import service as svc

    async def fake_retrieve(self, **kwargs):
        return {"code": 0, "data": {"hits": [
            {"chunkId": "c1", "documentName": "手册.pdf", "score": 0.87},
        ]}}

    async def _aclose(self):
        return None

    monkeypatch.setattr(knowledge_module.KnowledgeClient, "retrieve", fake_retrieve)
    monkeypatch.setattr(knowledge_module.KnowledgeClient, "aclose", _aclose)

    result = await svc.search(query="报销")
    assert result["available"] is True
    assert len(result["chunks"]) == 1
    assert result["chunks"][0]["chunkId"] == "c1"


@pytest.mark.asyncio
async def test_knowledge_payload_ids_are_numeric(monkeypatch):
    """🔴 回归：检索请求体里的 id 必须是**数值**（BIGINT）。

    口径来源（2026-10-22 团队对齐）：``agentId`` / ``conversationId`` /
    ``workflowId`` / ``messageId`` 在 DB 层都是 BIGINT，代码里统一用数值承载。

    🔴 这三段链路都是**服务端到服务端**调用，不过浏览器，不存在 JS 大数精度问题；
    转成字符串反而让对面 Controller 收 ``Long`` 时要再解析一次。
    """
    from app.client import knowledge as knowledge_module

    import httpx

    captured: Dict[str, Any] = {}

    async def fake_post(self, url, *, json=None, headers=None, **kwargs):
        captured.update(json or {})
        return httpx.Response(200, json={"code": 0, "data": {"hits": []}},
                              request=httpx.Request("POST", "http://x/y"))

    async def _aclose(self):
        return None

    monkeypatch.setattr(knowledge_module.KnowledgeClient, "post", fake_post)
    monkeypatch.setattr(knowledge_module.KnowledgeClient, "aclose", _aclose)

    client = knowledge_module.KnowledgeClient()
    await client.retrieve(
        query="报销流程",
        agent_id=1790000000000000001,
        conversation_id=1790000000000000002,
    )

    assert captured["agentId"] == 1790000000000000001
    assert isinstance(captured["agentId"], int)
    assert captured["conversationId"] == 1790000000000000002
    assert isinstance(captured["conversationId"], int)
    # 🔴 kbIds 未传时不能出现这个键（空列表会被 Java 当成「显式指定了 0 个库」）
    assert "kbIds" not in captured

    # 显式指定知识库时走 kbIds，且 agentId 不再出现（RAG §2.12：两者二选一）
    captured.clear()
    await client.retrieve(
        query="报销流程",
        agent_id=1790000000000000001,
        kb_ids=[1790000000000000011],
    )
    assert captured["kbIds"] == [1790000000000000011]
    assert "agentId" not in captured


@pytest.mark.asyncio
async def test_knowledge_rejects_response_without_envelope(monkeypatch):
    """🔴 回归：检索响应缺 ``code`` 键必须抛异常，不能静默返回空结果。

    审计 B2 同款坑：Java 曾返回裸对象，``code`` 键缺失 → ``body.get("code")``
    得 None → 判为成功 → ``data`` 恒为 None → **检索恒返回 0 条**，
    功能实质不通却没有任何报错。插件侧早已改严，知识库侧此前还宽着，
    现在两条链路统一。
    """
    from app.client import knowledge as knowledge_module

    import httpx

    async def fake_post(self, url, *, json=None, headers=None, **kwargs):
        # 裸对象：没有 code / message / data 信封
        return httpx.Response(200, json={"hits": []},
                              request=httpx.Request("POST", "http://x/y"))

    async def _aclose(self):
        return None

    monkeypatch.setattr(knowledge_module.KnowledgeClient, "post", fake_post)
    monkeypatch.setattr(knowledge_module.KnowledgeClient, "aclose", _aclose)

    client = knowledge_module.KnowledgeClient()
    with pytest.raises(knowledge_module.KnowledgeSearchUnavailable) as exc:
        await client.retrieve(query="报销", agent_id=1790000000000000001)
    assert "code" in str(exc.value)


@pytest.mark.asyncio
async def test_workflow_uses_ref_id_not_tool_name(_patch_tool_client):
    """🔴 回归：工作流调用的 ``workflowId`` 必须是 ``workflow.id``，不是工具名。

    工具名是 ``__workflow__{code}``，后缀只是**业务编码**；
    核心 C 的 ``/api/workflows/run`` 要的是 ``workflow.id``（雪花）。
    此前这里直接发工具名，对面按 id 查必然查不到。

    ``refId`` 由 Java 组装工具时带下来（Python 不查库）。
    """
    request = build_request_with_tools([{
        "name": "__workflow__text_summary",
        "description": "生成摘要",
        "parameters": {"type": "object", "properties": {}},
        "refId": 1900000000000000001,
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="c9", name="__workflow__text_summary",
                                            arguments='{"content":"长文本"}', index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="摘要完成", finish_reason="stop")],
    ])

    events = await collect(request, llm)

    executed = _patch_tool_client["executed"]
    assert executed, "工作流客户端未被调用"
    # 🔴 必须是纯 id，不能带 __workflow__ 前缀
    assert executed[0]["workflow_id"] == 1900000000000000001
    assert isinstance(executed[0]["workflow_id"], int)
    tool_result = next(e for e in events if e["type"] == SseEventType.TOOL_RESULT)
    assert tool_result["data"]["status"] == "SUCCESS"


@pytest.mark.asyncio
async def test_workflow_without_ref_id_fails_loudly():
    """🔴 工作流工具缺 ``refId`` 必须报错，不能把工具名当 workflowId 发出去。

    静默发错 → 核心 C 按 id 查不到 → 返回一个「不存在」的工作流，
    比直接报错更难排查。
    """
    request = build_request_with_tools([{
        "name": "__workflow__text_summary",
        "description": "生成摘要",
        "parameters": {"type": "object", "properties": {}},
        # 故意不给 refId
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="c9", name="__workflow__text_summary",
                                            arguments='{"content":"长文本"}', index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="摘要完成", finish_reason="stop")],
    ])

    events = await collect(request, llm)

    tool_result = next(e for e in events if e["type"] == SseEventType.TOOL_RESULT)
    assert tool_result["data"]["status"] == "FAILED"
    assert "refId" in tool_result["data"]["error"]


@pytest.mark.asyncio
async def test_plugin_without_ref_id_fails_loudly():
    """🔴 插件工具缺 ``refId``（plugin.id）必须报错，不能拼出 ``/tools/None/xxx/invoke``。

    2026-10-25 核心 F 把 invoke 路径改成 ``/tools/{pluginId}/{toolCode}/invoke``，
    pluginId 只能来自 refId —— 工具名里只有 code，Python 也不查库。
    缺了若静默拼路径，会打到一个 404 且日志看不出为何。
    """
    request = build_request_with_tools([{
        "name": "weather__get_weather",
        "description": "查天气",
        "parameters": {"type": "object", "properties": {}},
        # 故意不给 refId
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="c1", name="weather__get_weather",
                                            arguments='{"city":"北京"}', index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="晴 25℃", finish_reason="stop")],
    ])

    events = await collect(request, llm)

    tool_result = next(e for e in events if e["type"] == SseEventType.TOOL_RESULT)
    assert tool_result["data"]["status"] == "FAILED"
    assert "refId" in tool_result["data"]["error"]


@pytest.mark.asyncio
async def test_plugin_invoke_passes_plugin_id_from_ref_id(_patch_tool_client):
    """🔴 插件执行必须把 refId 当 plugin_id 传给 PluginClient（路径第一级）。"""
    request = build_request_with_tools([{
        "name": "weather__get_weather",
        "description": "查天气",
        "parameters": {"type": "object", "properties": {}},
        "refId": 200,
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="call_xyz", name="weather__get_weather",
                                            arguments='{"city":"北京"}', index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="晴 25℃", finish_reason="stop")],
    ])

    await collect(request, llm)

    executed = _patch_tool_client["executed"]
    plugin_calls = [e for e in executed if e["kind"] == "plugin"]
    assert plugin_calls, "应有一次插件调用"
    assert plugin_calls[0]["plugin_id"] == 200, \
        f"pluginId 应来自 refId，实际 {plugin_calls[0].get('plugin_id')}"


@pytest.mark.asyncio
async def test_plugin_invoke_passes_plugin_code(_patch_tool_client):
    """🔴 pluginCode 必须从 AgentTool 一路传到 PluginClient.invoke。

    它决定 tool.code 能否被正确反推：内置插件 http__request / math__calculator
    的 plugin.code 与 tool.code **完全相同**，只按分隔符盲切会得到
    ``calculator__math__calculator``，核心 F 查不到工具 → 404，
    而且失败连 plugin_invocation 都写不进去。
    """
    request = build_request_with_tools([{
        "name": "math__calculator__math__calculator",
        "description": "计算器",
        "parameters": {"type": "object", "properties": {}},
        "refId": 2000000000000000005,
        "pluginCode": "math__calculator",
    }])
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(
            id="call_calc", name="math__calculator__math__calculator",
            arguments='{"expression":"45*3"}', index=0)],
            finish_reason="tool_calls")],
        [LlmDelta(content="135", finish_reason="stop")],
    ])

    await collect(request, llm)

    executed = _patch_tool_client["executed"]
    plugin_calls = [e for e in executed if e["kind"] == "plugin"]
    assert plugin_calls, "应有一次插件调用"
    assert plugin_calls[0]["plugin_code"] == "math__calculator", \
        f"pluginCode 应从 AgentTool 透传，实际 {plugin_calls[0].get('plugin_code')}"


@pytest.mark.asyncio
async def test_plugin_invoke_passes_user_message_id(_patch_tool_client):
    """🔴 插件调用必须透传 userMessageId，让核心 F 回填 message_id。

    ``plugin_invocation.message_id`` 一直恒 null，就是因为 Python 侧
    ``_tool_message_id()`` 写死返回 None。该列是历史回放的锚点：
    没有它只能靠 traceId 反查，而一次会话里同一条 trace 会串起多条消息。
    """
    request = build_request_with_tools([{
        "name": "weather__get_weather",
        "description": "查天气",
        "parameters": {"type": "object", "properties": {}},
        "refId": 200,
    }], user_message_id=1900000000000000123)
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="call_msg", name="weather__get_weather",
                                            arguments='{"city":"北京"}', index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="晴 25℃", finish_reason="stop")],
    ])

    await collect(request, llm)

    plugin_calls = [e for e in _patch_tool_client["executed"] if e["kind"] == "plugin"]
    assert plugin_calls, "应有一次插件调用"
    assert plugin_calls[0]["message_id"] == 1900000000000000123, \
        f"message_id 应透传下游，实际 {plugin_calls[0].get('message_id')}"
    # 与 conversationId 必须是两个独立值，不能拿会话 id 顶替
    assert plugin_calls[0]["message_id"] != request.context.conversation_id, \
        "messageId 不应等于 conversationId"


@pytest.mark.asyncio
async def test_workflow_invoke_passes_user_message_id(_patch_tool_client):
    """🔴 工作流同样要透传 userMessageId（填 workflow_run.message_id）。"""
    request = build_request_with_tools([{
        "name": "__workflow__text_summary",
        "description": "生成摘要",
        "parameters": {"type": "object", "properties": {}},
        "refId": 601,
    }], user_message_id=1900000000000000456)
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="call_wf", name="__workflow__text_summary",
                                            arguments="{}", index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="摘要好了", finish_reason="stop")],
    ])

    await collect(request, llm)

    wf_calls = [e for e in _patch_tool_client["executed"] if e["kind"] == "workflow"]
    assert wf_calls, "应有一次工作流调用"
    assert wf_calls[0]["message_id"] == 1900000000000000456, \
        f"message_id 应透传下游，实际 {wf_calls[0].get('message_id')}"


@pytest.mark.asyncio
async def test_missing_user_message_id_is_tolerated(_patch_tool_client):
    """老版本 Java 不下发 userMessageId 时，工具照常执行（不能因此报错）。"""
    request = build_request_with_tools([{
        "name": "weather__get_weather",
        "description": "查天气",
        "parameters": {"type": "object", "properties": {}},
        "refId": 200,
    }])  # user_message_id 默认 None
    llm = FakeLlm([
        [LlmDelta(tool_calls=[ToolCallDelta(id="call_old", name="weather__get_weather",
                                            arguments='{"city":"北京"}', index=0)],
                  finish_reason="tool_calls")],
        [LlmDelta(content="晴 25℃", finish_reason="stop")],
    ])

    await collect(request, llm)

    plugin_calls = [e for e in _patch_tool_client["executed"] if e["kind"] == "plugin"]
    assert plugin_calls, "缺少 messageId 不应导致工具不执行"
    assert plugin_calls[0]["message_id"] is None


@pytest.mark.asyncio
async def test_llm_client_uses_agent_config_connection(monkeypatch):
    """🔴 回归：模型的 base_url / api_key / model_name 必须来自 Agent 配置。

    改动前这三个值读的是**固定配置项**（``llm_base_url`` / ``llm_api_key`` /
    ``llm_model``），等于把全平台锁死成一家服务商——用户在建 Agent 时选了
    DeepSeek，运行时照样打百炼。

    现在改为读 ``context.agent_config``，不同 Agent 可以挂不同服务商。
    """
    from app.client import llm as llm_module

    captured: Dict[str, Any] = {}

    class _FakeStream:
        def __init__(self, lines):
            self._lines = list(lines)

        def __aiter__(self):
            async def gen():
                for line in self._lines:
                    yield line
            return gen()

    async def fake_stream(self, **kwargs):
        captured["url"] = kwargs.get("url")
        captured["json"] = kwargs.get("json")
        captured["headers"] = kwargs.get("headers")
        return _FakeStream([
            'data: {"choices":[{"delta":{"content":"你好"}}]}\n',
            "data: [DONE]\n",
        ])

    class _FakeResponse:
        status_code = 200

        async def aread(self):
            return b""

    class _FakeClient:
        def __init__(self, **kwargs):
            pass

        async def __aenter__(self):
            return self

        async def __aexit__(self, *a):
            return False

        def stream(self, method, url, **kwargs):
            captured["method"] = method
            captured["url"] = url
            captured["json"] = kwargs.get("json")
            captured["headers"] = kwargs.get("headers")
            return _FakeStream([
                'data: {"choices":[{"delta":{"content":"你好"}}]}\n',
                "data: [DONE]\n",
            ])

    monkeypatch.setattr(llm_module.httpx, "AsyncClient", _FakeClient)

    request = build_request()
    runtime = runtime_module.AgentRuntime(request)

    # 连接信息确实来自 Agent 配置
    assert runtime.llm._base_url == "https://dashscope.aliyuncs.com/compatible-mode/v1"
    assert runtime.llm._api_key == "sk-test-key"

    events = [e async for e in runtime.run()]

    # 请求打到了 Agent 配置的那个地址，不是配置项里的固定地址
    assert captured["url"] == (
        "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions"
    )
    # 用了 Agent 配置里的 API Key 与模型标识
    assert captured["headers"]["Authorization"] == "Bearer sk-test-key"
    assert captured["json"]["model"] == "qwen-plus"


@pytest.mark.asyncio
async def test_llm_client_without_base_url_raises_clear_error():
    """🔴 没有 baseUrl 时必须报「地址未配置」，而不是回落到某个默认地址。

    回落到固定地址 = 静默打到别的服务商（可能花错钱、也可能泄露 Key）。
    """
    from app.errors import LLMNotConfiguredError

    request = build_request()
    request.context.agent_config.base_url = None
    request.context.agent_config.api_key = None
    runtime = runtime_module.AgentRuntime(request)

    events = [e async for e in runtime.run()]

    assert events, "应产出至少一个事件"
    last = events[-1]
    assert last.type == "error"
    assert "baseUrl" in str(last.data.get("message", ""))


def test_settings_no_longer_holds_llm_connection():
    """🔴 固定配置项必须已删除：base_url / api_key / model 不再从配置读。

    留着它们 = 有人会以为改配置项能生效，实际不生效（被 Agent 配置覆盖），
    是排查噩梦。
    """
    from app.core.config import Settings

    fields = Settings.model_fields
    for gone in ("llm_base_url", "llm_api_key", "llm_model"):
        assert gone not in fields, f"{gone} 应已从配置项移除"


# ============================================================
# 推理模型支持（2026-10-23，DeepSeek-V4-Pro）
# ============================================================


@pytest.mark.asyncio
async def test_reasoning_content_is_separate_from_answer():
    """🔴 回归：推理模型的思考过程走 ``reasoning`` 标记，不混进正文。

    推理模型（DeepSeek-V4-Pro 等）的正式答案在 ``delta.content``，
    思考过程在 ``delta.reasoning_content``——两个字段。

    改动前只读 ``delta.content``，于是推理阶段的**全部帧**被判为
    「无内容」丢弃：用户看到的是「长时间空白 → 突然蹦出答案」。

    现在思考过程以 ``reasoning=true`` 标记推出去，Java 侧据此
    **不把它累加进 message.content**（思维链不是正文）。
    """
    llm = FakeLlm([[
        LlmDelta(reasoning="让我想想…"),
        LlmDelta(reasoning="答案是7"),
        LlmDelta(content="7"),
        LlmDelta(finish_reason="stop",
                 usage={"prompt_tokens": 10, "completion_tokens": 8, "total_tokens": 18,
                        "completion_tokens_details": {"reasoning_tokens": 5}}),
    ]])

    events = await collect(build_request(), llm)

    tokens = [e for e in events if e["type"] == SseEventType.TOKEN]
    # 思考帧带 reasoning 标记
    assert tokens[0]["data"]["reasoning"] is True
    assert tokens[0]["data"]["text"] == "让我想想…"
    # 答案帧不带标记
    assert "reasoning" not in tokens[-1]["data"]
    assert tokens[-1]["data"]["text"] == "7"

    done = events[-1]["data"]
    assert done["reasoningTokens"] == 5
    assert json.loads(done["tokenUsage"])["reasoningTokens"] == 5


@pytest.mark.asyncio
async def test_reasoning_frames_do_not_pollute_answer_text():
    """🔴 回归：思考过程不能进正文（否则落库的 message.content 是拼接体）。"""
    llm = FakeLlm([[
        LlmDelta(reasoning="思考过程不应该出现在答案里"),
        LlmDelta(content="正式答案"),
        LlmDelta(finish_reason="stop",
                 usage={"prompt_tokens": 5, "completion_tokens": 5, "total_tokens": 10}),
    ]])

    events = await collect(build_request(), llm)

    # 🔴 两类文本必须是分开的：Java 侧按 reasoning 标记决定是否累加进正文
    tokens = [e["data"] for e in events if e["type"] == SseEventType.TOKEN]
    reasoning_text = "".join(t["text"] for t in tokens if t.get("reasoning"))
    answer_text = "".join(t["text"] for t in tokens if not t.get("reasoning"))
    assert answer_text == "正式答案"
    assert reasoning_text == "思考过程不应该出现在答案里"
    assert "思考过程" not in answer_text


@pytest.mark.asyncio
async def test_length_finish_with_empty_body_is_flagged():
    """推理模型把 max_tokens 全花在思考上时：正文为空且必须被显式标记。

    背景（2026-11-09 实测）：deepseek-flash 是推理模型，思考过程
    (reasoning_content) 与正文共用同一个 max_tokens 预算。长思考会把预算吃光，
    finish_reason 变成 length，正文一个 token 都没输出。

    修复前：done 帧只有 finishReason="length"，状态记 SUCCEEDED，
            前端渲染一个空气泡，用户看到「页面一片空白且没有任何报错」。
    修复后：done 帧带 truncated / emptyBody 两个标记，前端据此给可操作提示。
    """
    llm = FakeLlm([[
        # 只有思考，没有正文
        LlmDelta(reasoning="先分析题意，再拆解成若干步骤……这需要很长的推理"),
        LlmDelta(finish_reason="length",
                 usage={"prompt_tokens": 20, "completion_tokens": 1024,
                        "total_tokens": 1044,
                        "completion_tokens_details": {"reasoning_tokens": 1024}}),
    ]])
    events = await collect(build_request(), llm)

    done = events[-1]["data"]
    assert done["finishReason"] == "length"
    assert done["truncated"] is True, "被 max_tokens 截断必须标记 truncated"
    assert done["emptyBody"] is True, "正文为空必须标记 emptyBody，否则前端只能空气泡"
    # 思考 token 要如实记账，否则排查时看不出「钱花在思考上」
    assert done["reasoningTokens"] == 1024


@pytest.mark.asyncio
async def test_length_finish_with_partial_body_is_flagged_but_not_empty():
    """截断但已有部分正文：标记 truncated，但不能说成「完全没内容」。"""
    llm = FakeLlm([[
        LlmDelta(content="这是回答的前半段"),
        LlmDelta(finish_reason="length",
                 usage={"prompt_tokens": 10, "completion_tokens": 512,
                        "total_tokens": 522}),
    ]])
    events = await collect(build_request(), llm)

    done = events[-1]["data"]
    assert done["truncated"] is True
    assert done["emptyBody"] is False, "有正文时不该报「未产出正文」"


@pytest.mark.asyncio
async def test_normal_stop_is_not_marked_truncated():
    """对照用例：正常结束不能被误标成截断（防止修复过度，把正常回答也报警）。"""
    llm = FakeLlm([[
        LlmDelta(content="完整回答"),
        LlmDelta(finish_reason="stop",
                 usage={"prompt_tokens": 10, "completion_tokens": 8, "total_tokens": 18}),
    ]])
    events = await collect(build_request(), llm)

    done = events[-1]["data"]
    assert done["finishReason"] == "stop"
    assert done["truncated"] is False
    assert done["emptyBody"] is False

@pytest.mark.asyncio
async def test_tiny_max_tokens_is_raised_to_protect_body():
    """推理模型的思考与正文共用预算：配置过小时必须抬到最小预算。

    背景（2026-11-09 实测）：某个 Agent 的 agent_version.max_tokens 被配成 1024，
    而 deepseek-flash 是推理模型，长推理会把 1024 全花在 reasoning_content 上，
    finish_reason 变成 length、正文零输出，页面一片空白且系统记 SUCCEEDED。
    """
    llm = FakeLlm([[LlmDelta(content="ok", finish_reason="stop")]])
    req = build_request()
    req.context.agent_config.max_tokens = 128

    await collect(req, llm)

    # 实际下发给模型的预算必须被抬起
    assert llm.calls[0]["max_tokens"] == runtime_module.MIN_OUTPUT_BUDGET


@pytest.mark.asyncio
async def test_normal_max_tokens_is_not_changed():
    """对照：预算足够时不得改动用户配置（防止修复过度）。"""
    llm = FakeLlm([[LlmDelta(content="ok", finish_reason="stop")]])
    req = build_request()
    req.context.agent_config.max_tokens = 8192

    await collect(req, llm)

    assert llm.calls[0]["max_tokens"] == 8192


@pytest.mark.asyncio
async def test_unset_max_tokens_stays_unset():
    """未配置 max_tokens 时继续沿用上游默认值，不擅自指定。"""
    llm = FakeLlm([[LlmDelta(content="ok", finish_reason="stop")]])
    req = build_request()
    req.context.agent_config.max_tokens = None

    await collect(req, llm)

    assert llm.calls[0]["max_tokens"] is None
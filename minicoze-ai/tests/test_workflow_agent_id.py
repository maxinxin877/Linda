"""工作流调用必须带 agentId。

背景：核心 C 的 ``/workflows/run`` 把 ``agentId`` 当**执行版本开关**用
（``WorkflowServiceImpl.resolveGraphForRun``）：有值跑最新发布快照，
空值跑草稿。早先 Python 侧刻意不发，理由是「``workflow_run`` 表没这列」——
那个理由只对了一半，字段不落库但决定跑哪份画布。

漏发的真实后果：用户改了草稿没发布，线上 Agent 立刻跟着变，且没有版本可回溯。
这类「不报错但功能失效」最难发现，所以这里钉的是**真正发出去的 payload**，
不是桩有没有收到参数。
"""

from __future__ import annotations

from typing import Any, Dict

import pytest

from app.client import tool as tool_module
from app.client.tool import WorkflowClient


class _Captured:
    """截获 ``_post`` 的 payload，避免真发 HTTP。"""

    def __init__(self) -> None:
        self.payload: Dict[str, Any] = {}

    async def __call__(self, url: str, payload: Dict[str, Any], **_kwargs) -> Dict[str, Any]:
        self.payload = payload
        return {"runId": "1", "success": True, "result": {}}


@pytest.fixture
def captured(monkeypatch) -> _Captured:
    cap = _Captured()
    monkeypatch.setattr(WorkflowClient, "_post", cap)
    return cap


@pytest.mark.asyncio
async def test_agent_id_is_sent_as_string(captured: _Captured):
    """有 agent 时必须出现在 payload 里，且是字符串（对齐 DTO 的 String agentId）。"""
    client = WorkflowClient()
    await client.run(workflow_id=100, tool_call_id="call_1",
                     input_params={"input": "x"}, agent_id=7)

    assert captured.payload["agentId"] == "7", (
        f"agentId 没发或类型不对，Agent 会永远跑草稿：{captured.payload}")
    assert isinstance(captured.payload["agentId"], str), (
        "agentId 必须是字符串：核心 C 的 DTO 声明为 String，发 int 一旦对面收紧类型就静默失效")


@pytest.mark.asyncio
async def test_without_agent_id_key_is_absent(captured: _Captured):
    """没有 agent 上下文时不硬塞空串：空串在 Java 侧 isBlank，等同没传。"""
    client = WorkflowClient()
    await client.run(workflow_id=100, tool_call_id="call_1", input_params={})

    assert "agentId" not in captured.payload, (
        f"没有 agent 时不该出现 agentId 键（会被误读为「有值但为空」）：{captured.payload}")


@pytest.mark.asyncio
async def test_existing_fields_still_sent(captured: _Captured):
    """加字段不能挤掉原有字段 —— 尤其 workflowId 走数值、messageId 走数值。"""
    client = WorkflowClient()
    await client.run(workflow_id=100, tool_call_id="call_1",
                     input_params={"input": "x"}, message_id=11, agent_id=7)

    assert captured.payload["workflowId"] == 100
    assert captured.payload["toolCallId"] == "call_1"
    assert captured.payload["inputParams"] == {"input": "x"}
    assert captured.payload["messageId"] == 11


@pytest.mark.asyncio
async def test_runtime_passes_agent_id_to_workflow_client(monkeypatch):
    """端到端接线：ToolExecutor 必须把自身的 agent_id 一路传到 WorkflowClient.run。

    这是第二个层次：上面三条保证「run 会发」，这条保证「调用方真的给了」。
    缺了这条，run 签名再对，实际仍是 None。
    """
    from app.agent.schema import AgentConfig, AgentRuntimeContext, AgentTool
    from app.agent.tools import ToolExecutor

    seen: Dict[str, Any] = {}

    class _StubClient:
        async def run(self, **kwargs):
            seen.update(kwargs)
            return {"success": True, "result": {"ok": 1}}

        async def aclose(self):
            pass

    monkeypatch.setattr(tool_module, "WorkflowClient", _StubClient)

    executor = ToolExecutor(
        config=AgentConfig(),
        context=AgentRuntimeContext(),
        agent_id=42,
    )
    spec = AgentTool(name="__workflow__demo", description="", parameters={}, refId=100)
    await executor._run_external_tool("__workflow__demo", {"input": "x"},
                                      {"__workflow__demo": spec}, "call_1")

    assert seen.get("agent_id") == 42, (
        f"agent_id 没从执行器传到客户端，Agent 仍会跑草稿：{seen}")
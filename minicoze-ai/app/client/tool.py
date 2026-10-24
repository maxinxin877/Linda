"""回调 Java 执行工具的客户端（插件 / 工作流各一个 client）。

执行器归各模块：插件在核心 F、工作流在核心 C，都在 Java 侧；
Python 只做编排（决定调哪个工具），不实现任何工具逻辑。

**为什么是两个 client**：核心 F 与核心 C 各自定义了独立的运行时接口，
接口路径、入参、返回结构（``toolCallId``/``data`` vs ``runId``/``result``）、
落库时序都不同，合并会让两个 ID 都无处安放。

🔴 **路径严格对齐队友文档，不加 ``/internal`` 前缀**：
插件 ``POST /api/tools/{toolName}/invoke``（核心 F v0.3 §分组2-6）、
工作流 ``POST /api/workflows/run``（核心 C §三-1）。
队友会按文档实现，加前缀就会打到一个不存在的地址。

工具名编码（Java 侧规则）：插件 ``${plugin.code}__${tool.code}``；
工作流 ``__workflow__${workflow.code}``（一期无版本表，code 全局唯一）。

⚠️ Python **不解析**插件前缀做路由，只原样回传——前缀规则是 Java 侧约定。
工作流前缀需要识别，但**只用于选 client**，``workflow.code`` 本身原样回传。

鉴权走 ``X-Service-Token``（核心 F/C 的接口是「正式业务调用」，
按文档用 JWT，但核心 E 按方案 A 不能携带用户 JWT，故走服务间令牌）；
``X-Trace-Id`` 只透传不生成，Java 侧用 traceId 反查 ``agent_trace.user_id``。

✅ 不带用户身份不影响落库：``plugin_invocation`` 与 ``workflow_run`` 两张流水表
**都没有** ``created_by`` / ``user_id``，身份靠 ``trace_id`` / ``tool_call_id`` /
``message_id`` 关联对话。
"""

from __future__ import annotations

import logging
from typing import Any, Dict, List, Optional
from urllib.parse import quote

import httpx

from app.client.knowledge import java_url
from app.core.config import settings
from app.core.trace import HEADER, TraceAsyncClient, current_trace_id

logger = logging.getLogger("minicoze-ai.client.tool")

__all__ = [
    "ToolExecutionUnavailable",
    "PluginClient",
    "WorkflowClient",
    "WORKFLOW_PREFIX",
    "is_workflow_tool",
    "split_workflow_code",
    "SERVICE_TOKEN_HEADER",
]

#: 内部通道令牌头，与 Java 侧 TraceConstants.SERVICE_TOKEN_HEADER 一致
SERVICE_TOKEN_HEADER = "X-Service-Token"

#: 工作流工具名前缀
WORKFLOW_PREFIX = "__workflow__"

#: 插件工具名分隔符
PLUGIN_SEPARATOR = "__"

#: 插件执行接口路径前缀（不含 context-path，由 :func:`java_url` 统一拼接）。
#: 🔴 toolName 走**路径**而非请求体（2026-10-20 团队定案，对齐核心 F 文档）。
#: 🔴 路径**不带** ``/internal`` 前缀：核心 F 文档已定稿
#:    ``POST /api/tools/{toolName}/invoke``，队友会按文档实现，
#:    加前缀会导致 Python 回调打到一个不存在的地址。
PLUGIN_INVOKE_PATH_PREFIX = "/tools/"

#: 工作流运行接口路径（不含 context-path），对齐核心 C 文档 ``POST /api/workflows/run``
WORKFLOW_RUN_PATH = "/workflows/run"


class ToolExecutionUnavailable(RuntimeError):
    """Java 侧工具执行不可用（连接失败、超时、非 2xx、响应异常）。

    ⚠️ 与「工具执行了但失败」严格区分：后者是正常结果（``success=false``），
    会作为 tool_result 回灌给模型；本异常代表「工具根本没跑起来」。
    """


def is_workflow_tool(tool_name: str) -> bool:
    """是否工作流工具。前缀匹配，与 Java 侧 {@code PluginToolServiceImpl} 同规则。"""
    return bool(tool_name) and tool_name.startswith(WORKFLOW_PREFIX)


def split_workflow_code(tool_name: str) -> str:
    """从 ``__workflow__${code}`` 取出 ``code``。

    🔴 只用于**选 client**——code→id 的换算由 Java 查库完成（Python 不查库）。
    """
    if not is_workflow_tool(tool_name):
        raise ValueError(f"不是工作流工具名: {tool_name}")
    return tool_name[len(WORKFLOW_PREFIX):]


def _build_headers() -> Dict[str, str]:
    """构造回调 Java 的请求头。

    与 :func:`app.client.knowledge.build_headers` 同源同字段——刻意不各自拼头，
    绕过它就等于绕过整条 trace 链路与内部鉴权。
    """
    headers: Dict[str, str] = {"Content-Type": "application/json"}
    if settings.agent_internal_token:
        headers[SERVICE_TOKEN_HEADER] = settings.agent_internal_token

    trace_id = current_trace_id()
    if trace_id:
        headers[HEADER] = trace_id
    else:
        # 只告警不阻断：工具失败不该让整轮对话失败。这条 WARNING 的价值
        # 在于标记「Java→Python 的 trace 在此断开」。
        logger.warning("[tool] 当前无 trace_id，回调 Java 时不带 %s —— 链路在此断开", HEADER)
    return headers


def _unwrap_envelope(response: httpx.Response, *, what: str) -> Dict[str, Any]:
    """校验响应并解出 {@code data}。

    🔴 必须按统一信封 {@code {code,message,data,traceId}} 解析。审计 B2 实测：
    Java 曾返回裸对象，这里 ``code`` 拿到 ``None`` 被判为通过、``data`` 恒为
    ``None`` → **工具结果 100% 静默丢失**，模型收到空对象却看不到 error。

    所以显式区分：``code`` 键不存在 → 契约破坏，抛异常；``code != 0`` → 业务失败。
    """
    try:
        body = response.json()
    except ValueError as exc:
        raise ToolExecutionUnavailable(
            f"{what}响应非 JSON: {response.text[:200]}") from exc

    if not isinstance(body, dict):
        raise ToolExecutionUnavailable(f"{what}响应不是 JSON 对象: {response.text[:200]}")

    if "code" not in body:
        raise ToolExecutionUnavailable(
            f"{what}响应缺少统一信封的 code 字段（契约破坏）: {response.text[:200]}")

    code = body.get("code")
    if code != 0:
        raise ToolExecutionUnavailable(
            f"{what}业务失败 code={code} message={body.get('message')}")

    data = body.get("data")
    return data if isinstance(data, dict) else {}


class _BaseToolClient(TraceAsyncClient):
    """插件 / 工作流客户端的共同基类：构造、鉴权、错误翻译。"""

    #: 用于日志的客户端名
    client_name = "tool"

    def __init__(self, *, timeout: Optional[float] = None, **kwargs: Any) -> None:
        # **kwargs 透传给 httpx.AsyncClient（如 transport=），测试用 MockTransport
        # 注入假响应时不需要改生产代码。
        super().__init__(
            base_url=settings.java_base_url,
            timeout=timeout if timeout is not None else settings.timeout_seconds,
            client_name=self.client_name,
            **kwargs,
        )

    async def _post(self, url: str, payload: Dict[str, Any], *, what: str) -> Dict[str, Any]:
        """发起回调并把失败翻译成 :class:`ToolExecutionUnavailable`。

        失败分两类，对调用方意义完全不同：
          - 网络/HTTP 层（非 2xx）→ 抛异常，代表「工具根本没跑起来」；
          - 业务层（``success=false``）→ 正常返回，代表「工具跑了但失败」。
        """
        try:
            response = await self.post(url, json=payload, headers=_build_headers())
        except httpx.TimeoutException as exc:
            raise ToolExecutionUnavailable(f"{what}超时: {exc}") from exc
        except httpx.HTTPError as exc:
            raise ToolExecutionUnavailable(f"{what}请求失败: {exc}") from exc

        if response.status_code >= 400:
            raise ToolExecutionUnavailable(
                f"{what}返回 HTTP {response.status_code}: {response.text[:200]}")

        return _unwrap_envelope(response, what=what)


class PluginClient(_BaseToolClient):
    """插件工具执行客户端（核心 F）。

    接口：``POST /api/tools/{toolName}/invoke``，
    body ``{agentId, toolCallId, args}``（对齐核心 F 文档 §分组2-6）。
    """

    client_name = "plugin"

    async def invoke(self, *, tool_name: str, agent_id: Optional[int],
                     tool_call_id: str, args: Dict[str, Any]) -> Dict[str, Any]:
        """执行一个插件工具。

        Args:
            tool_name:    编码后的插件工具名（``${plugin.code}__${tool.code}``）
            agent_id:     归属 Agent（``plugin_invocation.agent_id`` NOT NULL）。
                           🔴 BIGINT，用数值承载
            tool_call_id: 模型生成的调用 ID（``plugin_invocation.tool_call_id`` NOT NULL）
            args:         参数（来自 LLM function calling，已解析成 dict）

        Returns:
            ``data`` 内容，形状 ``{toolCallId, success, data, error, durationMs}``。

        Raises:
            ToolExecutionUnavailable: 工具根本没跑起来（网络/鉴权/非 2xx/契约破坏）。
        """
        if not tool_name or not tool_name.strip():
            raise ToolExecutionUnavailable("工具名为空")
        if not agent_id:
            # 不静默放过：agentId 是 NOT NULL 列，缺了会在核心 F 插流水时炸，
            # 且错误现场离这里很远。
            raise ToolExecutionUnavailable("agentId 为空，无法归属调用流水")

        # 🔴 toolName 走路径，需 URL 编码（工具名含 __ 与可能的非 ASCII）
        url = java_url(f"{PLUGIN_INVOKE_PATH_PREFIX}{quote(tool_name, safe='')}/invoke")
        payload = {
            # 🔴 agentId 是 BIGINT，用数值承载（DB 层是 BIGINT，团队已对齐口径）
            "agentId": int(agent_id),
            "toolCallId": tool_call_id,
            "args": args or {},
        }

        logger.info("[plugin] 执行插件工具 toolName=%s agentId=%s toolCallId=%s argKeys=%s",
                    tool_name, agent_id, tool_call_id, list((args or {}).keys()))

        return await self._post(url, payload, what="插件执行")


class WorkflowClient(_BaseToolClient):
    """工作流运行客户端（核心 C）。

    接口：``POST /api/workflows/run``，
    body ``{agentId, workflowId, toolCallId, messageId, inputParams}``。
    """

    client_name = "workflow"

    async def run(self, *, workflow_id: int, agent_id: Optional[int],
                  tool_call_id: str, input_params: Dict[str, Any],
                  message_id: Optional[int] = None) -> Dict[str, Any]:
        """运行一个工作流。

        Args:
            workflow_id:  工作流 ID（雪花，BIGINT）。🔴 是 ``workflow.id`` 不是 code——
                           code 只是工具名后缀，对面按 id 查
            agent_id:     归属 Agent（BIGINT）
            tool_call_id: 配对 tool_call/tool_result 的调用 ID
            input_params: 工作流输入参数
            message_id:   关联对话消息 ID（可选，用于历史回放定位）

        Returns:
            ``data`` 内容，形状 ``{runId, success, result}``。
        """
        if not workflow_id or not workflow_id.strip():
            raise ToolExecutionUnavailable("workflowId 为空")
        if not agent_id:
            raise ToolExecutionUnavailable("agentId 为空，无法归属运行流水")

        url = java_url(WORKFLOW_RUN_PATH)
        payload: Dict[str, Any] = {
            # 🔴 agentId / workflowId 都是 BIGINT，用数值承载
            "agentId": int(agent_id),
            "workflowId": int(workflow_id),
            "toolCallId": tool_call_id,
            "inputParams": input_params or {},
        }
        # messageId 可空：文档标注为「否」，仅用于历史回放定位
        if message_id:
            payload["messageId"] = int(message_id)

        logger.info("[workflow] 运行工作流 workflowId=%s agentId=%s toolCallId=%s argKeys=%s",
                    workflow_id, agent_id, tool_call_id, list((input_params or {}).keys()))

        return await self._post(url, payload, what="工作流运行")

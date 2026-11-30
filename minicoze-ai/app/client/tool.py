"""回调 Java 执行工具的客户端（插件 / 工作流各一个 client）。

执行器归各模块：插件在核心 F、工作流在核心 C，都在 Java 侧；
Python 只做编排（决定调哪个工具），不实现任何工具逻辑。

**为什么是两个 client**：核心 F 与核心 C 各自定义了独立的运行时接口，
接口路径、入参、返回结构（``toolCallId``/``data`` vs ``runId``/``result``）、
落库时序都不同，合并会让两个 ID 都无处安放。

🔴 **路径严格对齐队友实现，不加 ``/internal`` 前缀**：
插件 ``POST /api/tools/{pluginId}/{toolCode}/invoke``（核心 F）、
工作流 ``POST /api/workflows/run``（核心 C §三-1）。
加前缀就会打到一个不存在的地址。

工具名编码（Java 侧规则）：插件 ``${plugin.code}__${tool.code}``；
工作流 ``__workflow__${workflow.code}``（一期无版本表，code 全局唯一）。

⚠️ Python **不解析**插件前缀做路由，只原样回传——前缀规则是 Java 侧约定。
工作流前缀需要识别，但**只用于选 client**，``workflow.code`` 本身原样回传。

🔴 **pluginId / workflowId 都来自 Java 下发的 ``refId``**，Python 不查库也不从
工具名推导——``plugin.id`` 与 ``workflow.id`` 是雪花主键，工具名里没有它们。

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
    "PLUGIN_SEPARATOR",
    "is_workflow_tool",
    "split_workflow_code",
    "plugin_tool_code",
    "SERVICE_TOKEN_HEADER",
]

#: 内部通道令牌头，与 Java 侧 TraceConstants.SERVICE_TOKEN_HEADER 一致
SERVICE_TOKEN_HEADER = "X-Service-Token"

#: 工作流工具名前缀
WORKFLOW_PREFIX = "__workflow__"

#: 插件工具名分隔符。Java 侧拼给模型的工具名是 ``${plugin.code}__${tool.code}``，
#: 但核心 F 的 invoke **按 ``plugin_tool.code`` 定位工具**，
#: 所以发出去之前必须剥掉 ``${plugin.code}__`` 前缀。
PLUGIN_SEPARATOR = "__"

#: 插件执行接口路径模板（不含 context-path，由 :func:`java_url` 统一拼接）。
#: 🔴 2026-10-25 核心 F 将路径改为 ``{pluginId}/{toolCode}`` 两级：
#: ``POST /api/tools/{pluginId}/{toolCode}/invoke``。
#: 用 pluginId 而非 pluginCode，是为了让核心 F 能**唯一定位**工具——
#: ``plugin_tool`` 的唯一约束是 ``UNIQUE (plugin_id, code)``，code 只在插件内唯一，
#: 两个插件各有一个 ``echo`` 时按裸 code 查会命中多行（此前审查报告 Q2 的问题）。
PLUGIN_INVOKE_PATH_TEMPLATE = "/tools/{plugin_id}/{tool_code}/invoke"

#: 工作流运行接口路径（不含 context-path），对齐核心 C 文档 ``POST /api/workflows/run``
WORKFLOW_RUN_PATH = "/workflows/run"


class ToolExecutionUnavailable(RuntimeError):
    """Java 侧工具执行不可用（连接失败、超时、非 2xx、响应异常）。

    ⚠️ 与「工具执行了但失败」严格区分：后者是正常结果（``success=false``），
    会作为 tool_result 回灌给模型；本异常代表「工具根本没跑起来」。
    """


def is_workflow_tool(tool_name: str) -> bool:
    """是否工作流工具。前缀匹配，与 Java 侧 ``AgentConfigServiceImpl.WORKFLOW_PREFIX`` 同规则。"""
    return bool(tool_name) and tool_name.startswith(WORKFLOW_PREFIX)


def split_workflow_code(tool_name: str) -> str:
    """从 ``__workflow__${code}`` 取出 ``code``。

    🔴 只用于**选 client**——code→id 的换算由 Java 查库完成（Python 不查库）。
    """
    if not is_workflow_tool(tool_name):
        raise ValueError(f"不是工作流工具名: {tool_name}")
    return tool_name[len(WORKFLOW_PREFIX):]


def plugin_tool_code(tool_name: str, plugin_code: Optional[str] = None) -> str:
    """从 ``${plugin.code}__${tool.code}`` 取出**工具侧认的** ``tool.code``。

    模型看到的工具名是带插件前缀的（保证跨插件不重名），但核心 F 的 invoke
    路径里放的是**裸 ``plugin_tool.code``**，直接把编码名发过去会命中 0 行。

    🔴 优先按 ``plugin_code`` 精确剥离（Java 现在会下发它）。

    V1.5.8 之后 ``plugin.code`` 与 ``tool.code`` 都不含 ``__``，
    完整名形如 ``weather__get_weather``，盲切第一个分隔符也能得到正确结果。
    但精确剥离仍要保留：数据库约束只能挡住新写入，挡不住没跑迁移的环境，
    也挡不住历史数据。历史上 ``math__calculator__math__calculator`` 这种
    双前缀名，盲切会得到 ``calculator__math__calculator``，
    核心 F 按 (plugin_id, code) 查不到该工具 → 404，而且这条失败连
    plugin_invocation 都写不进去（异常早于 insert），用户只能看到一片空白。

    兼容分支（未下发 plugin_code 时）仍按第一个分隔符切。
    """
    if not tool_name:
        return tool_name
    if PLUGIN_SEPARATOR not in tool_name:
        return tool_name

    if plugin_code:
        prefix = plugin_code + PLUGIN_SEPARATOR
        if tool_name.startswith(prefix):
            # 剥掉已知前缀，剩下的一定是 tool.code（哪怕它自身含 __）
            remainder = tool_name[len(prefix):]
            if remainder:
                return remainder
        else:
            # 名字与下发的 plugin_code 不匹配：说明 Java 侧拼名与 metadata 不一致，
            # 记日志而不是静默按错误规则切——否则又会变成「查不到工具」的 404。
            logger.warning(
                "[tool] 工具名与 pluginCode 前缀不符，退回按分隔符切 "
                "toolName=%s pluginCode=%s", tool_name, plugin_code,
            )

    return tool_name.split(PLUGIN_SEPARATOR, 1)[1]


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
        #
        # 默认复用进程级共享 transport：调用方是「每次请求新建一个客户端」，
        # 不共享就等于每次重新 TCP + TLS 握手（本机实测 60-70ms）。
        # 显式传 transport 时以传入为准（测试用 MockTransport）。
        from app.core.http_pool import shared_transport

        if "transport" not in kwargs:
            kwargs["transport"] = shared_transport()
            # 🔴 标记 transport 是借来的：aclose() 只关自己、不关共享池。
            #    实测不这么做的话，任何一个 client 关闭都会让其它并发请求
            #    立刻 ConnectError —— 共享池是进程级的，不属于单个请求。
            self._owns_transport = False
        else:
            self._owns_transport = True
        super().__init__(
            base_url=settings.java_base_url,
            timeout=timeout if timeout is not None else settings.timeout_seconds,
            client_name=self.client_name,
            **kwargs,
        )

    async def aclose(self) -> None:
        """关闭本客户端。

        transport 是共享的（见 __init__）时不能连带关闭：共享池属于进程，
        任何一次工具调用结束就把它关掉，会让其它并发对话立刻报 ConnectError
        （实测：共用同一 transport 的另一个 client 在第一个 aclose 后立刻
        TransportError: ConnectError）。这里只释放本 client 自己的连接引用，
        把池留给进程生命周期，由 http_pool.close_shared_transport 统一收尾。
        """
        if self._owns_transport:
            await super().aclose()
            return
        # 借用共享 transport：不调用 super().aclose()，它内部会关掉 transport。
        # 本 client 没有自建连接池，无需额外清理。
        return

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

    接口：``POST /api/tools/{pluginId}/{toolCode}/invoke``，
    body ``{agentId, toolCallId, messageId, args}``。

    🔴 ``messageId`` 只做透传：由 Java 的 ``AgentRuntimeContext.userMessageId``
    下发，用于让核心 F 回填 ``plugin_invocation.message_id``（历史回放锚点）。
    Python 不解释、不落库。可空——老版本 Java 不传时该列落 null，与改造前一致。
    🔴 是 **user** 消息 id：流水要回答「哪一轮提问触发了这次调用」。

    🔴 **路径里的 ``{toolCode}`` 是裸 ``plugin_tool.code``，不是编码名**：
    把 ``${plugin.code}__${tool.code}`` 整个发过去会命中 0 行。
    见 :func:`plugin_tool_code`。

    🔴 **``{pluginId}`` 只能来自 Java 下发的 ``refId``**：它是雪花主键，
    工具名里没有，Python 也不查库，凭空推导不出来。
    """

    client_name = "plugin"

    async def invoke(self, *, tool_name: str, plugin_id: int,
                     agent_id: Optional[int], tool_call_id: str,
                     args: Dict[str, Any],
                     message_id: Optional[int] = None,
                     plugin_code: Optional[str] = None) -> Dict[str, Any]:
        """执行一个插件工具。

        Args:
            tool_name:    模型看到的工具名（``${plugin.code}__${tool.code}``）。
                          本方法内部剥前缀，只把 ``tool.code`` 放进 URL。
            plugin_id:    所属插件（``plugin.id``，雪花）。🔴 来自
                          ``AgentTool.refId``，是 invoke 路径的第一级
            agent_id:     归属 Agent（``plugin_invocation.agent_id`` NOT NULL）。
                          🔴 BIGINT，用数值承载
            tool_call_id: 模型生成的调用 ID（``plugin_invocation.tool_call_id`` NOT NULL）
            args:         参数（来自 LLM function calling，已解析成 dict）
            message_id:   本轮 user 消息 ID（``plugin_invocation.message_id``）。
                          🔴 只透传，落库归核心 F。可空：老版本 Java 不传该字段，
                          此时核心 F 该列将为 null（与改造前行为一致，不至于失败）。

        Returns:
            ``data`` 内容，形状 ``{toolCallId, success, data, error, durationMs}``。

        Raises:
            ToolExecutionUnavailable: 工具根本没跑起来（网络/鉴权/非 2xx/契约破坏）。
        """
        if not tool_name or not tool_name.strip():
            raise ToolExecutionUnavailable("工具名为空")
        if not plugin_id:
            # 不静默放过：路径第一级就是 pluginId，缺了必然 404 且现场离这里很远
            raise ToolExecutionUnavailable(
                f"pluginId 为空（缺 AgentTool.refId），无法定位插件: {tool_name}")
        if not agent_id:
            # 不静默放过：agentId 是 NOT NULL 列，缺了会在核心 F 插流水时炸，
            # 且错误现场离这里很远。
            raise ToolExecutionUnavailable("agentId 为空，无法归属调用流水")

        # 🔴 路径用**裸 tool.code**（核心 F 按 code 定位），不是模型看到的编码名。
        #    传 plugin_code 让它精确剥前缀：内置插件的 plugin.code 与 tool.code
        #    相同（math__calculator），盲切第一个 __ 会得到错误结果。
        tool_code = plugin_tool_code(tool_name, plugin_code)
        if not tool_code:
            raise ToolExecutionUnavailable(f"工具名无法解析出 tool.code: {tool_name}")

        # 🔴 两段路径参数都要 URL 编码（code 可能含非 ASCII）
        url = java_url(PLUGIN_INVOKE_PATH_TEMPLATE.format(
            plugin_id=int(plugin_id), tool_code=quote(tool_code, safe="")))
        payload = {
            # 🔴 agentId 是 BIGINT，用数值承载（DB 层是 BIGINT，团队已对齐口径）
            "agentId": int(agent_id),
            "toolCallId": tool_call_id,
            "args": args or {},
        }

        # messageId 可空：老版本 Java 不传时保持原行为（该列落 null），不能因此报错
        if message_id:
            payload["messageId"] = int(message_id)

        logger.info("[plugin] 执行插件工具 toolName=%s pluginId=%s toolCode=%s agentId=%s "
                    "toolCallId=%s messageId=%s argKeys=%s",
                    tool_name, plugin_id, tool_code, agent_id, tool_call_id, message_id,
                    list((args or {}).keys()))

        return await self._post(url, payload, what="插件执行")


class WorkflowClient(_BaseToolClient):
    """工作流运行客户端（核心 C）。

    接口：``POST /api/workflows/run``，
    body ``{workflowId, toolCallId, messageId, inputParams, agentId}``。

    agentId 必须发，而且它**不是审计字段** —— 核心 C 用它选执行版本：
    有值跑最新发布快照（``workflow_version``），空值跑草稿。

    早先这里刻意不发，理由是「``workflow_run`` 表没有 ``agent_id`` 列，
    传了会被 Jackson 静默丢弃」。那个理由只对了一半：表确实没这列，
    但字段本身是给执行引擎用的（``WorkflowServiceImpl.resolveGraphForRun``），
    不落库。漏发它的真实后果是「发布对 Agent 完全无效」：
    用户改了草稿没发布，线上 Agent 立刻跟着变，且没有任何版本可回溯。

    「哪个 Agent 跑的」这件事仍然由 ``trace_id`` 反查核心 E 的 ``agent_trace``
    得到；agentId 在这里只承担选择版本这一个职责。
    """

    client_name = "workflow"

    async def run(self, *, workflow_id: int, tool_call_id: str,
                  input_params: Dict[str, Any], version_no: Optional[int] = None,
                  message_id: Optional[int] = None,
                  agent_id: Optional[int] = None) -> Dict[str, Any]:
        """运行一个工作流。

        Args:
            workflow_id:  工作流 ID（雪花，BIGINT）。🔴 是 ``workflow.id`` 不是 code——
                           code 只是工具名后缀，对面按 id 查
            tool_call_id: 配对 tool_call/tool_result 的调用 ID
            input_params: 工作流输入参数
            message_id:   关联的 user 消息 ID（本轮提问，可选，用于历史回放定位）
            agent_id:     调用方 Agent id（可选）。有值才走发布快照，
                           空值核心 C 会跑草稿并打一条降级 warn

        Returns:
            ``data`` 内容，形状 ``{runId, success, result}``。
        """
        # 🔴 workflow_id 是 int：判空用真值判断即可，不能调 .strip()
        #    （int 没有该方法，历史代码在此抛过 AttributeError）
        if not workflow_id:
            raise ToolExecutionUnavailable("workflowId 为空")

        url = java_url(WORKFLOW_RUN_PATH)
        payload: Dict[str, Any] = {
            # 🔴 workflowId 是 BIGINT，用数值承载
            "workflowId": int(workflow_id),
            "toolCallId": tool_call_id,
            "inputParams": input_params or {},
        }
        if version_no is not None:
            payload["versionNo"] = int(version_no)
        # messageId 可空：文档标注为「否」，仅用于历史回放定位
        if message_id:
            payload["messageId"] = int(message_id)
        # 🔴 agentId 用字符串承载：核心 C 的 RunWorkflowRequestDTO.agentId 是 String，
        #    只会判空（isBlank）不做数值解析。发 int 也能过 Jackson，但与 DTO 声明不符，
        #    一旦对面改成严格类型就是一处静默失效。
        if agent_id:
            payload["agentId"] = str(agent_id)

        logger.info("[workflow] 运行工作流 workflowId=%s toolCallId=%s agentId=%s argKeys=%s",
                    workflow_id, tool_call_id, agent_id, list((input_params or {}).keys()))

        return await self._post(url, payload, what="工作流运行")

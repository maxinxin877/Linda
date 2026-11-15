"""回调 Java 的 HTTP 客户端（知识库检索）。

架构前提：工具执行、知识库检索、工作流执行全在 Java，Python 只做 Agent 编排，
本模块处于 Python → Java 反向调用链路上。

🔴 **只带 ``X-Trace-Id``，绝不携带 ``X-User-Id``**：Python 执行 LLM 指令，
入参部分来自不可信的用户输入，把用户身份交给它管理等于交给一个可能被
Prompt Injection 操纵的组件。Java 侧用 traceId 反查 ``agent_trace.user_id``。

鉴权走 ``X-Service-Token``（服务间令牌），与 Java 侧 ``minicoze.internal.token`` 同源。
"""

from __future__ import annotations

import logging
from typing import Any, Dict, List, Optional, Union

import httpx

from app.core.config import settings
from app.core.trace import HEADER, TraceAsyncClient, current_trace_id, traced_client

logger = logging.getLogger("minicoze-ai.client.knowledge")

#: 内部通道令牌头，与 Java 侧 TraceConstants.SERVICE_TOKEN_HEADER 一致
#: （外部旧方案的 X-Agent-Token 已废弃，发旧名一律 401）。
SERVICE_TOKEN_HEADER = "X-Service-Token"


def java_url(path: str) -> str:
    """拼接 Java 的完整 URL —— 全项目**唯一**的拼接出口。

    base_url 与 path 都不含 context-path，在此合并一次；严禁别处手写 ``/api/...``，
    否则会拼出 ``/api/api/...`` 直接 404。
    """
    return f"{settings.java_base_url.rstrip('/')}{settings.java_context_path.rstrip('/')}{path}"

#: 检索路径。不含 context-path(/api)，由 :func:`java_url` 统一拼接。
#: 核心 B 把它注册在内部通道下（InternalAuthFilter 保护 /internal/**），
#: 少了 internal 段会被 Spring 直接判 404，而不是 401/40000。
KNOWLEDGE_RETRIEVE_PATH = "/internal/knowledge/retrieve"


class KnowledgeSearchUnavailable(RuntimeError):
    """Java 侧检索不可用（连接失败、超时、非 2xx、响应异常）。

    ⚠️ 与「检索不到内容」严格区分：后者是正常结果（空列表）。
    调用方要据此决定「降级继续回答」还是「向用户报错」。
    """


def build_headers(trace_id: Optional[str] = None) -> Dict[str, str]:
    """构造回调 Java 的请求头 —— **回调侧trace 回传的唯一出口**。

    🔴 后续新增工具执行 / 工作流执行的 client 时**必须复用本函数**，
    不要自己拼头 —— 绕过这里就等于绕过整条 trace 链路与内部鉴权。

    ``trace_id`` 为 ``None`` 时取当前上下文；无 traceId 时该键**不存在**而非空串。
    """
    headers: Dict[str, str] = {"Content-Type": "application/json"}

    if settings.agent_internal_token:
        headers[SERVICE_TOKEN_HEADER] = settings.agent_internal_token

    effective = trace_id or current_trace_id()
    if effective:
        headers[HEADER] = effective
    else:
        # 只告警不阻断：检索降级不该让整个对话失败。这条 WARNING 的价值
        # 在于标记「Java→Python 的 trace 在此断开」。
        logger.warning(
            "[knowledge] 当前无 trace_id，回调 Java 时不带 %s —— "
            "链路在此断开，检索降级但不阻断", HEADER,
        )

    return headers


class KnowledgeClient(TraceAsyncClient):
    """知识库检索客户端。

    继承 :class:`TraceAsyncClient` 以获得出站注入 + 响应读回比对
    （后者是「Java 有没有真传下来」唯一的运行时证据）。
    """

    def __init__(self, *, timeout: Optional[float] = None) -> None:
        # 与 PluginClient/WorkflowClient 同一口径：复用进程级共享 transport，
        # 并把「transport 是借来的」记下来，避免 aclose 时把共享池关掉。
        from app.core.http_pool import shared_transport

        self._owns_transport = False
        super().__init__(
            base_url=settings.java_base_url,
            timeout=timeout if timeout is not None else settings.timeout_seconds,
            client_name="knowledge",
            transport=shared_transport(),
        )

    async def aclose(self) -> None:
        """关闭本客户端，但不关闭共享 transport（池属于进程，不归单次请求）。"""
        return

    async def retrieve(self, *, query: str, agent_id: Optional[int] = None,
                       kb_ids: Optional[List[Union[int, str]]] = None,
                       top_k: Optional[int] = None,
                       conversation_id: Optional[int] = None) -> Dict[str, Any]:
        """调用核心 B 的检索接口。

        ``agent_id`` 与 ``kb_ids`` 二选一：不传 ``kb_ids`` 传 ``agent_id`` 时，
        Java 自动取该 Agent 全部 enabled 绑定库（这是「LLM 自主选库」的基础）；
        传了 ``kb_ids`` 才JOIN 绑定表。``top_k`` 多库时为跨库全局截断后的条数。

        🔴 ``conversation_id`` 与 traceId 是**两个独立通道**（RAG 文档 §2.12
        「Header X-Trace-Id 写 trace_id；body.conversationId 写 conversation_id，
        双通道各干各的」）：前者用于排查链路，后者用于把检索流水对账到具体对话 run。

        🔴 **id 一律按数值下发**（``agentId`` / ``kbIds`` / ``conversationId``）：
        这四个 ID 在 DB 层都是 BIGINT（团队已对齐口径），用数值承载。
        内部链路不过浏览器，不存在 JS 大数精度问题；转成字符串反而让
        对面 Controller 收 ``Long`` 时要再解析一次。

        任何非业务性失败都抛 :class:`KnowledgeSearchUnavailable`。
        """
        if not query or not query.strip():
            # 参数问题不该打 Java，本地拦下即可
            raise KnowledgeSearchUnavailable("检索词为空")

        payload: Dict[str, Any] = {"query": query}
        if kb_ids:
            payload["kbIds"] = [int(x) for x in kb_ids]
        elif agent_id:
            payload["agentId"] = int(agent_id)
        if top_k is not None:
            payload["topK"] = top_k
        if conversation_id:
            payload["conversationId"] = int(conversation_id)

        url = java_url(KNOWLEDGE_RETRIEVE_PATH)
        headers = build_headers()

        logger.info("[knowledge] 发起检索 query=%r agentId=%s kbIds=%s",
                    query[:50] if query else "", agent_id, kb_ids)

        try:
            response = await self.post(url, json=payload, headers=headers)
        except httpx.TimeoutException as exc:
            raise KnowledgeSearchUnavailable(f"检索超时: {exc}") from exc
        except httpx.HTTPError as exc:
            raise KnowledgeSearchUnavailable(f"检索请求失败: {exc}") from exc

        if response.status_code >= 400:
            raise KnowledgeSearchUnavailable(
                f"检索返回 HTTP {response.status_code}: {response.text[:200]}"
            )

        try:
            body = response.json()
        except ValueError as exc:
            raise KnowledgeSearchUnavailable(f"检索响应非 JSON: {response.text[:200]}") from exc

        if not isinstance(body, dict):
            raise KnowledgeSearchUnavailable(f"检索响应不是 JSON 对象: {response.text[:200]}")

        # 🔴 信封校验与 tool.py 的 _unwrap_envelope 同规则：
        #    「code 键不存在」= 对端返回了裸对象（契约破坏），必须抛异常。
        #    放行的话 body.get("code") 得 None → 判为成功 → data 恒为 None
        #    → 检索恒返回「0 条」，功能实质不通却没有任何报错（审计 B2 同款坑）。
        if "code" not in body:
            raise KnowledgeSearchUnavailable(
                f"检索响应缺少统一信封的 code 字段（契约破坏）: {response.text[:200]}")

        code = body.get("code")
        if code != 0:
            raise KnowledgeSearchUnavailable(
                f"检索业务失败 code={code} message={body.get('message')}"
            )

        logger.info("[knowledge] 检索完成 traceId=%s", response.headers.get(HEADER, "-"))
        return body
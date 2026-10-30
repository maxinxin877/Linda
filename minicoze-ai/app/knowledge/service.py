"""知识库检索门面：把 client 的协议细节翻译成语义化结果。

对 Agent 编排层（:mod:`app.agent.runtime`）只暴露 :func:`search_for_agent`，
返回可直接塞进上下文的结构，并把「检索不可用」翻译成可降级的空结果 ——
让编排层不必理解 Java 的响应格式。
"""

from __future__ import annotations

import logging
from typing import Any, Dict, List, Optional, Union

from app.client.knowledge import HEADER, KnowledgeClient, KnowledgeSearchUnavailable
from app.core.trace import current_trace_id

logger = logging.getLogger("minicoze-ai.knowledge")


async def search_for_agent(*, query: str, agent_id: Optional[int] = None,
                           kb_ids: Optional[List[Union[int, str]]] = None,
                           top_k: Optional[int] = None,
                           conversation_id: Optional[int] = None) -> Dict[str, Any]:
    """Agent 工具调用入口：检索知识库。

    与 :func:`search` 的差别：**不抛异常**，检索失败时返回空结果并记 WARNING。
    理由：知识库是「锦上添花」，检索不到不该让整个对话失败 ——
    模型仍可基于自身知识回答，用户体验上远好于直接报错。

    Args:
        query: 检索词。
        agent_id: 由 Agent 决定检索范围时传入（``agent.id``，BIGINT）。
        kb_ids: 显式指定知识库；与 ``agent_id`` 二选一。
            🔴 允许 int 或 str——来源是 Java 装配的 ``extra.kbIds``，
            而 Jackson 会把 Long 序列化成字符串。
        top_k: 返回条数。
        conversation_id: 业务会话 ID（``conversation.id``，BIGINT），透传写
            ``retrieve_trace.conversation_id``（RAG 文档 §2.12）。
            与 traceId 是两个通道：前者对账，后者排查。

    Returns:
        ``{"chunks": [...], "available": bool}``。
        ``available=False`` 表示检索链路不可用（区别于「检索到了但没有命中」）。
    """
    try:
        return await search(query=query, agent_id=agent_id, kb_ids=kb_ids,
                            top_k=top_k, conversation_id=conversation_id)
    except KnowledgeSearchUnavailable as exc:
        logger.warning(
            "[knowledge] 检索不可用，降级为空结果 traceId=%s reason=%s",
            current_trace_id() or "-", exc,
        )
        return {"chunks": [], "available": False}


async def search(*, query: str, agent_id: Optional[int] = None,
                 kb_ids: Optional[List[Union[int, str]]] = None,
                 top_k: Optional[int] = None,
                 conversation_id: Optional[int] = None) -> Dict[str, Any]:
    """直接检索，失败时抛 :class:`KnowledgeSearchUnavailable`。

    Returns:
        ``{"chunks": [...], "available": True}``。
        「检索到 0 条」是正常结果（``chunks`` 为空列表），不是异常。
    """
    client = KnowledgeClient()
    try:
        body = await client.retrieve(query=query, agent_id=agent_id,
                                     kb_ids=kb_ids, top_k=top_k,
                                     conversation_id=conversation_id)
    finally:
        # ⚠️ 必须关闭：httpx.AsyncClient 持有连接池，不关会漏连接。
        # 这里用 try/finally 而非 async with，因为 facade 的签名不暴露 client。
        await client.aclose()

    data = body.get("data") or {}

    # 🔴 命中数组字段名是 **hits**（RAG 文档 §2.11/§2.12 权威定义）。
    #    审计 m4：此前这里读的是 chunks / results，两个都不是文档字段名，
    #    导致**检索恒返回空列表** —— 功能实质不通但没有任何报错。
    #    多库时 hits 已由核心 B 按 distance 全局排序并截断，直接用。
    hits = data.get("hits") or []
    if not isinstance(hits, list):
        logger.warning("[knowledge] hits 字段不是数组，类型=%s", type(hits).__name__)
        hits = []

    return {"chunks": hits, "available": True}


def build_reference_events(chunks: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """把检索结果转成 ``reference`` 事件的载荷列表。

    ⚠️ 只做字段搬运，**不做展示格式化** —— 切片怎么显示归基础 C。
    这里唯一关心的是把 RAG 文档 §2.11 定义的命中字段
    （``chunkId`` / ``documentName`` / ``score``）对齐到 7 类事件契约。

    🔴 字段名**只认文档定义的那一套**，不做多来源兼容（审计 m5）：
    兼容写法（``chunk.get("documentName") or chunk.get("docName")``）
    会把「对端字段改名了」这种契约破坏伪装成「正常返回 null」。
    """
    events: List[Dict[str, Any]] = []
    for chunk in chunks:
        if not isinstance(chunk, dict):
            continue
        chunk_id = chunk.get("chunkId")
        if not chunk_id:
            # 缺失就说明对端没按契约返回，记 warning 而不是静默产出 None
            logger.warning("[knowledge] 命中记录缺 chunkId，字段=%s", list(chunk.keys()))
            continue
        events.append({
            "chunkId": chunk_id,
            "documentName": chunk.get("documentName"),
            "score": chunk.get("score"),
        })
    return events
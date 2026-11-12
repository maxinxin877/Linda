"""知识库检索结果的去重与预算截断。

从 ``runtime.py`` 独立出来的原因：这是唯一一处能看到「检索切片正文」的地方——
Java 收到的 ``reference`` 事件里只有 chunkId / documentName / score，没有正文，
所以上下文预算的裁量只能发生在这里。

———— 为什么必须有这一步（实测依据）————
线上会话的检索引用是上下文的主要消耗者：

    trace df10ce59  34 条引用 → 16593 promptTokens（单条约 488）
    trace 68f34239  30 条引用 → 36242 promptTokens（单条约 1208）

10 条引用就能吃掉上万 token。而 ``topK`` 是**模型自己在工具参数里指定的**，
它完全可以要 30 条——没有任何上限保护。结果是一次提问把上下文撑爆，
下一轮直接超长失败。
"""

from __future__ import annotations

import logging
from typing import Any, Dict, List, Tuple

logger = logging.getLogger("minicoze-ai.agent.context")

#: 一次检索最多允许保留多少条切片。
#:
#: 不设上限时模型可以要 30+ 条（实测出现过 34 条），单次就吃掉 1.6 万 token。
#: 8 条在「够用」与「不爆」之间：按实测单条 500~1200 token 估算，
#: 8 条约 4000~9600 token，仍留得下历史与本轮输入。
MAX_REFERENCE_CHUNKS = 8

#: 检索上下文的总字符预算。
#:
#: 与 Java 侧 TokenEstimator 的口径不同（那边保守按 1.67 字符/token），
#: 这里用字符数直接兜底：25000 字符约合 12000~20000 token，
#: 已能覆盖绝大多数模型的「检索部分」合理配额。
MAX_REFERENCE_CHARS = 25_000


def dedupe_chunks(chunks: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """按 chunkId 去重，同 id 保留 score 最高的一条。

    同一个切片被不同 query 重复召回是常态（模型反复换词检索），
    不去重等于把同一段文字塞进 prompt 好几次，纯浪费预算。

    chunkId 缺失时用正文做键——总比不过滤强。
    """
    best: Dict[str, Dict[str, Any]] = {}
    for chunk in chunks:
        if not isinstance(chunk, dict):
            continue
        key = chunk.get("chunkId") or str(chunk.get("content") or "")
        if not key:
            continue
        prev = best.get(key)
        if prev is None or _score(chunk) > _score(prev):
            best[key] = chunk
    return list(best.values())


def trim_chunks(
    chunks: List[Dict[str, Any]],
    *,
    max_count: int = MAX_REFERENCE_CHUNKS,
    max_chars: int = MAX_REFERENCE_CHARS,
) -> Tuple[List[Dict[str, Any]], int]:
    """按分数降序保留，受条数与字符双预算约束。

    Returns:
        ``(保留的切片, 被丢弃的条数)``。调用方必须把丢弃条数告诉模型 ——
        否则模型以为自己看到了全部检索内容，会给出过度自信的错误答案。
    """
    ordered = sorted(chunks, key=_score, reverse=True)

    kept: List[Dict[str, Any]] = []
    used = 0
    for chunk in ordered:
        content = str(chunk.get("content") or "")
        if len(kept) >= max_count:
            break
        if used + len(content) > max_chars:
            # 超预算就停，不做「跳过大的拿小的」——那会让低分内容挤掉高分内容
            break
        used += len(content)
        kept.append(chunk)

    dropped = len(ordered) - len(kept)
    return kept, dropped


def prepare_chunks(chunks: List[Dict[str, Any]]) -> Tuple[List[Dict[str, Any]], int]:
    """去重 + 截断。返回 ``(最终切片, 丢弃条数)``。"""
    if not chunks:
        return [], 0

    deduped = dedupe_chunks(chunks)
    kept, dropped = trim_chunks(deduped)

    if dropped or len(deduped) < len(chunks):
        logger.info(
            "[agent] 检索上下文已裁剪 原=%d 去重后=%d 保留=%d 丢弃=%d",
            len(chunks), len(deduped), len(kept), dropped,
        )
    return kept, dropped


def _score(chunk: Dict[str, Any]) -> float:
    """取相似度分数；缺失或非法按 0，不抛异常（对端可能不返回 score）。"""
    value = chunk.get("score")
    if isinstance(value, (int, float)):
        return float(value)
    return 0.0

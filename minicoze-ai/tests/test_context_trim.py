"""检索结果去重与预算截断测试。

背景（实测）：线上会话里检索引用是上下文的主要消耗者 ——
34 条引用对应 16593 promptTokens，单条约 488。而 ``topK`` 是模型
自己在工具参数里指定的，它完全可以要 30 条，没有任何上限保护。

本模块守的是「一次检索不会把上下文撑爆」这条底线。
"""

from __future__ import annotations

from app.agent.context import (
    MAX_REFERENCE_CHARS,
    MAX_REFERENCE_CHUNKS,
    dedupe_chunks,
    prepare_chunks,
    trim_chunks,
)


def _chunk(cid: str, content: str = "内容", score: float = 0.5) -> dict:
    return {"chunkId": cid, "content": content, "score": score, "documentName": "doc"}


# ---------------- 去重 ----------------


def test_same_chunk_id_keeps_highest_score():
    """同一 chunk 被不同 query 重复召回时，保留分数最高的一条。"""
    chunks = [
        _chunk("c1", "低分版本", 0.3),
        _chunk("c1", "高分版本", 0.9),
        _chunk("c2", "另一块", 0.5),
    ]

    result = dedupe_chunks(chunks)

    assert len(result) == 2
    kept_c1 = next(c for c in result if c["chunkId"] == "c1")
    assert kept_c1["content"] == "高分版本"


def test_missing_chunk_id_falls_back_to_content():
    """chunkId 缺失时用正文做去重键——总比不过滤强。"""
    chunks = [
        {"content": "同样内容", "score": 0.3},
        {"content": "同样内容", "score": 0.8},
    ]

    result = dedupe_chunks(chunks)

    assert len(result) == 1
    assert result[0]["score"] == 0.8


def test_non_dict_entries_are_skipped():
    """对端返回脏数据（非 dict）时跳过，不抛异常。"""
    result = dedupe_chunks([_chunk("c1"), "不是字典", None])  # type: ignore[list-item]

    assert len(result) == 1


# ---------------- 截断 ----------------


def test_trim_respects_max_count():
    """条数上限：超出的丢弃，且按分数降序保留。"""
    chunks = [_chunk(f"c{i}", "内容", score=i / 100) for i in range(20)]

    kept, dropped = trim_chunks(chunks, max_count=8, max_chars=10**9)

    assert len(kept) == 8
    assert dropped == 12
    # 保留的必须是最高的 8 个（score 0.12~0.19）
    assert all(c["score"] >= 0.12 for c in kept)


def test_trim_respects_char_budget():
    """字符预算：超了立刻停，不做「跳过大的拿小的」。"""
    chunks = [
        _chunk("big", "大" * 1000, 0.9),
        _chunk("a", "小" * 10, 0.5),
        _chunk("b", "小" * 10, 0.4),
    ]

    kept, dropped = trim_chunks(chunks, max_count=10, max_chars=500)

    # 最高分那条就超了预算 → 一条都不留，而不是拿后面的小条目
    assert kept == []
    assert dropped == 3


def test_trim_by_score_not_input_order():
    """按分数排序而非输入顺序：低分的高分位置靠后也必须被保留。"""
    chunks = [
        _chunk("low", "内容", 0.1),
        _chunk("high", "内容", 0.99),
    ]

    kept, _ = trim_chunks(chunks, max_count=1, max_chars=10**9)

    assert len(kept) == 1
    assert kept[0]["chunkId"] == "high"


def test_missing_score_defaults_to_zero():
    """score 缺失按 0 处理，不抛异常。"""
    chunks = [{"chunkId": "a", "content": "x"}, _chunk("b", "y", 0.9)]

    kept, _ = trim_chunks(chunks, max_count=1, max_chars=10**9)

    assert kept[0]["chunkId"] == "b", "缺失分数的应排在后面"


# ---------------- 组合 ----------------


def test_prepare_chunks_dedupes_then_trims():
    """完整流程：先按 id 去重，再按预算截断。"""
    chunks = [_chunk("dup", "内容", 0.3)] * 3 + [_chunk(f"u{i}", "内容", 0.9) for i in range(10)]

    kept, dropped = prepare_chunks(chunks)

    # 3 条 dup 去重成 1 条，共 11 条；超出 MAX_REFERENCE_CHUNKS 被截断
    assert len(kept) == MAX_REFERENCE_CHUNKS
    assert dropped == 11 - MAX_REFERENCE_CHUNKS


def test_prepare_chunks_empty():
    kept, dropped = prepare_chunks([])

    assert kept == []
    assert dropped == 0


def test_default_limits_are_sane():
    """默认上限必须真的能兜住「34 条」那种历史事故。"""
    assert MAX_REFERENCE_CHUNKS <= 10, "条数上限太松，兜不住实测的 34 条"
    assert MAX_REFERENCE_CHARS <= 30_000, "字符预算太松，压不住单条约 500 token 的切片"


def test_34_chunks_trimmed_to_limit():
    """回归：实测出现过 34 条引用的真实场景，必须被压到上限内。"""
    chunks = [_chunk(f"c{i}", "切片内容" * 100, score=0.9 - i * 0.01) for i in range(34)]

    kept, dropped = prepare_chunks(chunks)

    assert len(kept) <= MAX_REFERENCE_CHUNKS
    assert dropped == 34 - len(kept)
    assert dropped > 0, "34 条必须被裁剪，否则上下文会被撑爆"

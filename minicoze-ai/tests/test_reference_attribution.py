"""reference 事件的归属字段测试。

背景：reference 事件此前只有 chunkId / documentName / score，
**没有归属信息**。前端只能靠 findLastKnowledgeToolIndex() 找
「最后一个知识库工具」来决定这条引用挂在哪张卡片上——那是按顺序猜归属。

只要一轮里有多条引用（或将来工具并行执行），引用就会挂到错误的
工具卡片下面，而且没有任何报错，排查时极难定位。

本测试守的是「每条引用都能精确归属」。
"""

from __future__ import annotations

from app.knowledge.service import build_reference_events


def _chunk(cid: str, name: str = "文档", score: float = 0.8) -> dict:
    return {"chunkId": cid, "documentName": name, "score": score}


def test_tool_source_carries_tool_call_id():
    """工具调用产生的引用必须带上产出它的 toolCallId。"""
    events = build_reference_events([_chunk("c1")], tool_call_id="call_abc", source="tool")

    assert len(events) == 1
    assert events[0]["toolCallId"] == "call_abc"
    assert events[0]["source"] == "tool"


def test_prefetch_source_has_no_tool_call_id():
    """预检索不带 toolCallId —— 模型此时还没发起任何工具调用。"""
    events = build_reference_events([_chunk("c1")], source="prefetch")

    assert events[0]["source"] == "prefetch"
    assert "toolCallId" not in events[0], (
        "预检索不该带 toolCallId，否则前端会尝试挂到不存在的工具卡片上"
    )


def test_tool_call_id_omitted_when_empty_string():
    """空串不能写进载荷——前端会当成「有归属但找不到对应工具」而丢弃引用。"""
    events = build_reference_events([_chunk("c1")], tool_call_id="", source="tool")

    assert "toolCallId" not in events[0]


def test_each_reference_gets_same_tool_call_id():
    """同一次工具调用的多条引用，归属必须一致。"""
    chunks = [_chunk("c1"), _chunk("c2"), _chunk("c3")]

    events = build_reference_events(chunks, tool_call_id="call_x", source="tool")

    assert len(events) == 3
    assert all(e["toolCallId"] == "call_x" for e in events)


def test_original_fields_preserved():
    """归属字段是新增的，原有三个检索字段不能动。"""
    events = build_reference_events(
        [_chunk("c1", "产品手册", 0.95)], tool_call_id="call_1", source="tool")

    e = events[0]
    assert e["chunkId"] == "c1"
    assert e["documentName"] == "产品手册"
    assert e["score"] == 0.95


def test_missing_chunk_id_still_skipped():
    """缺 chunkId 的脏数据仍然跳过（既有行为不变）。"""
    events = build_reference_events(
        [{"documentName": "无 id"}], tool_call_id="call_1", source="tool")

    assert events == []


def test_non_dict_entries_skipped():
    events = build_reference_events(
        [_chunk("c1"), "不是字典", None], tool_call_id="call_1", source="tool")  # type: ignore[list-item]

    assert len(events) == 1


def test_default_source_is_tool():
    """不显式传 source 时默认是 tool（向后兼容老调用点）。"""
    events = build_reference_events([_chunk("c1")])

    assert events[0]["source"] == "tool"

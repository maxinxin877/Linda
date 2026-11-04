"""伪工具调用标记过滤器的单元测试。

对应缺陷：模型在拿不到 tools 时把调用意图当正文吐出来（`<｜tool_calls>`），
原始 SSE 里会原样出现，前端直接渲染（见 docs/40 第九节 P2-7）。

这里只测纯函数行为，不连模型、不连 Java。
"""

from __future__ import annotations

import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from app.agent.text_guard import ToolCallMarkupFilter

MARKUP = (
    '<｜｜DSML｜｜tool_calls>\n'
    '<｜｜DSML｜｜invoke name="__workflow__e2e_flow">\n'
    '<｜｜DSML｜｜parameter name="input" string="true">工作流入参</｜｜DSML｜｜parameter>\n'
    '</｜｜DSML｜｜invoke>\n'
    '</｜｜tool_calls>'
)


def run_filter(chunks) -> str:
    """按给定切片喂进去，返回最终下发的文本。"""
    guard = ToolCallMarkupFilter()
    out = []
    for chunk in chunks:
        out.append(guard.feed(chunk))
    out.append(guard.flush())
    return "".join(out)


def test_markup_in_one_chunk_is_dropped():
    assert run_filter(["先说明\n" + MARKUP]) == "先说明\n"


def test_text_after_block_is_kept():
    """只丢标记块本身，块后面的正常文字必须照常输出。"""
    text = "开头" + MARKUP + "结尾"
    assert run_filter([text]) == "开头结尾"


def test_markup_split_across_chunks_is_dropped():
    """token 会被任意切分，标记劈成两半也不能漏出去。"""
    pieces = [MARKUP[i:i + 5] for i in range(0, len(MARKUP), 5)]
    assert run_filter(pieces) == ""


def test_single_char_chunks_do_not_leak():
    """最坏情况：逐字下发。"""
    assert run_filter(list("答案" + MARKUP)) == "答案"


def test_ascii_variant_is_also_dropped():
    """不同厂商/版本见过 ASCII 竖线的写法。"""
    ascii_markup = '<|tool_calls|>\n<|invoke name="x">\n</|tool_calls|>'
    text = "前" + ascii_markup + "后"
    assert run_filter([text]) == "前后"


@pytest.mark.parametrize("start,end", [
    ("<｜tool_calls>", "</｜tool_calls>"),              # 单竖线
    ("<｜｜tool_calls>", "</｜｜tool_calls>"),          # 双竖线
    ("<｜｜DSML｜｜tool_calls>", "</｜｜DSML｜｜tool_calls>"),     # DSML（deepseek-v4-pro 实测）
    ("<|tool_calls|>", "</|tool_calls|>"),            # ASCII
])
def test_bar_variants_are_all_dropped(start, end):
    """竖线写法的几种变体都要认，否则换个模型版本又漏。"""
    text = "前" + start + "中间" + end + "后"
    assert run_filter([text]) == "前后"


def test_nested_invoke_does_not_close_the_outer_block():
    """块内嵌套 ``</invoke>`` 不能让外层块提前结束（真实格式就是这样）。"""
    text = ("前<｜｜DSML｜｜tool_calls>"
            "<｜｜DSML｜｜invoke name=\"x\">"
            "<｜｜DSML｜｜parameter name=\"a\">1</｜｜DSML｜｜parameter>"
            "</｜｜DSML｜｜invoke>"
            "</｜｜DSML｜｜tool_calls>后")
    assert run_filter([text]) == "前后"


def test_unclosed_block_drops_the_rest():
    """块没闭合（流断了）也不能把半截标记吐给前端。"""
    assert run_filter(["正文<｜｜DSML｜｜tool_calls>\n<｜｜DSML｜｜invoke name=\"x"]) == "正文"


def test_plain_text_is_untouched():
    """没有标记时不能因为 holdback 丢字：flush 必须把尾巴补回来。"""
    text = "这是一段没有任何标记的普通回答，长度超过保留窗口，需要完整输出。"
    assert run_filter([text]) == text
    assert run_filter(list(text)) == text


def test_suppressed_flag_reports_interception():
    guard = ToolCallMarkupFilter()
    guard.feed("正文" + MARKUP)
    assert guard.suppressed is True

    clean = ToolCallMarkupFilter()
    clean.feed("正文")
    clean.flush()
    assert clean.suppressed is False


@pytest.mark.parametrize("chunk_size", [1, 2, 3, 7, 13])
def test_any_chunk_size_produces_same_result(chunk_size):
    """切分粒度不该影响输出 —— 防止状态机在某个边界漏字符。"""
    text = "甲" + MARKUP + "乙" + MARKUP + "丙"
    chunks = [text[i:i + chunk_size] for i in range(0, len(text), chunk_size)]
    assert run_filter(chunks) == "甲乙丙"
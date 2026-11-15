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


# ---------------- 外层标签叫 ``calls`` 的形态（2026-11-12 实测新增）----------------

#: 截图里出现的真实形态：外层是 calls，不是 tool_calls。
CALLS_MARKUP = (
    '<｜｜DSML｜｜calls>\n'
    '<｜｜DSML｜｜invoke name="search__search__web_search">\n'
    '<｜｜DSML｜｜parameter name="query" string="true">英伟达 算力</｜｜DSML｜｜parameter>\n'
    '<｜｜DSML｜｜parameter name="top_k" string="false">6</｜｜DSML｜｜parameter>\n'
    '</｜｜DSML｜｜invoke>\n'
    '</｜｜DSML｜｜calls>'
)


def test_calls_outer_tag_is_dropped():
    """🔴 外层标签是 ``calls`` 时也要整块丢弃。

    此前 _BLOCK_NAMES 只有 tool_calls/invoke，漏了 calls。
    后果很隐蔽：内层 invoke/parameter 因为 invoke 在名单里被清掉了，
    但外层那对 ``<｜｜DSML｜｜calls>`` 留在了正文 ——
    用户看到的是「两行尖括号夹着一片空白」。
    """
    assert run_filter(["前" + CALLS_MARKUP + "后"]) == "前后"


def test_calls_outer_tag_leaks_nothing_in_chunks():
    """calls 形态被任意切分也不能漏出标记。"""
    for size in (1, 3, 11):
        pieces = [CALLS_MARKUP[i:i + size] for i in range(0, len(CALLS_MARKUP), size)]
        assert run_filter(["正文"] + pieces) == "正文"


def test_calls_with_preceding_and_following_text():
    """块前后的正常文字必须保留。"""
    text = "我先确认时间。\n" + CALLS_MARKUP + "\n接下来是答案。"
    assert run_filter([text]) == "我先确认时间。\n\n接下来是答案。"


def test_start_regex_is_generated_from_block_names():
    """起始标签正则必须从 _BLOCK_NAMES 生成，不能另写一份字面量。

    此前 _START_RE 硬编码了 ``(tool_calls|invoke)``，
    往名单里加 ``calls`` 后**起始标签照样认不出来**，
    而结束标签的正则（从名单生成）却认得 —— 两者不一致。
    这条用例守的是「两者同源」。
    """
    from app.agent import text_guard

    for name in text_guard._BLOCK_NAMES:
        tag = f"<｜｜DSML｜｜{name}>"
        assert text_guard._START_RE.search(tag), (
            f"_START_RE 认不出 {name}，说明它没有从 _BLOCK_NAMES 生成"
        )


def test_plain_text_containing_calls_word_is_untouched():
    """对照组：正文里出现「calls」这个词不能被吞掉。"""
    text = "这个函数会 make several calls 来完成检索，不影响正文输出。"
    assert run_filter([text]) == text


# ---------------- 竖线后带空格的形态（2026-11-12 实测新增）----------------

#: 实测漏网形态：``<｜｜DSML｜｜ calls>``，竖线后面多了一个空格。
#:
#: 触发场景：tool_limit 降级轮，模型换了输出风格。
#: 此前 _START_RE / _END_RE 里 {name} 紧跟竖线，这类写法起止标签全都认不出，
#: 整块伪工具调用**原样漏进正文**，用户看到 search__web_search 的参数原文。
SPACED_MARKUP = (
    '<｜｜DSML｜｜ calls>\n'
    '<｜｜DSML｜｜ invoke name="search__search__web_search">\n'
    '<｜｜DSML｜｜ parameter name="query" string="true">英伟达 算力</｜｜DSML｜｜ parameter>\n'
    '</｜｜DSML｜｜ invoke>\n'
    '</｜｜DSML｜｜ calls>'
)


def test_spaced_markup_is_dropped():
    """🔴 竖线后带空格的形态必须整块丢弃。

    这是漏网的真实样本：常规写法能被吃掉，加了空格的写法一个字都不丢。
    """
    assert run_filter(["前" + SPACED_MARKUP + "后"]) == "前后"


def test_spaced_markup_leaks_nothing_in_chunks():
    """带空格形态被任意切分也不能漏出标记。

    切分是这条的另一条路径：_canonicals 必须也生成带空格的规范串，
    否则一片刚好断在 ``</｜｜DSML｜｜ `` 时，尾巴会被先下发出去。
    """
    for size in (1, 3, 7, 13):
        pieces = [SPACED_MARKUP[i:i + size] for i in range(0, len(SPACED_MARKUP), size)]
        assert run_filter(["正文"] + pieces) == "正文"


def test_spaced_markup_with_preceding_and_following_text():
    """带空格形态前后的正常文字必须保留。"""
    text = "我先查一下。\n" + SPACED_MARKUP + "\n然后是答案。"
    assert run_filter([text]) == "我先查一下。\n\n然后是答案。"


def test_spaced_and_unspaced_produce_same_result():
    """两组对照：带空格与不带空格的同构样本，过滤结果必须一致。

    这条防的是「只修了正则、没修 _canonicals」——那样整块喂能过、
    切碎喂就会漏，单条用例发现不了。
    """
    unspaced = CALLS_MARKUP
    spaced = SPACED_MARKUP
    for size in (1, 5, 17):
        a = run_filter([unspaced[i:i + size] for i in range(0, len(unspaced), size)])
        b = run_filter([spaced[i:i + size] for i in range(0, len(spaced), size)])
        assert a == b == "", f"chunk_size={size} 时两种写法过滤结果不一致"


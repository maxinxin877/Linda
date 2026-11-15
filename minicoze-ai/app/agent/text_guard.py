"""过滤模型正文里「伪工具调用」的原生标记。

部分模型在拿不到 tools（或工具轮数触顶被降级）时，不会返回结构化 tool_calls，
而是把调用意图当成**普通文本**吐出来。deepseek-v4-pro 实测形态（DSML 方言）：

    <｜｜DSML｜｜tool_calls>
    <｜｜DSML｜｜invoke name="__workflow__e2e_flow">
    <｜｜DSML｜｜parameter name="input" string="true">工作流入参</｜｜DSML｜｜parameter>
    </｜｜DSML｜｜invoke>
    </｜｜tool_calls>

这串会原样进 message.content、原样推给前端渲染，用户看到一堆尖括号和参数原文。
本模块在流式过程中把它丢掉，并且**只丢标记块本身**：块后面的正常文字照常输出。

设计要点：
- token 是任意切分的，一个标记可能被劈成两半，所以缓冲区末尾要是「疑似标记前缀」
  就先压住几个字符，等下一片拼上来再判断。普通文字一律立刻下发，
  不能改成固定长度 holdback —— 那会把短回复整体推迟到流末，等于没有流式效果。
- 块内是**嵌套**的（tool_calls > invoke > parameter），所以必须记住块的标签名，
  遇到同名闭合标签才结束；否则会被内层的 ``</invoke>`` 提前放行，
  把 ``</tool_calls>`` 漏出去。
- 竖线写法见过全角单/双竖线与 ASCII，DSML 段有的版本没有，全部兼容。
"""

from __future__ import annotations

import re
from typing import List, Optional

__all__ = ["ToolCallMarkupFilter"]

#: 会被整块丢弃的标记名。
#:
#: 🔴 ``calls`` 是 2026-11-12 实测发现的形态：模型有时把外层写成
#: ``<｜｜DSML｜｜calls>`` 而不是 ``tool_calls``。漏掉它的后果是
#: 内层的 invoke/parameter 被清掉（因为 invoke 在名单里），
#: 但**外层那对标签留在了正文里** —— 用户看到的就是两句尖括号夹着一片空白。
#:
#: 这三者覆盖了目前实测到的所有外层形态。再遇到新变体应继续往这里加，
#: 但注意：硬编码名单本质上追不上模型变体，长期方案见 docs/63 §4.3。
_BLOCK_NAMES = ("tool_calls", "calls", "invoke")

#: 竖线写法：全角双竖线（DSML 实测）、全角单竖线、ASCII 单/双竖线。
_BARS = ("｜｜", "｜", "||", "|")


def _canonicals(name: str, closing: bool) -> List[str]:
    """生成某个标记名下所有可能的规范写法，用于判断「尾巴是不是前缀」。

    除常规写法外，还带「闭合标签尾部多一个竖线」的 ASCII 变体
    （``</|tool_calls|>``），否则该变体在块内会被当成无闭合而丢多。

    竖线后那个空格形态（``</｜｜DSML｜｜ invoke>``）必须一并生成：
    它和正则里的 ``\\s*`` 是两条独立的路径 —— 正则在完整标签上兜底，
    这里则在**标签被切碎成两片**时把尾巴压住。少了它，
    一片刚好断在 ``</｜｜DSML｜｜ `` 的流会先把这个尾巴下发出去，
    等下一片 ``invoke>`` 到齐时正文里已经多了一截尖括号。
    """
    head = "</" if closing else "<"
    out: List[str] = []
    for bar in _BARS:
        for dsml in ("DSML" + bar, ""):
            for sep in ("", " "):
                base = f"{head}{bar}{dsml}{sep}{name}"
                out.append(base + ">")
                out.append(base + bar + ">")
                out.append(base + bar[0] + ">")
    return out


#: 🔴 起始标签的正则必须**从 _BLOCK_NAMES 生成**，不能另写一份字面量。
#:
#: 此前这里是独立硬编码的 ``(tool_calls|invoke)``，与 _BLOCK_NAMES 各写一套：
#: 往名单里加 ``calls`` 后，结束标签的正则（用 rf-string 从名单生成）能认它，
#: 但起始标签的正则认不出来 —— 结果 ``<||DSML||calls>`` 被当成普通文本原样输出，
#: 而内部的 invoke/parameter 反而被清掉了（因为 invoke 在名单里）。
#: 用户看到的就是「两行尖括号夹着一片空白」。
#: 竖线与标签名之间允许空白。
#:
#: 2026-11-12 实测漏网形态：``<｜｜DSML｜｜ calls>`` 与 ``</｜｜DSML｜｜ invoke>``
#: —— 竖线后面多了一个空格。此前 ``{name}`` 紧跟竖线，这类写法起止标签都匹配不上，
#: 于是一整块伪工具调用原样漏进正文。触发条件是这个模型在
#: ``tool_limit`` 降级轮偶尔换了输出风格，同一 prompt 复现率不高，但一旦命中必现。
#: 竖线后补 ``\s*`` 收掉它，对原有无空格写法零影响。
_START_RE = re.compile(
    r"<[｜|]{1,2}(?:DSML[｜|]{1,2})?\s*("
    + "|".join(re.escape(n) for n in sorted(_BLOCK_NAMES, key=len, reverse=True))
    + r")\b[^>]*>",
    re.IGNORECASE)
_END_RE = {
    name: re.compile(
        rf"</[｜|]{{1,2}}(?:DSML[｜|]{{1,2}})?\s*{name}[｜|]{{0,2}}\s*>", re.IGNORECASE)
    for name in _BLOCK_NAMES
}

_START_CANON: List[str] = [c for n in _BLOCK_NAMES for c in _canonicals(n, False)]
_END_CANON: List[str] = [c for n in _BLOCK_NAMES for c in _canonicals(n, True)]


def _held_suffix(buf: str, canonicals: List[str]) -> int:
    """返回 buf 末尾「可能是某个标记前缀」的字符数。

    只认规范写法前缀（如 ``<``、``<｜``、``<｜｜DSML``），
    所以普通中文/英文结尾一律返回 0，可以立刻下发。
    """
    best = 0
    for canon in canonicals:
        limit = min(len(buf), len(canon))
        for n in range(1, limit + 1):
            if buf.endswith(canon[:n]):
                best = max(best, n)
    return best


class ToolCallMarkupFilter:
    """把一个流里的文本切成「可下发的正文」与「要丢弃的标记块」。

    用法::

        guard = ToolCallMarkupFilter()
        for chunk in stream:
            visible = guard.feed(chunk)
            if visible:
                emit(visible)
        tail = guard.flush()
        if tail:
            emit(tail)
        if guard.suppressed:
            log.warning("丢弃了一整块伪工具调用标记")
    """

    def __init__(self) -> None:
        self._buf = ""
        #: 当前所在块的标签名；None 表示不在块内
        self._block_name: Optional[str] = None
        #: 本次流是否真的丢过标记块（供调用方记日志，不影响输出）
        self.suppressed = False

    def _in_block(self) -> bool:
        return self._block_name is not None

    def feed(self, chunk: str) -> str:
        """喂一片文本，返回**可以立刻下发**的部分（可能为空串）。"""
        if not chunk:
            return ""
        self._buf += chunk
        out: List[str] = []
        while True:
            if self._in_block():
                end = _END_RE[self._block_name].search(self._buf)
                if end is None:
                    # 块内未闭合：除了可能拼出结束标记的尾巴，其余全部丢弃
                    keep = _held_suffix(self._buf, _END_CANON)
                    self._buf = self._buf[-keep:] if keep else ""
                    return "".join(out)
                self._buf = self._buf[end.end():]
                self._block_name = None
                continue

            start = _START_RE.search(self._buf)
            if start is not None:
                out.append(self._buf[: start.start()])
                self._buf = self._buf[start.end():]
                self._block_name = start.group(1).lower()
                self.suppressed = True
                continue

            # 普通文字：只压住形似标记的尾巴，其余立刻下发
            keep = _held_suffix(self._buf, _START_CANON)
            if keep:
                out.append(self._buf[:-keep])
                self._buf = self._buf[-keep:]
            else:
                out.append(self._buf)
                self._buf = ""
            return "".join(out)

    def flush(self) -> str:
        """流结束时调用：吐出还压着的内容（块未闭合就整块丢弃）。"""
        rest = "" if self._in_block() else self._buf
        self._buf = ""
        self._block_name = None
        return rest
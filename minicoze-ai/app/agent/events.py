"""运行时事件类型。

从 ``runtime.py`` 拆出来，目的是打断循环导入：
``runtime`` 要导入 ``tools``（用 ToolExecutor），``tools`` 要产出 ``RuntimeEvent``。
两者都依赖它，所以它必须站在最底层，不依赖任何本包模块。

刻意用一个轻量类而不是 pydantic 模型：这是**内部**流转结构，
转成对外契约（``{type,data}``）由 router 负责。
"""

from __future__ import annotations

from typing import Any, Dict, Optional


class RuntimeEvent:
    """运行时产出的一帧事件。"""

    __slots__ = ("type", "data")

    def __init__(self, type_: str, data: Optional[Dict[str, Any]] = None) -> None:
        self.type = type_
        self.data = data or {}

    def __repr__(self) -> str:  # pragma: no cover - 调试用
        return f"RuntimeEvent(type={self.type!r}, data={self.data!r})"

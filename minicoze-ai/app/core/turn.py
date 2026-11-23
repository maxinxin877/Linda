"""本轮对话的上下文标识（contextvars）。

为什么要单独一个模块：视觉工具执行时只知道「模型给了什么问题」，
并不知道「问的是哪一轮的图片」。而 Java 侧按 messageId 反查附件，
所以这个 id 必须由服务端链路带下去，不能让模型或调用方传。

做法与 ``core/trace.py`` 的 traceId 一致：contextvar 在请求入口绑定，
执行期读取。**不放进工具的 args** —— 那是模型可控的内容，
一旦允许它指定 messageId，就等于允许它指向别人的消息。
"""

from __future__ import annotations

import contextvars
from typing import Optional

__all__ = ["current_user_message_id", "set_user_message_id", "reset_user_message_id"]

_user_message_id_var: contextvars.ContextVar[Optional[int]] = contextvars.ContextVar(
    "user_message_id", default=None
)


def current_user_message_id() -> Optional[int]:
    """当前正在处理的用户消息 id；未绑定时返回 None。"""
    return _user_message_id_var.get()


def set_user_message_id(message_id: Optional[int]) -> "contextvars.Token[Optional[int]]":
    """绑定当前消息 id，返回可用于还原的 token。"""
    return _user_message_id_var.set(message_id)


def reset_user_message_id(token: "contextvars.Token[Optional[int]]") -> None:
    """还原到绑定前的值。异常路径也必须调，否则同一线程后续请求会串。"""
    try:
        _user_message_id_var.reset(token)
    except (ValueError, RuntimeError):
        # token 已失效（跨上下文重置）时退化为直接清空，不能因为清理失败抛出去
        _user_message_id_var.set(None)
"""统一异常与错误码。

设计原则：**异常只在基础层定义，业务模块只抛不定义**。

🔴 **错误码与 Java 侧对齐**（见 ``com.minicoze.server.common.ErrorCode``）：
Python 发出的 ``error`` 事件里 ``code`` 字段必须是 Java 认得的业务码，
否则前端会拿到一个不存在的码。Java 侧在
``ChatController`` 中把 Python 的 error 事件转成 SSE ``error`` 帧。

本文件只放异常类与错误码，**不放任何业务逻辑**。
"""

from __future__ import annotations

from typing import Any, Dict, Optional

__all__ = [
    "AgentError",
    "LLMError",
    "LLMTimeoutError",
    "LLMNotConfiguredError",
    "ToolExecutionError",
    "ErrorCode",
]


class AgentError(RuntimeError):
    """Agent 执行期错误的基类。

    ``code`` 会被写进 ``error`` 事件的载荷里，前端据此分支处理。
    默认给 ``INTERNAL_ERROR``，子类按需覆盖。
    """

    def __init__(self, message: str, *, code: int = 50000,
                 detail: Optional[Dict[str, Any]] = None) -> None:
        super().__init__(message)
        self.message = message
        self.code = code
        self.detail = detail or {}

    def to_payload(self) -> Dict[str, Any]:
        """转成 ``error`` 事件载荷。字段名与 Java 侧读取逻辑一致。"""
        payload: Dict[str, Any] = {"code": self.code, "message": self.message}
        if self.detail:
            payload["detail"] = self.detail
        return payload


class LLMError(AgentError):
    """调用大模型失败（网络错误、非 2xx、响应体异常）。"""


class LLMTimeoutError(LLMError):
    """调用大模型超时。对应 Java 侧 ``50401 Agent 超时``。"""


class LLMNotConfiguredError(LLMError):
    """未配置 API Key 等必要参数。**不重试** —— 重试也不会成功。"""


class ToolExecutionError(AgentError):
    """工具执行失败。

    ⚠️ 这个异常不应该中断整轮对话：runtime 会捕获它，
    把错误信息作为工具结果回灌给模型，让模型自己决定是换参数重试还是直接作答。
    """


class ErrorCode:
    """与 Java 侧 ``com.minicoze.server.common.ErrorCode`` 保持一致。

    🔴 **只列 Python 会发出的码**，不复制整张表 —— 未列出的码由 Java 自己产生。
    """

    #: 参数不合法
    PARAM_INVALID = 40001
    #: 未认证
    UNAUTHORIZED = 40100
    #: Agent 或下游不可用
    UPSTREAM_ERROR = 50201
    #: Agent 超时
    AGENT_TIMEOUT = 50401
    #: 内部错误
    INTERNAL_ERROR = 50000

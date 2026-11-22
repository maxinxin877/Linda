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
    "upstream_error_code",
    "upstream_error_message",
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

    🔴 **本表必须与 Java 逐项相等**，由 ``tests/test_error_code_contract.py``
    读取两边源码逐条比对。此前 ``PARAM_INVALID`` 这里是 40001、Java 是 40000，
    两边注释都写着「保持一致」却谁也不对 —— 注释管不住漂移，测试才管得住。
    """

    #: 参数不合法（Java: PARAM_INVALID 40000）
    PARAM_INVALID = 40000
    #: 未认证（Java: UNAUTHORIZED 40100）
    UNAUTHORIZED = 40100
    #: Agent 或下游不可用（Java: UPSTREAM_ERROR 50201）
    UPSTREAM_ERROR = 50201
    #: 模型账户额度不足（Java: MODEL_QUOTA_EXCEEDED 50202）
    MODEL_QUOTA_EXCEEDED = 50202
    #: 模型 API Key 无效或无权限（Java: MODEL_AUTH_FAILED 50203）
    MODEL_AUTH_FAILED = 50203
    #: 模型服务商限流（Java: MODEL_RATE_LIMITED 50204）
    MODEL_RATE_LIMITED = 50204
    #: Agent 超时（Java: AGENT_TIMEOUT 50401）
    AGENT_TIMEOUT = 50401
    #: 内部错误（Java: INTERNAL_ERROR 50000）
    INTERNAL_ERROR = 50000


#: 上游模型接口的 HTTP 状态到业务码的映射。
#:
#: 为什么必须分开：这三个状态都是**调用方能自己解决**的问题，
#: 混进 50000「服务内部错误」会把用户引向错误方向 ——
#: 2026-11-20 账号欠费那次，用户看到「服务内部错误」，
#: 只能翻日志才知道是余额不足，白等了三天。
_UPSTREAM_STATUS_CODES: Dict[int, int] = {
    401: ErrorCode.MODEL_AUTH_FAILED,
    402: ErrorCode.MODEL_QUOTA_EXCEEDED,
    403: ErrorCode.MODEL_AUTH_FAILED,
    429: ErrorCode.MODEL_RATE_LIMITED,
}

#: 面向用户的错误文案。刻意不带上游响应体：
#: 那一坨是厂商内部结构（含 request_id、账单元信息），
#: 直接打进聊天气泡既难看也泄露细节。原文走 ``detail`` 留存给排障。
_UPSTREAM_STATUS_MESSAGES: Dict[int, str] = {
    401: "模型 API Key 无效，请检查模型配置",
    402: "模型账户额度不足，请充值或更换 API Key",
    403: "模型 API Key 无访问权限，请检查模型配置",
    429: "模型服务商限流，请稍后重试",
}


def upstream_error_code(status_code: int) -> int:
    """把上游模型接口的 HTTP 状态码映射成本系统的业务码。

    未在表中的状态（5xx、404 等）一律归为 ``UPSTREAM_ERROR``：
    那些不是调用方能处理的，归到「下游不可用」比归到「内部错误」更准确，
    也与 Java 侧 ``ChatStreamRunner`` 的兜底口径一致。
    """
    return _UPSTREAM_STATUS_CODES.get(status_code, ErrorCode.UPSTREAM_ERROR)


def upstream_error_message(status_code: int) -> str:
    """上游失败时给用户看的文案。

    已知状态用固定话术；未知状态带上状态码 ——
    用户至少能说出「报 503」，比只说「内部错误」有用得多。
    """
    known = _UPSTREAM_STATUS_MESSAGES.get(status_code)
    if known:
        return known
    return f"模型服务调用失败（HTTP {status_code}）"

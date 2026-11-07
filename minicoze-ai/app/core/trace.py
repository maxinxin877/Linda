"""全链路 traceId：入站解析 → contextvars 传递 → 日志/出站复用。

三条不可违反的规则：

1. **绝不生成 traceId。** 上游永远是 Java，它已做过校验与兜底；Python 再生成会抹掉
   「Java 有没有真传下来」这个唯一的验证手段 —— Java 出站注入一旦出 bug，
   日志永远不会告诉你，只是安静地每次都是新 traceId。缺失时只记 WARNING 并降级。
2. **只用纯 ASGI 中间件**，不用 ``BaseHTTPMiddleware``：后者对 ``StreamingResponse``
   （NDJSON 流式）会做缓冲与包装，且容易在 ``await`` 边界丢掉 contextvars。
3. **contextvars 不跨线程/任务自动传播**，出站客户端必须显式取 ``current_trace_id()``。

``/ai/health`` 被 compose healthcheck 每 10s 裸调，列入豁免集合以免刷出 WARN 噪声。
"""

from __future__ import annotations

import contextvars
import logging
import os
import re
import uuid
from typing import Any, Callable, Iterable, Mapping, MutableMapping, Optional

import httpx

from app.core.http_pool import shared_transport

#: HTTP 头名，与 Java 侧 TraceConstants.HEADER 一致。只允许存在这一份。
HEADER = "X-Trace-Id"

#: 内部通道令牌头，与 Java 侧 TraceConstants.SERVICE_TOKEN_HEADER 一致。
#: 回调 Java 的 ``/internal/**`` 必须携带，否则一律 401。
SERVICE_TOKEN_HEADER = "X-Service-Token"

#: 日志 record 属性名，与 logback 的 %X{traceId} 对齐
LOG_KEY = "traceId"

#: 唯一合法格式：32 位小写 hex（UUID 去掉横线）
_HEX32 = re.compile(r"^[0-9a-f]{32}$")

#: 超长脏值上限，参与校验
MAX_LENGTH = 64

#: 豁免路径：不带 traceId 也不告警（否则 healthcheck 会刷出 8640 条/天噪声）
_TRACE_EXEMPT_PATHS = frozenset({"/ai/health", "/health"})

#: 缺失时是否兜底生成。🔴 默认 false 且不建议改，理由见模块 docstring 第 1 条。
#: 仅「本地直连调试、Python 是唯一入口」时才显式打开。
_GENERATE_WHEN_MISSING = os.getenv("TRACE_GENERATE_WHEN_MISSING", "false").strip().lower() in (
    "1",
    "true",
    "yes",
    "on",
)

logger = logging.getLogger("minicoze-ai.trace")


# ---- contextvars：当前请求的 traceId ----

#: None 表示「本次请求没有 traceId」。刻意不用空串，因为空串与「有值」要能区分开。
_trace_id_var: contextvars.ContextVar[Optional[str]] = contextvars.ContextVar(
    "minicoze_trace_id", default=None
)


def current_trace_id() -> Optional[str]:
    """返回当前上下文的 traceId；无则 ``None``。**不做任何兜底生成。**"""
    return _trace_id_var.get()


def new_trace_id() -> str:
    """生成 32 位小写 hex。仅供测试与「上游确实是入口」的场景使用。"""
    return uuid.uuid4().hex


def normalize(raw: Optional[str]) -> Optional[str]:
    """规范化上游传入值；不合法（含 ``None``）返回 ``None``。"""
    if raw is None:
        return None
    value = raw.strip()
    if not value or len(value) > MAX_LENGTH:
        return None
    return value if _HEX32.match(value) else None


def resolve(raw: Optional[str], *, generate: Optional[bool] = None) -> str:
    """解析上游 traceId。

    Args:
        raw: HTTP 头原始值。
        generate: 是否兜底生成；``None`` 时用模块级默认值（false）。

    Returns:
        合法值原样返回；缺失或非法时返回**空串**（表示「勿发送该头」）。
    """
    normalized = normalize(raw)
    if normalized is not None:
        return normalized

    allow = _GENERATE_WHEN_MISSING if generate is None else generate
    if not allow:
        # 纯缺失也记 WARNING：说明 Java 出站注入可能漏了，属实现问题，
        # 静默降级会让它永远查不出来。豁免路径已在中间件层挡掉。
        if raw is None or not raw.strip():
            logger.warning(
                "[trace] 上游未携带 traceId，链路降级（未生成）。"
                "检查 Java→Python 出站注入；若该路径本就不该带，请加入豁免集合"
            )
        else:
            logger.warning("[trace] 上游 traceId 非法：%r，链路降级（未生成）", _abbreviate(raw))
        return ""

    generated = new_trace_id()
    logger.warning(
        "[trace] TRACE_GENERATE_WHEN_MISSING=true，已兜底生成 traceId=%s。"
        "注意：这会让「上游漏传」变得不可观测，仅限本地直连调试",
        generated,
    )
    return generated


def bind(trace_id: str) -> "contextvars.Token[Optional[str]]":
    """绑定 traceId 到当前上下文，返回 token 供 :func:`unbind` 使用。"""
    return _trace_id_var.set(trace_id or None)


def unbind(token: "contextvars.Token[Optional[str]]") -> None:
    """还原为绑定前的值；失败则降级为 ``None``。

    ⚠️ 兜底必须捕 ``Exception``：token 重复使用抛 ``RuntimeError``（非
    ``ValueError``），来自另一个 Context 也会抛。两者都不该打断业务流程。
    """
    try:
        _trace_id_var.reset(token)
    except Exception:  # noqa: BLE001 —— 见上方说明
        _trace_id_var.set(None)


def trace_headers(extra: Optional[Mapping[str, str]] = None) -> dict[str, str]:
    """把当前 traceId 注入请求头字典（只管 ``X-Trace-Id``，不管鉴权与 Content-Type）。

    ``extra`` 中已存在的键不被覆盖；无 traceId 时该键**不存在**（而非空串）。

    ⚠️ 回调 Java 的 client 实际用的是各自模块的 ``build_headers()``（要一并带上
    ``X-Service-Token``），本函数目前无调用方，仅作为通用出站注入的兜底工具。
    """
    headers: dict[str, str] = dict(extra or {})
    trace_id = current_trace_id()
    if trace_id:
        headers.setdefault(HEADER, trace_id)
    return headers


def _abbreviate(raw: str) -> str:
    """日志用：压平换行/制表并截断，防止日志注入与刷屏。"""
    flat = raw.replace("\r", "_").replace("\n", "_").replace("\t", "_")
    return flat if len(flat) <= 80 else flat[:80] + "..."


# ---- 入站：纯 ASGI 中间件 ----


class TraceContextMiddleware:
    """入站 traceId 解析中间件（原生 ASGI，不缓冲响应体）。

    流程：读头 → 规范化 → 绑定 contextvars → 放行 → 响应头回写 → 解绑。
    不用 ``BaseHTTPMiddleware`` 的原因见模块 docstring 第 2 条。
    """

    def __init__(self, app: Any, exempt_paths: Optional[Iterable[str]] = None) -> None:
        self.app = app
        self.exempt_paths = frozenset(
            exempt_paths if exempt_paths is not None else _TRACE_EXEMPT_PATHS
        )

    async def __call__(self, scope: MutableMapping[str, Any],
                        receive: Callable, send: Callable) -> None:
        if scope.get("type") != "http":
            await self.app(scope, receive, send)
            return

        path = scope.get("path", "")
        if path in self.exempt_paths:
            # 豁免路径不碰 contextvars 也不回写头：healthcheck 不是业务请求
            await self.app(scope, receive, send)
            return

        trace_id = resolve(_header_of(scope, HEADER))
        token = bind(trace_id) if trace_id else None

        async def send_wrapper(message: MutableMapping[str, Any]) -> None:
            # 只在响应头发出前回写，避免与流式响应首帧冲突
            if message.get("type") == "http.response.start":
                headers = message.setdefault("headers", [])
                if trace_id:
                    _append_header(headers, HEADER, trace_id)
            await send(message)

        try:
            await self.app(scope, receive, send_wrapper)
        finally:
            if token is not None:
                unbind(token)


def _header_of(scope: Mapping[str, Any], name: str) -> Optional[str]:
    """从 ASGI scope 里取请求头（HTTP 头名大小写不敏感，按字节小写比较）。"""
    wanted = name.lower().encode("latin-1")
    for raw_key, raw_value in scope.get("headers", []):
        if raw_key.lower() == wanted:
            try:
                return raw_value.decode("latin-1")
            except UnicodeDecodeError:
                return None
    return None


def _append_header(headers: list, name: str, value: str) -> None:
    """往 ASGI 响应头列表追加一项（已存在则不重复添加）。"""
    encoded = name.lower().encode("latin-1")
    for raw_key, _ in headers:
        if raw_key.lower() == encoded:
            return
    headers.append((encoded, value.encode("latin-1")))


# ---- 出站：httpx 客户端（请求注入 + 响应读回比对） ----

class TraceAsyncClient(httpx.AsyncClient):
    """带 traceId 透传的 httpx 异步客户端。

    请求侧注入 ``X-Trace-Id``（已显式设置则不覆盖）；响应侧读回比对，
    不一致时**只告警不改写** —— 保留下游真实行为才能定位断点。
    """

    def __init__(self, *args: Any, client_name: str = "downstream", **kwargs: Any) -> None:
        super().__init__(*args, **kwargs)
        self._client_name = client_name

    async def send(self, request: httpx.Request, *, stream: bool = False,
                   **kwargs: Any) -> httpx.Response:
        trace_id = current_trace_id()
        if trace_id and not _has_header(request, HEADER):
            request.headers[HEADER] = trace_id

        response = await super().send(request, stream=stream, **kwargs)
        self._verify_returned(request, response, trace_id)
        return response

    def _verify_returned(self, request: httpx.Request, response: httpx.Response,
                         local: Optional[str]) -> None:
        """响应侧读回比对。这是「Java 有没有真传下来」唯一的运行时证据。"""
        if not local:
            return
        remote = response.headers.get(HEADER)
        if remote and remote != local:
            logger.warning(
                "[trace] %s traceId 不一致！local=%s remote=%s url=%s —— 链路在此断开",
                self._client_name, local, remote, request.url,
            )


def _has_header(request: httpx.Request, name: str) -> bool:
    """请求是否已显式携带该头（大小写不敏感）。"""
    wanted = name.lower().encode("latin-1")
    return any(key.lower() == wanted for key in request.headers.keys())


def traced_client(*, client_name: str = "downstream",
                  base_url: Optional[str] = None,
                  timeout: Optional[float] = None,
                  **kwargs: Any) -> TraceAsyncClient:
    """构造自带 trace 透传的 ``httpx.AsyncClient``。

    ⚠️ 所有出站到 Java 的客户端都必须用它（或继承 :class:`TraceAsyncClient`），
    否则那条链路是黑盒。

    🔴 默认复用进程级共享 transport（见 :mod:`app.core.http_pool`）：
    调用方常常是「每次请求新建一个客户端」，不共享就等于每次重新
    TCP + TLS 握手。显式传 ``transport=`` 时以传入为准（测试用 MockTransport）。
    """
    kwargs.setdefault("timeout", timeout if timeout is not None else 30.0)
    # 不认环境代理，理由见 http_pool 模块说明
    kwargs.setdefault("trust_env", False)
    if "transport" not in kwargs:
        kwargs["transport"] = shared_transport()
    return TraceAsyncClient(base_url=base_url, client_name=client_name, **kwargs)


# ---- 日志：给每条日志补 traceId ----
TRACE_LOG_FORMAT = (
    "%(asctime)s %(levelname)s [%(name)s] [traceId=%(traceId)s] %(message)s"
)


class TraceIdLogFilter(logging.Filter):
    """给日志记录补 ``traceId`` 属性；取不到时填 ``-``（非请求线程本就没有）。

    🔴 **必须用 {@link #LOG_KEY} 常量，不能写死属性名**：格式串引用 ``%(traceId)s``，
    而 ``%(<name>)s`` 取的是 record 的同名属性 —— 不一致会 ``KeyError``，
    且 logging 会把它当内部错误**静默吞掉**，表现为「日志莫名全丢了」。踩过一次。
    """

    def filter(self, record: logging.LogRecord) -> bool:
        # 用 setdefault 语义：若上游已显式设置（如内部调用日志想标记子 traceId）则保留
        if not hasattr(record, LOG_KEY):
            setattr(record, LOG_KEY, current_trace_id() or "-")
        return True


#: 需要挂 Filter 的 logger（含 root 与 uvicorn 的叶子 logger）
#:
#: ⚠️ 刻意【不含 "uvicorn" 父 logger】：logging 的冒泡规则是「一条记录依次传给
#:    所有祖先 logger 的 handler」，父子都挂同一个 handler 会把同一行写多遍
#:    （实测 3 遍）。只列叶子即可全覆盖。
_LOGGER_NAMES = ("", "minicoze-ai", "uvicorn.error", "uvicorn.access")


def install_logging_trace(fmt: Optional[str] = None) -> None:
    """给 root/uvicorn 的 handler 挂 Filter 并换成带 traceId 的格式（幂等）。

    ⚠️ 必须在 ``app.core.logging.setup_logging()`` **之后**调用
    —— 否则 basicConfig 建的 handler 会被这里换掉。
    """
    formatter = logging.Formatter(fmt or TRACE_LOG_FORMAT)
    trace_filter = TraceIdLogFilter()

    for name in _LOGGER_NAMES:
        target = logging.getLogger(name)
        for handler in target.handlers:
            if not getattr(handler, "_trace_filter_installed", False):
                handler.addFilter(trace_filter)
                handler._trace_filter_installed = True  # type: ignore[attr-defined]
            handler.setFormatter(formatter)

    # 🔴 兜底：把 Filter 挂到 logging.lastResort 上。
    # 正常情况下 lastResort 不会被用到（root 有 handler），但若某处代码
    # 调了 logging.basicConfig(force=True) 把 root handler 清空，日志会走
    # lastResort —— 它是个纯 stderr handler、没有我们的 Filter，
    # 而格式里引用了 %(traceId)s，会抛 KeyError 且被 logging 静默吞掉。
    # 代价为零（正常路径根本不会走到），收益是彻底消除「日志凭空消失」。
    if not getattr(logging.lastResort, "_trace_filter_installed", False):
        logging.lastResort.addFilter(trace_filter)
        logging.lastResort._trace_filter_installed = True  # type: ignore[attr-defined]
    logging.lastResort.setFormatter(formatter)


# ---- 装配入口 ----
def install(app: Any, *, generate_when_missing: Optional[bool] = None) -> None:
    """装配中间件与日志。必须在 ``FastAPI(...)`` 构造后、首个请求到达前调用。"""
    allow = _GENERATE_WHEN_MISSING if generate_when_missing is None else generate_when_missing
    app.add_middleware(TraceContextMiddleware, exempt_paths=_TRACE_EXEMPT_PATHS)

    if allow:
        logger.warning(
            "[trace] TRACE_GENERATE_WHEN_MISSING=true —— 本次启动允许兜底生成 traceId，"
            "会掩盖「上游漏传」。仅限本地直连调试，勿用于联调或生产"
        )
    else:
        logger.info(
            "[trace] traceId 装配完成：只透传不生成，豁免路径 %s",
            sorted(_TRACE_EXEMPT_PATHS),
        )
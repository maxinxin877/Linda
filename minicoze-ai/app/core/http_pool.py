"""进程级共享的 httpx 连接池。

为什么需要它：原先 LLM 调用、插件回调、知识库检索各自 ``httpx.AsyncClient(...)``
用完即弃，每一次都是一轮全新的 TCP + TLS 握手。实测本机到上游 TLS 握手
约 60-70ms，一轮对话最坏有 3 次调用，白扔掉 180-210ms 的 TTFT ——
而这段时间对用户来说就是「点了发送之后屏幕一直不动」。

为什么不用「一个固定 base_url 的客户端」：LLM 的 base_url / api_key 是按 Agent
动态下发的（不同 Agent 挂不同服务商），不能烘进客户端。所以这里只共享
**连接池与传输层**，每次请求仍传完整 URL，由 httpx 的池按 host 复用连接。
httpx 的连接池天然按 (scheme, host, port) 分桶，多服务商共用一个池不会串。

🔴 ``trust_env=False`` 是硬要求，不是优化项：
httpx 默认会读 ``HTTP_PROXY`` / ``HTTPS_PROXY`` 环境变量。一旦某个环境里
存在代理变量（本项目历史上就有），所有模型请求会绕道代理，延迟直接翻倍，
而且报错信息完全看不出是被代理劫持了。出站请求一律不认环境代理。

连接数上限取 100：这是进程内所有并发对话共享的池，
真实压力下每轮对话最多占用 1 条到上游 + 1 条回调 Java，
100 足以覆盖 50 路并发对话，超出会按 ``max_keepalive`` 回收而不是报错。
"""

from __future__ import annotations

import httpx

__all__ = [
    "shared_client",
    "close_shared_client",
    "shared_transport",
    "close_shared_transport",
]


#: 进程级单例。``None`` 表示尚未创建或已关闭。
_client: httpx.AsyncClient | None = None

#: 供 TraceAsyncClient 等「每次新建实例」的客户端复用的底层连接池。
_transport: httpx.AsyncHTTPTransport | None = None


def shared_client() -> httpx.AsyncClient:
    """取共享客户端，首次调用时创建。

    刻意**懒创建**而不是在 import 时建：import 阶段建连接池会在测试里泄漏
    （pytest 没有 lifespan），也会让「导入模块」产生副作用。
    """
    global _client
    if _client is None or _client.is_closed:
        _client = httpx.AsyncClient(
            # 不认环境代理：见模块 docstring 的说明
            trust_env=False,
            timeout=httpx.Timeout(
                # 模型流式响应可能在两次分片之间停顿较久（推理模型思考阶段），
                # 但连接本身应该很快建立，所以 read 给宽、connect 给紧。
                connect=10.0,
                read=300.0,
                write=60.0,
                pool=10.0,
            ),
            limits=httpx.Limits(
                max_connections=100,
                max_keepalive_connections=20,
                keepalive_expiry=30.0,
            ),
        )
    return _client


async def close_shared_client() -> None:
    """关闭共享客户端（lifespan 结束时调用）。

    不关会在进程退出时留下未关闭的 socket，日志里出现一串
    "Unclosed client session"，真正的错误被淹没在里面。
    """
    global _client
    if _client is not None and not _client.is_closed:
        await _client.aclose()
    _client = None


def shared_transport() -> httpx.AsyncHTTPTransport:
    """取共享的底层传输层，供「每次新建客户端」的类复用连接池。

    为什么需要这一层：``PluginClient`` / ``WorkflowClient`` / ``KnowledgeClient``
    都继承 :class:`~app.core.trace.TraceAsyncClient`（httpx 子类），它们要的
    是「每请求注入 X-Trace-Id」这个身份，所以必须逐个实例化；但实例化
    默认会新建连接池。让它们共享同一个 transport，就同时保住了
    trace 透传与连接复用。

    🔴 ``retries=1``：连接被上游回收（idle 断开）时自动重试一次，
    避免偶发的 "Server disconnected" 直接冒成用户可见的失败。
    """
    global _transport
    if _transport is None:
        _transport = httpx.AsyncHTTPTransport(
            retries=1,
            limits=httpx.Limits(
                max_connections=100,
                max_keepalive_connections=20,
                keepalive_expiry=30.0,
            ),
        )
    return _transport


async def close_shared_transport() -> None:
    """关闭共享传输层（lifespan 结束时调用）。"""
    global _transport
    if _transport is not None:
        await _transport.aclose()
    _transport = None

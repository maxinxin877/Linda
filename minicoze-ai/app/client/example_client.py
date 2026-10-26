"""出站调用 Java 的客户端范式（骨架示例，**不含业务**）。

本文件唯一的职责：演示「Python回调 Java 时必须遵守的两条协议」，
让后续各模块新增自己的 client 时照抄结构，不会漏掉 trace 透传或内部鉴权。

———
🔑 两条硬性协议（缺一即断链/401）
①**traceId 回传**：继承 :class:`TraceAsyncClient`（或用 :func:`traced_client`）。
   它自动在请求侧注入 ``X-Trace-Id``、响应侧读回比对。
   ⚠️ 换成原生 ``httpx.AsyncClient`` → 下游日志与本侧串不起来，成为黑盒。
② **内部令牌**：回调 ``/internal/**`` 必须带 ``X-Service-Token``，
   即 ``settings.agent_internal_token``。缺失一律 401。
   ⚠️ 令牌不配置 = 启动失败（刻意设计，绝不能「未配置则放行」）。

新增业务 client 的做法：复制下面的 :class:`ExampleClient`，
改 ``client_name``、``base_url`` 与业务方法即可，**不要重写上述两条**。

示例方法 :meth:`ExampleClient.ping` 是**故意写假的** —— 它打的是 Java 侧
`/internal/ping`，该接口在骨架里并不存在，调用必然 404。
目的只是让结构可读、可复制，不是可运行的联调接口。
真实 client 请替换为业务接口（如核心B 的 ``/internal/knowledge/retrieve``）。
"""

from __future__ import annotations

import logging
from typing import Any, Dict, Optional

from app.core.config import settings
from app.core.trace import SERVICE_TOKEN_HEADER, TraceAsyncClient, current_trace_id

logger = logging.getLogger("minicoze-ai.client")

__all__ = ["ExampleClient", "DownstreamError"]


class DownstreamError(RuntimeError):
    """下游 Java 不可用（连接失败/ 超时 / 非 2xx / 响应体异常）。

    ⚠️ 与「下游正常但业务上查不到数据」严格区分：后者是正常结果，不是异常。
    调用方要据此决定「降级继续」还是「向用户报错」。
    """


class ExampleClient(TraceAsyncClient):
    """出站 client 范式：继承 ``TraceAsyncClient`` 即自动获得 traceId 透传。

    刻意写得很薄 —— 大多数 client 的全部额外工作就是构造时传
    ``client_name``（日志里靠它区分是哪个下游）与 ``base_url``。
    """

    def __init__(self, *, timeout: Optional[float] = None) -> None:
        super().__init__(
            base_url=settings.java_base_url,
            timeout=timeout if timeout is not None else settings.timeout_seconds,
            client_name="example",
        )

    async def ping(self) -> Dict[str, Any]:
        """示例方法：打一个不存在的内部接口，仅用于展示调用结构。"""
        if not settings.agent_internal_token:
            # 正常情况下启动就该失败；这里只是把「缺令牌」的表现讲清楚。
            logger.warning("[client] 未配置 %s，内部调用会被拒 401", SERVICE_TOKEN_HEADER)

        # TraceAsyncClient.send() 会自动补上 X-Trace-Id，这里只管业务头。
        headers = {"X-Service-Token": settings.agent_internal_token}
        try:
            response = await self.get("/internal/ping", headers=headers)
            response.raise_for_status()
            return response.json()
        except Exception as exc:  # noqa: BLE001 —— 统一翻译成语义化错误
            logger.warning(
                "[client] 示例调用失败 traceId=%s url=%s reason=%s",
                current_trace_id() or "-", self.base_url, exc,
            )
            raise DownstreamError(f"Java 侧不可用：{exc}") from exc
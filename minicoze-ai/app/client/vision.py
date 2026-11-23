"""视觉理解的内部通道客户端。

Python 侧只做薄壳：把「问哪张图、问什么」转给 Java，由 Java 取图并调视觉模型。
图片在 OSS（私有桶）、视觉凭据在 model_config、归属校验靠基础 B ——
三样都在 Java 侧，Python 没有也不该有这些能力。

对应 Java 接口：``POST /internal/vision/describe``（核心 E，X-Service-Token 鉴权）。
"""

from __future__ import annotations

import logging
from typing import Any, Dict, Optional

import httpx

from app.client.knowledge import SERVICE_TOKEN_HEADER, build_headers, java_url
from app.core.config import settings

logger = logging.getLogger(__name__)

__all__ = ["VISION_DESCRIBE_PATH", "describe_image"]

#: 不含 context-path，由 java_url 统一拼接
VISION_DESCRIBE_PATH = "/internal/vision/describe"

#: 视觉调用本身就要数秒，客户端超时给足；服务端内部还有一层超时
_TIMEOUT = httpx.Timeout(connect=5.0, read=60.0, write=10.0, pool=5.0)


async def describe_image(
    *,
    message_id: int,
    question: str,
    image_index: Optional[int] = None,
    trace_id: Optional[str] = None,
) -> Dict[str, Any]:
    """把问题转给 Java 侧做视觉理解。

    :returns: ``{"available": bool, "text": str|None, "reason": str|None}``
    :raises RuntimeError: 传输失败或 Java 返回非 0 业务码

    为什么失败要抛而不是返回空串：这是**工具结果**，模型需要知道
    「这次没看成」才能决定重试或如实说明。静默返回空串会让它以为
    「图片里什么都没有」，然后编一个答案。
    """
    url = java_url(VISION_DESCRIBE_PATH)
    payload: Dict[str, Any] = {"messageId": int(message_id), "question": question}
    if image_index:
        payload["imageIndex"] = int(image_index)

    # trust_env=False 是硬要求：本机与 CI 常注入 HTTP_PROXY，
    # 走代理会连到错误目标且报错信息完全指不出来
    async with httpx.AsyncClient(timeout=_TIMEOUT, trust_env=False) as client:
        response = await client.post(
            url, json=payload, headers=build_headers(trace_id))
        response.raise_for_status()
        body = response.json()

    code = body.get("code")
    if code != 0:
        raise RuntimeError(f"视觉接口返回业务错误 code={code} message={body.get('message')}")

    data = body.get("data") or {}
    logger.info(
        "[vision] 工具调用返回 available=%s traceId=%s messageId=%s",
        data.get("available"), trace_id or "-", message_id,
    )
    return data


# 显式引用一下配置项，提醒后来者：本客户端依赖 java_base_url / token 已配置，
# 缺了会在这里就报连接失败，而不是在 Java 侧报 401。
_ = (settings.java_base_url, SERVICE_TOKEN_HEADER)
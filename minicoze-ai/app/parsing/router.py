"""``POST /internal/parse/pdf-tables``：Java → Python 的表格识别接口。

只被 Java 的 Standard 解析策略调用；返回 JSON（非流式）：

    {"tables": [{"page": 3, "rows": [["a", "b"], ["1", "2"]]}], "warnings": []}

鉴权：与 Java 侧内部令牌同源。``AGENT_INTERNAL_TOKEN`` 未配置时放行（仅本地开发），
配置了就必须匹配 ``X-Service-Token``，否则 401。
"""

from __future__ import annotations

import base64
import logging
from typing import List, Optional

from fastapi import APIRouter, Depends, Header, HTTPException
from pydantic import BaseModel, Field

from app.core.config import settings
from app.parsing.pdf_tables import MAX_BYTES, MAX_PAGES, TablesUnavailable, extract_tables

logger = logging.getLogger("minicoze-ai.parsing.router")

router = APIRouter(prefix="/internal/parse", tags=["parsing"])


class PdfTablesRequest(BaseModel):
    pdfBase64: str = Field(..., min_length=1)
    pages: List[int] = Field(default_factory=list)


def require_internal_token(
    x_service_token: Optional[str] = Header(default=None, alias="X-Service-Token")
) -> None:
    """内部令牌校验：未配置令牌时放行（本地开发），配置后必须匹配。"""
    expected = settings.agent_internal_token
    if expected and x_service_token != expected:
        raise HTTPException(status_code=401, detail="invalid service token")


@router.post("/pdf-tables", dependencies=[Depends(require_internal_token)])
async def pdf_tables(request: PdfTablesRequest) -> dict:
    try:
        raw = base64.b64decode(request.pdfBase64, validate=True)
    except Exception as exc:  # noqa: BLE001
        raise HTTPException(status_code=400, detail=f"pdfBase64 非法：{exc}") from exc

    if len(raw) > MAX_BYTES:
        raise HTTPException(status_code=413, detail="PDF 超过 20MB")

    pages = request.pages or []
    if len(pages) > MAX_PAGES:
        pages = pages[:MAX_PAGES]

    try:
        result = extract_tables(raw, pages)
    except TablesUnavailable as exc:
        # 依赖缺失/解析不支持：调用方应降级为纯文本，而不是把整篇文档判失败
        raise HTTPException(status_code=503, detail=str(exc)) from exc

    logger.info("[parsing] 表格识别 pageCount=%s tables=%s warnings=%s",
                len(pages), len(result["tables"]), len(result["warnings"]))
    return result
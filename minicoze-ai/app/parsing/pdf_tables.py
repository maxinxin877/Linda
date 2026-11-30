"""PDF 表格识别子服务（pdfplumber）。

Java 侧在 Standard 策略命中时调用本模块：Java 负责探测/编排/切片，
Python 只回答「这些页里有哪些表格」。不读 OSS、不写库、不做切片。

设计约束：
- 延迟导入 pdfplumber：没装依赖时其它路由照常工作，只有本端点返回 503；
- 输入页号由 Java 决定（已是候选页），这里再兜一层范围校验；
- 单元格 None → 空串，整行为空的丢弃；少于 2 行不算表格。
"""

from __future__ import annotations

import io
import logging
from typing import Any, Dict, List

logger = logging.getLogger("minicoze-ai.parsing.pdf_tables")

#: 单次最多处理多少页（与 Java 侧 maxPagesPerCall 对齐）
MAX_PAGES = 30
#: 单次最大字节数（Java 侧已限制，这里再兜一层）
MAX_BYTES = 20 * 1024 * 1024


class TablesUnavailable(RuntimeError):
    """pdfplumber 未安装 / 无法解析（调用方降级为纯文本）。"""


def extract_tables(pdf_bytes: bytes, pages: List[int], max_pages: int = MAX_PAGES) -> Dict[str, Any]:
    """提取指定页的表格。

    Returns:
        ``{"tables": [{"page": int, "rows": [[str]]}], "warnings": [str]}``
    """
    if not pdf_bytes:
        raise TablesUnavailable("PDF 内容为空")

    try:
        import pdfplumber  # 延迟导入：未安装不影响其它路由
    except ImportError as exc:  # pragma: no cover - 部署依赖问题
        raise TablesUnavailable("pdfplumber 未安装") from exc

    warnings: List[str] = []
    tables: List[Dict[str, Any]] = []

    try:
        with pdfplumber.open(io.BytesIO(pdf_bytes)) as pdf:
            total = len(pdf.pages)
            selected = [p for p in pages if isinstance(p, int) and 1 <= p <= total][:max_pages]
            if not selected:
                warnings.append(f"没有可处理的页（请求 {len(pages)} 页，文档共 {total} 页）")
            for page_no in selected:
                page = pdf.pages[page_no - 1]
                try:
                    found = page.extract_tables() or []
                except Exception as exc:  # noqa: BLE001 - 单页失败不影响其它页
                    logger.warning("[parsing] page %s 表格识别失败：%s", page_no, exc)
                    warnings.append(f"page {page_no}: 表格识别失败（{type(exc).__name__}）")
                    continue

                for table in found:
                    rows = _normalize(table)
                    if len(rows) >= 2:
                        tables.append({"page": page_no, "rows": rows})
    except TablesUnavailable:
        raise
    except Exception as exc:  # noqa: BLE001 - 交给路由转 500/降级
        raise TablesUnavailable(f"PDF 解析失败：{exc}") from exc

    return {"tables": tables, "warnings": warnings}


def _normalize(table: List[List[Any]]) -> List[List[str]]:
    """单元格规范化为字符串，丢弃全空行。"""
    rows: List[List[str]] = []
    for row in table or []:
        cells = [("" if cell is None else str(cell)).strip() for cell in row or []]
        if any(cells):
            rows.append(cells)
    return rows
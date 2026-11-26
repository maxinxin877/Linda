"""MinerU 整篇解析适配器（本地 CLI 兜底）。

只做两件事：把 PDF 字节交给 MinerU（middle_json 格式），把结果映射成
知识库的块契约（heading / paragraph / table / code + 页码）。

为什么走 subprocess 而不是 import mineru：
- MinerU 的依赖（torch/onnx/llama.cpp）很重，装在 ai-service 的 venv 里会拖大镜像；
- 本机/服务器把 MinerU 装成独立环境（如 D:\\mineru\\.venv），用 MINERU_CLI 指向它即可；
- 解析是 CPU/GPU 密集的，隔离进程也方便超时后 kill。

输出契约与路由一致：{"pages": int, "blocks": [{type,text,level,page}], "warnings": []}。
"""

from __future__ import annotations

import base64
import glob
import html
import json
import logging
import os
import re
import subprocess
import tempfile
import time
from typing import Any, Dict, List, Optional

logger = logging.getLogger("minicoze-ai.parsing.mineru")

#: MinerU CLI 路径（默认指向本机独立环境）
DEFAULT_CLI = r"D:\mineru\.venv\Scripts\mineru-kit.exe"
#: 单次解析超时（秒）：整篇论文/合同通常 10s~2min，600s 是保护上限
DEFAULT_TIMEOUT = int(os.getenv("MINERU_TIMEOUT", "600"))
#: 默认档位；flash 最快、standard 质量更好
DEFAULT_TIER = os.getenv("MINERU_TIER", "standard")
#: 单次最大输入（字节）
MAX_BYTES = 50 * 1024 * 1024

_HEADING_TYPES = {"doc_title", "paragraph_title"}
_PARAGRAPH_TYPES = {"text", "list", "index", "code"}


class MineruUnavailable(RuntimeError):
    """CLI 不可用 / 解析失败（调用方降级为常规补扫）。"""


def cli_path() -> str:
    return os.getenv("MINERU_CLI", DEFAULT_CLI)


def available() -> bool:
    return os.path.exists(cli_path())


def parse_pdf_bytes(pdf_bytes: bytes, tier: Optional[str] = None) -> Dict[str, Any]:
    if not pdf_bytes:
        raise MineruUnavailable("PDF 内容为空")
    if len(pdf_bytes) > MAX_BYTES:
        raise MineruUnavailable("PDF 超过 50MB，MinerU 拒绝处理")

    cli = cli_path()
    if not os.path.exists(cli):
        raise MineruUnavailable(f"MinerU CLI 不存在：{cli}（配置 MINERU_CLI）")

    with tempfile.TemporaryDirectory(prefix="mineru-") as tmp:
        source = os.path.join(tmp, "input.pdf")
        output = os.path.join(tmp, "result.json")
        with open(source, "wb") as fp:
            fp.write(pdf_bytes)

        cmd = [cli, "parse", source, "-o", output, "--format", "middle_json",
               "--tier", tier or DEFAULT_TIER]
        started = time.time()
        try:
            proc = subprocess.run(cmd, capture_output=True, text=True,
                                  timeout=DEFAULT_TIMEOUT, encoding="utf-8", errors="ignore")
        except subprocess.TimeoutExpired as exc:
            raise MineruUnavailable(f"MinerU 解析超时（>{DEFAULT_TIMEOUT}s）") from exc
        except OSError as exc:
            raise MineruUnavailable(f"MinerU 无法启动：{exc}") from exc

        if proc.returncode != 0:
            tail = (proc.stderr or proc.stdout or "").strip().splitlines()[-3:]
            raise MineruUnavailable(f"MinerU 解析失败（exit {proc.returncode}）：{' | '.join(tail)}")

        json_file = output if os.path.isfile(output) else _find_json(output)
        if not json_file:
            raise MineruUnavailable("MinerU 未产出 middle_json")
        with open(json_file, "r", encoding="utf-8") as fp:
            data = json.load(fp)

    pages = data.get("pages") or []
    blocks: List[Dict[str, Any]] = []
    for page in pages:
        page_no = int(page.get("page_idx", 0)) + 1
        for block in page.get("blocks") or []:
            mapped = _to_block(block, page_no)
            if mapped:
                blocks.append(mapped)

    logger.info("[mineru] 解析完成 pages=%s blocks=%s cost=%.1fs",
                len(pages), len(blocks), time.time() - started)
    return {"pages": len(pages), "blocks": blocks,
            "warnings": [] if blocks else ["MinerU 未解析出任何块"]}


def _find_json(path: str) -> Optional[str]:
    if os.path.isdir(path):
        files = glob.glob(os.path.join(path, "**", "*.json"), recursive=True)
        return files[0] if files else None
    return path if os.path.isfile(path) else None


def _to_block(block: Dict[str, Any], page_no: int) -> Optional[Dict[str, Any]]:
    kind = block.get("type")
    text = _block_text(block)
    if not text:
        return None
    if kind in _HEADING_TYPES:
        level = block.get("level")
        if not isinstance(level, int) or level <= 0:
            level = 1 if kind == "doc_title" else 2
        return {"type": "heading", "text": text, "level": min(level, 6), "page": page_no}
    if kind == "table":
        gfm = _table_to_gfm(block)
        if gfm:
            return {"type": "table", "text": gfm, "level": 0, "page": page_no}
        return {"type": "paragraph", "text": text, "level": 0, "page": page_no}
    if kind in _PARAGRAPH_TYPES:
        return {"type": "code" if kind == "code" else "paragraph",
                "text": text, "level": 0, "page": page_no}
    # image / equation / aside_text / page_footnote 等：不进入切片（图片没有文本，
    # 页脚是噪声；公式保留原样进正文意义不大）
    return None


def _block_text(block: Dict[str, Any]) -> str:
    parts: List[str] = []
    for item in block.get("content") or []:
        value = item.get("content")
        if value:
            parts.append(str(value))
    text = "".join(parts).strip()
    if not text and block.get("type") == "table":
        text = _table_to_gfm(block) or ""
    return text


def _table_to_gfm(block: Dict[str, Any]) -> str:
    body = block.get("table_body") or block.get("html") or ""
    if not body:
        return ""
    rows = re.findall(r"<tr[^>]*>(.*?)</tr>", body, flags=re.S | re.I)
    parsed: List[List[str]] = []
    for row in rows:
        cells = re.findall(r"<t[dh][^>]*>(.*?)</t[dh]>", row, flags=re.S | re.I)
        cleaned = [_strip_tags(html.unescape(cell)).replace("\n", " ").strip() for cell in cells]
        if any(cleaned):
            parsed.append(cleaned)
    if not parsed:
        return ""
    width = max(len(row) for row in parsed)
    lines = []
    for index, row in enumerate(parsed):
        padded = row + [""] * (width - len(row))
        lines.append("| " + " | ".join(cell.replace("|", "\\|") for cell in padded) + " |")
        if index == 0:
            lines.append("|" + " --- |" * width)
    return "\n".join(lines)


def _strip_tags(value: str) -> str:
    return re.sub(r"<[^>]+>", "", value)


def decode_base64(payload: str) -> bytes:
    return base64.b64decode(payload, validate=True)
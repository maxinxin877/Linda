#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
MiniCoze 工作流查询接口并发压测
================================
目标：GET /api/workflows（核心 C）
模型：固定并发 worker 数，每个 worker 串行发 N 次，凑满总请求数
      —— 比「一次性 gather 1000 个协程」更接近真实网关行为，
         也避免把「并发数」偷偷放大成 1000。

客户端连接池上限刻意设成 >= 并发数，
是为了让「连接池打爆」只可能发生在服务端（Hikari），而不是压测机自己。

用法：
    python perf/workflow_query_load.py
    python perf/workflow_query_load.py --url http://localhost:8080/api/workflows \
        --concurrency 100 --total 1000 --rounds 2
"""
from __future__ import annotations

import argparse
import asyncio
import json
import os
import platform
import statistics
import sys
import time
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from datetime import datetime

import httpx

DEFAULT_URL = "http://localhost:8080/api/workflows"


# --------------------------------------------------------------------------- #
# 数据结构
# --------------------------------------------------------------------------- #
@dataclass
class Sample:
    seq: int
    start_offset: float   # 相对压测起点的秒数
    rt_ms: float
    status: int | None
    bytes: int
    error_type: str | None = None
    error_msg: str | None = None
    body: str | None = None


@dataclass
class RoundResult:
    name: str
    concurrency: int
    total: int
    wall_s: float
    samples: list[Sample] = field(default_factory=list)
    abort_reason: str | None = None


# --------------------------------------------------------------------------- #
# 单请求
# --------------------------------------------------------------------------- #
async def hit(client: httpx.AsyncClient, url: str, seq: int, t_origin: float) -> Sample:
    t0 = time.perf_counter()
    try:
        # 🔴 必须传绝对 URL：httpx 会把 base_url 规范成带尾斜杠的路径，
        #    而 Spring 6 默认不匹配尾斜杠 —— 会静默全变 404。
        resp = await client.get(url)
        rt = (time.perf_counter() - t0) * 1000.0
        body = resp.text or ""
        ok = False
        if resp.status_code == 200:
            # 业务码也要校验：HTTP 200 + code!=0 依然是失败
            try:
                ok = resp.json().get("code") == 0
            except Exception:
                ok = False
        err_type = None if ok else ("HTTP_%d" % resp.status_code)
        return Sample(
            seq=seq,
            start_offset=t0 - t_origin,
            rt_ms=rt,
            status=resp.status_code,
            bytes=len(resp.content),
            error_type=err_type,
            error_msg=None if ok else body[:500],
            body=body[:1000] if not ok else None,
        )
    except Exception as e:  # noqa: BLE001 —— 压测就是要抓全
        rt = (time.perf_counter() - t0) * 1000.0
        return Sample(
            seq=seq,
            start_offset=t0 - t_origin,
            rt_ms=rt,
            status=None,
            bytes=0,
            error_type=type(e).__name__,
            error_msg=(str(e) or repr(e))[:500],
        )


async def run_round(
    name: str,
    url: str,
    concurrency: int,
    total: int,
    read_timeout: float,
    overall_timeout: float,
) -> RoundResult:
    queue: asyncio.Queue[int] = asyncio.Queue()
    for i in range(total):
        queue.put_nowait(i)

    samples: list[Sample] = []
    t_origin = time.perf_counter()

    limits = httpx.Limits(
        max_connections=max(concurrency * 2, 200),
        max_keepalive_connections=max(concurrency * 2, 200),
        keepalive_expiry=30.0,
    )
    timeout = httpx.Timeout(connect=5.0, read=read_timeout, write=5.0, pool=read_timeout)

    async with httpx.AsyncClient(
        limits=limits,
        timeout=timeout,
        headers={"Accept": "application/json", "Connection": "keep-alive"},
    ) as client:
        async def worker() -> None:
            while True:
                try:
                    seq = queue.get_nowait()
                except asyncio.QueueEmpty:
                    return
                samples.append(await hit(client, url, seq, t_origin))

        try:
            await asyncio.wait_for(
                asyncio.gather(*(worker() for _ in range(concurrency))),
                timeout=overall_timeout,
            )
            abort = None
        except asyncio.TimeoutError:
            abort = f"整体超时：{overall_timeout}s 内未完成"

    wall = time.perf_counter() - t_origin
    return RoundResult(name=name, concurrency=concurrency, total=total,
                       wall_s=wall, samples=samples, abort_reason=abort)


# --------------------------------------------------------------------------- #
# 统计
# --------------------------------------------------------------------------- #
def pct(sorted_vals: list[float], p: float) -> float:
    if not sorted_vals:
        return 0.0
    k = (len(sorted_vals) - 1) * p
    lo, hi = int(k), min(int(k) + 1, len(sorted_vals) - 1)
    return sorted_vals[lo] + (sorted_vals[hi] - sorted_vals[lo]) * (k - lo)


def summarize(r: RoundResult) -> dict:
    rts = sorted(s.rt_ms for s in r.samples)
    success = [s for s in r.samples if s.error_type is None]
    failed = [s for s in r.samples if s.error_type is not None]
    status_counter = Counter(
        (s.status if s.status is not None else s.error_type) for s in r.samples
    )
    err_counter = Counter(
        s.error_type for s in failed if s.error_type is not None
    )

    # 时间轴：每秒完成数与失败数，用于看是否出现悬崖
    timeline: dict[int, list[int]] = defaultdict(lambda: [0, 0])
    for s in r.samples:
        bucket = int(s.start_offset)
        timeline[bucket][0 if s.error_type is None else 1] += 1

    return {
        "name": r.name,
        "concurrency": r.concurrency,
        "planned": r.total,
        "done": len(r.samples),
        "wall_s": round(r.wall_s, 3),
        "rps": round(len(r.samples) / r.wall_s, 2) if r.wall_s else 0,
        "success": len(success),
        "failed": len(failed),
        "success_rate": round(len(success) / len(r.samples) * 100, 2) if r.samples else 0,
        "rt_avg": round(statistics.fmean(rts), 2) if rts else 0,
        "rt_min": round(rts[0], 2) if rts else 0,
        "rt_p50": round(pct(rts, 0.50), 2),
        "rt_p90": round(pct(rts, 0.90), 2),
        "rt_p95": round(pct(rts, 0.95), 2),
        "rt_p99": round(pct(rts, 0.99), 2),
        "rt_max": round(rts[-1], 2) if rts else 0,
        "status": dict(status_counter),
        "error_types": dict(err_counter),
        "abort": r.abort_reason,
        "timeline": {k: v for k, v in sorted(timeline.items())},
    }


def fmt_errs(samples: list[Sample], limit: int = 5) -> list[dict]:
    """按 (错误类型 + 报文前 120 字) 归类，避免 1000 条一样的东西刷屏"""
    seen: dict[str, dict] = {}
    for s in samples:
        if s.error_type is None:
            continue
        key = f"{s.error_type}|{(s.error_msg or '')[:120]}"
        if key not in seen:
            seen[key] = {"count": 0, "type": s.error_type,
                         "msg": (s.error_msg or "")[:600], "sample_status": s.status}
        seen[key]["count"] += 1
    return sorted(seen.values(), key=lambda x: -x["count"])[:limit]


# --------------------------------------------------------------------------- #
# 报告
# --------------------------------------------------------------------------- #
def markdown_report(url: str, rounds: list[RoundResult], meta: dict) -> str:
    L: list[str] = []
    L.append("# MiniCoze 工作流查询接口 · 并发压测报告")
    L.append("")
    L.append(f"- 目标接口：`GET {url}`")
    L.append(f"- 压测时间：{meta['started_at']}")
    L.append(f"- 压测机：{meta['host']} / Python {meta['python']}")
    L.append(f"- 压测模型：固定并发 worker，每个 worker 串行发请求，凑满总请求数")
    L.append("")
    L.append("## 一、总览")
    L.append("")
    L.append("| 轮次 | 并发 | 计划 | 完成 | 总耗时(s) | RPS | 成功 | 失败 | 成功率 | 平均RT(ms) | P95(ms) | P99(ms) | 最大RT(ms) |")
    L.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|")
    for r in rounds:
        s = summarize(r)
        L.append(
            f"| {s['name']} | {s['concurrency']} | {s['planned']} | {s['done']} | "
            f"{s['wall_s']} | {s['rps']} | {s['success']} | {s['failed']} | "
            f"{s['success_rate']}% | {s['rt_avg']} | {s['rt_p95']} | {s['rt_p99']} | {s['rt_max']} |"
        )
    L.append("")

    for r in rounds:
        s = summarize(r)
        L.append(f"## 二、{s['name']} 明细")
        L.append("")
        if s["abort"]:
            L.append(f"> ⚠️ {s['abort']}")
            L.append("")
        L.append(f"- 响应码分布：`{s['status']}`")
        L.append(f"- 异常类型分布：`{s['error_types']}`")
        L.append(f"- RT 分位：min {s['rt_min']} / p50 {s['rt_p50']} / p90 {s['rt_p90']} "
                 f"/ p95 {s['rt_p95']} / p99 {s['rt_p99']} / max {s['rt_max']} ms")
        L.append("")
        if s["timeline"]:
            L.append("| 第 N 秒 | 成功 | 失败 |")
            L.append("|---|---|---|")
            for k, v in s["timeline"].items():
                L.append(f"| {k} | {v[0]} | {v[1]} |")
            L.append("")
        errs = fmt_errs(r.samples)
        if errs:
            L.append("### 失败样本（按报文归类，已去重）")
            L.append("")
            for e in errs:
                L.append(f"**×{e['count']}  `{e['type']}`**")
                L.append("")
                L.append("```")
                L.append(e["msg"])
                L.append("```")
                L.append("")
    return "\n".join(L)


# --------------------------------------------------------------------------- #
# 入口
# --------------------------------------------------------------------------- #
def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default=DEFAULT_URL)
    ap.add_argument("--concurrency", type=int, default=100)
    ap.add_argument("--total", type=int, default=1000)
    ap.add_argument("--rounds", type=int, default=2)
    ap.add_argument("--read-timeout", type=float, default=20.0)
    ap.add_argument("--overall-timeout", type=float, default=180.0)
    ap.add_argument("--out-dir", default=os.path.dirname(os.path.abspath(__file__)))
    args = ap.parse_args()

    started_at = datetime.now().isoformat(timespec="seconds")
    print(f"[perf] target={args.url} concurrency={args.concurrency} "
          f"total={args.total} rounds={args.rounds}")

    # 冒烟：先确认接口活着，避免对着 404/401 压一千次
    try:
        with httpx.Client(timeout=10.0) as c:
            r = c.get(args.url)
        print(f"[perf] smoke status={r.status_code} bytes={len(r.content)}")
        if r.status_code != 200:
            print("[perf] ABORT: 接口非 200，先解决可用性再压测", file=sys.stderr)
            return 2
    except Exception as e:  # noqa: BLE001
        print(f"[perf] ABORT: 冒烟请求失败 {type(e).__name__}: {e}", file=sys.stderr)
        return 2

    rounds: list[RoundResult] = []
    for i in range(args.rounds):
        name = "Round1（冷启动后首轮）" if i == 0 else f"Round{i + 1}（热态复跑）"
        print(f"[perf] running {name} ...")
        res = asyncio.run(
            run_round(name, args.url, args.concurrency, args.total,
                      args.read_timeout, args.overall_timeout)
        )
        rounds.append(res)
        s = summarize(res)
        print(f"[perf] {name}: done={s['done']} ok={s['success']} fail={s['failed']} "
              f"wall={s['wall_s']}s rps={s['rps']} avg={s['rt_avg']}ms "
              f"p95={s['rt_p95']}ms max={s['rt_max']}ms errs={s['error_types']}")
        time.sleep(2)  # 轮次之间让服务端连接/线程回落，避免上一轮尾巴污染下一轮

    meta = {
        "started_at": started_at,
        "host": f"{platform.system()} {platform.release()}",
        "python": platform.python_version(),
        "httpx": httpx.__version__,
    }
    stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
    os.makedirs(args.out_dir, exist_ok=True)
    md_path = os.path.join(args.out_dir, f"report-{stamp}.md")
    json_path = os.path.join(args.out_dir, f"raw-{stamp}.json")

    with open(md_path, "w", encoding="utf-8") as f:
        f.write(markdown_report(args.url, rounds, meta))

    raw = {
        "meta": {**meta, "url": args.url, "concurrency": args.concurrency,
                 "total": args.total, "rounds": args.rounds},
        "rounds": [
            {
                **summarize(r),
                "errors": fmt_errs(r.samples, limit=20),
                "samples": [s.__dict__ for s in r.samples],
            }
            for r in rounds
        ],
    }
    with open(json_path, "w", encoding="utf-8") as f:
        json.dump(raw, f, ensure_ascii=False, indent=1)

    print(f"[perf] report -> {md_path}")
    print(f"[perf] raw    -> {json_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

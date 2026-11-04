#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""工作流写接口压测：POST /api/workflows/run

与读接口脚本同构（固定并发 worker / 完整错误采集），区别只在请求体。
每个请求带唯一 toolCallId（默认前缀 perfw_），便于事后在库里精确数出
「本批实际新增了多少条 workflow_run」。

用法：
    python perf/run_write_load.py --concurrency 30 --total 100
"""
from __future__ import annotations

import argparse
import asyncio
import json
import platform
import statistics
import sys
import time
from collections import Counter
from dataclasses import dataclass, field
from datetime import datetime

import httpx

DEFAULT_URL = "http://localhost:8080/api/workflows/run"
DEFAULT_WF = "2111283517483900929"  # summary_flow_2：只有 start 节点，不烧 LLM token


@dataclass
class Sample:
    seq: int
    rt_ms: float
    status: int | None
    error_type: str | None
    error_msg: str | None
    body: str | None
    run_id: str | None = None
    tool_call_id: str | None = None


@dataclass
class Round:
    name: str
    wall_s: float = 0.0
    samples: list[Sample] = field(default_factory=list)


def build_body(workflow_id: str, seq: int, prefix: str) -> dict:
    return {
        "workflowId": workflow_id,
        "agentId": "1001",
        "toolCallId": f"{prefix}{seq:04d}",
        "inputParams": {"text": f"perf-write-{seq:04d}"},
    }


async def hit(client: httpx.AsyncClient, url: str, workflow_id: str, seq: int, prefix: str) -> Sample:
    t0 = time.perf_counter()
    body = build_body(workflow_id, seq, prefix)
    try:
        r = await client.post(url, json=body)
        rt = (time.perf_counter() - t0) * 1000.0
        text = r.text or ""
        ok = False
        run_id = None
        if r.status_code == 200:
            try:
                payload = r.json()
                ok = payload.get("code") == 0 and bool(payload.get("data", {}).get("success"))
                run_id = (payload.get("data") or {}).get("runId")
            except Exception:
                ok = False
        return Sample(
            seq=seq, rt_ms=rt, status=r.status_code,
            error_type=None if ok else f"HTTP_{r.status_code}",
            error_msg=None if ok else text[:800],
            body=None if ok else text[:1500],
            run_id=run_id, tool_call_id=body["toolCallId"],
        )
    except Exception as e:  # noqa: BLE001
        rt = (time.perf_counter() - t0) * 1000.0
        return Sample(seq=seq, rt_ms=rt, status=None, error_type=type(e).__name__,
                      error_msg=(str(e) or repr(e))[:800], body=None,
                      tool_call_id=body["toolCallId"])


async def run_round(name: str, url: str, wf: str, concurrency: int, total: int,
                    timeout: float, prefix: str) -> Round:
    q: asyncio.Queue[int] = asyncio.Queue()
    for i in range(total):
        q.put_nowait(i)
    samples: list[Sample] = []
    t0 = time.perf_counter()
    limits = httpx.Limits(max_connections=concurrency * 2,
                          max_keepalive_connections=concurrency * 2)
    to = httpx.Timeout(connect=5.0, read=timeout, write=5.0, pool=timeout)
    async with httpx.AsyncClient(limits=limits, timeout=to,
                                 headers={"Content-Type": "application/json"}) as client:
        async def worker() -> None:
            while True:
                try:
                    seq = q.get_nowait()
                except asyncio.QueueEmpty:
                    return
                samples.append(await hit(client, url, wf, seq, prefix))

        await asyncio.gather(*(worker() for _ in range(concurrency)))
    return Round(name=name, wall_s=time.perf_counter() - t0, samples=samples)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default=DEFAULT_URL)
    ap.add_argument("--workflow-id", default=DEFAULT_WF)
    ap.add_argument("--concurrency", type=int, default=30)
    ap.add_argument("--total", type=int, default=100)
    ap.add_argument("--prefix", default="perfw_")
    ap.add_argument("--timeout", type=float, default=60.0)
    ap.add_argument("--out-dir", default=r"D:\Coze\MiniCoze\perf\write")
    args = ap.parse_args()

    print(f"[perf] POST {args.url} wf={args.workflow_id} "
          f"concurrency={args.concurrency} total={args.total} prefix={args.prefix}")

    # 冒烟：单发一次，确认接口与工作流可用
    with httpx.Client(timeout=60.0) as c:
        r = c.post(args.url, json=build_body(args.workflow_id, 9999, args.prefix + "smoke_"))
    print(f"[perf] smoke status={r.status_code} body={r.text[:200]}")
    if r.status_code != 200:
        print("[perf] ABORT: 冒烟失败，先修可用性", file=sys.stderr)
        return 2

    rounds = [asyncio.run(run_round("写接口 30/100", args.url, args.workflow_id,
                                    args.concurrency, args.total, args.timeout, args.prefix))]

    r = rounds[0]
    rts = sorted(s.rt_ms for s in r.samples)
    ok = [s for s in r.samples if s.error_type is None]
    fail = [s for s in r.samples if s.error_type is not None]
    print(f"[perf] done={len(r.samples)} ok={len(ok)} fail={len(fail)} "
          f"wall={r.wall_s:.2f}s rps={len(r.samples)/r.wall_s:.1f} "
          f"avg={statistics.fmean(rts):.0f}ms max={rts[-1]:.0f}ms")
    print(f"[perf] status={dict(Counter(s.status for s in r.samples))}")
    print(f"[perf] error_types={dict(Counter(s.error_type for s in fail))}")
    for s in fail[:3]:
        print(f"--- sample fail seq={s.seq} status={s.status} rt={s.rt_ms:.0f}ms\n{s.body}")

    stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
    import os
    os.makedirs(args.out_dir, exist_ok=True)
    out = os.path.join(args.out_dir, f"write-{stamp}.json")
    with open(out, "w", encoding="utf-8") as f:
        json.dump({"meta": {"url": args.url, "wf": args.workflow_id, "prefix": args.prefix,
                            "concurrency": args.concurrency, "total": args.total,
                            "host": platform.platform(), "at": stamp},
                   "wall_s": r.wall_s,
                   "samples": [s.__dict__ for s in r.samples]}, f, ensure_ascii=False, indent=1)
    print(f"[perf] raw -> {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

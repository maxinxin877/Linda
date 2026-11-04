#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""把多进程压测的 raw-*.json 汇总成一份统计。

用法：
    python perf/aggregate.py "perf/multiA/perf/multiB"      # 目录列表
    python perf/aggregate.py "perf/step800"                  # 单个目录（递归找 raw-*.json）
"""
from __future__ import annotations

import glob
import json
import os
import statistics
import sys
from collections import Counter


def collect(paths: list[str]) -> list[str]:
    files: list[str] = []
    for p in paths:
        if os.path.isdir(p):
            files += glob.glob(os.path.join(p, "**", "raw-*.json"), recursive=True)
        else:
            files += glob.glob(p, recursive=True)
    return sorted(set(files))


def main() -> int:
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    files = collect(sys.argv[1:])
    if not files:
        print("no raw-*.json found", file=sys.stderr)
        return 2

    samples: list[float] = []
    status: Counter = Counter()
    errs: Counter = Counter()
    walls: list[float] = []
    done = ok = fail = 0
    err_bodies: list[str] = []

    for f in files:
        r = json.load(open(f, encoding="utf-8"))["rounds"][0]
        done += r["done"]; ok += r["success"]; fail += r["failed"]
        walls.append(r["wall_s"])
        for k, v in r["status"].items():
            status[str(k)] += v
        for k, v in r["error_types"].items():
            errs[k] += v
        for s in r["samples"]:
            samples.append(s["rt_ms"])
            if s.get("error_type") and s.get("body") and len(err_bodies) < 3:
                err_bodies.append(f"{s['error_type']}: {s['body'][:400]}")

    samples.sort()
    n = len(samples)

    def pct(p: float) -> float:
        k = (n - 1) * p
        lo = int(k); hi = min(lo + 1, n - 1)
        return samples[lo] + (samples[hi] - samples[lo]) * (k - lo)

    wall = max(walls)
    print(f"files      : {len(files)}")
    print(f"requests   : {done}  (ok={ok} fail={fail})")
    print(f"wall       : {wall:.2f}s    throughput: {done / wall:.1f} req/s")
    print(f"RT avg     : {statistics.fmean(samples):.1f} ms")
    print(f"RT p50/p90 : {pct(.50):.0f} / {pct(.90):.0f} ms")
    print(f"RT p95/p99 : {pct(.95):.0f} / {pct(.99):.0f} ms")
    print(f"RT min/max : {samples[0]:.0f} / {samples[-1]:.0f} ms")
    print(f"status     : {dict(status)}")
    print(f"errors     : {dict(errs) or '{}'}")
    print(f">3000ms    : {sum(1 for x in samples if x > 3000)}  >5000ms: {sum(1 for x in samples if x > 5000)}")
    for b in err_bodies:
        print("BODY:", b)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

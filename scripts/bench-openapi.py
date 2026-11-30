# -*- coding: utf-8 -*-
"""核心 D 对外接口压测基线。

为什么要有基线：现在没有数字，线上变慢时无法判断是我们还是上游。
有了基线，再看一次就知道差在哪一层。

测的是**核心 D 自身的开销**：模型层用 scripts/mock-llm-server.py 替掉（本地即时返回），
否则真实模型的排队和首字抖动能盖住核心 D 的鉴权、限流、账本、SSE 透传成本。

只用标准库（urllib + threading），不要求装 requests，任何一台机器都能跑。

用法：
    # 1. 起假模型
    python scripts/mock-llm-server.py

    # 2. 起后端，模型配置 Base URL 指向 http://127.0.0.1:8099/v1

    # 3. 压测
    python scripts/bench-openapi.py --key sk-xxx --path /v1/agents/stream \\
        --concurrency 8 --requests 200

输出一张 markdown 表，可直接贴进验收文档。
"""
import argparse
import json
import statistics
import threading
import time
import urllib.error
import urllib.request

BODY = json.dumps(
    {"messages": [{"role": "user", "content": "压测请求"}]}, ensure_ascii=False
).encode("utf-8")


class Result:
    __slots__ = ("ok", "status", "elapsed_ms", "code", "bytes")

    def __init__(self, ok, status, elapsed_ms, code, size):
        self.ok = ok
        self.status = status
        self.elapsed_ms = elapsed_ms
        self.code = code
        self.bytes = size


def one_request(url, key, timeout):
    """发一次请求并读完整个响应体。

    流式接口必须读到 EOF 才算一次完整调用 —— 只发不读会把服务端的背压
    和小缓冲都测没，得出的 P99 会明显偏乐观。
    """
    req = urllib.request.Request(url, data=BODY, method="POST")
    req.add_header("Authorization", "Bearer " + key)
    req.add_header("Content-Type", "application/json")
    req.add_header("Accept", "text/event-stream, application/json")

    started = time.perf_counter()
    status = 0
    code = None
    size = 0
    ok = False

    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            status = resp.status
            buf = bytearray()
            while True:
                chunk = resp.read(8192)
                if not chunk:
                    break
                buf.extend(chunk)

        size = len(buf)
        ok = status == 200

        # 流式响应是 SSE 帧，最后一帧可能带业务码；同步响应是 JSON 信封
        text = buf.decode("utf-8", "replace")
        if '"code"' in text:
            for line in reversed(text.splitlines()):
                if line.startswith("data:"):
                    try:
                        code = json.loads(line[5:].strip()).get("code")
                    except ValueError:
                        pass
                    break
            if code is None:
                try:
                    code = json.loads(text).get("code")
                except ValueError:
                    pass

    except urllib.error.HTTPError as e:
        status = e.code
        body = e.read()
        size = len(body)
        try:
            code = json.loads(body.decode("utf-8", "replace")).get("code")
        except ValueError:
            pass
    except Exception:
        status = 0

    elapsed = (time.perf_counter() - started) * 1000.0
    return Result(ok, status, elapsed, code, size)


def percentile(sorted_values, p):
    if not sorted_values:
        return 0.0
    if len(sorted_values) == 1:
        return sorted_values[0]
    k = (len(sorted_values) - 1) * (p / 100.0)
    low = int(k)
    high = min(low + 1, len(sorted_values) - 1)
    return sorted_values[low] + (sorted_values[high] - sorted_values[low]) * (k - low)


def run_phase(name, url, key, concurrency, total, timeout):
    results = []
    lock = threading.Lock()
    counter = {"next": 0}

    def worker():
        while True:
            with lock:
                if counter["next"] >= total:
                    return
                counter["next"] += 1
            r = one_request(url, key, timeout)
            with lock:
                results.append(r)

    started = time.perf_counter()
    threads = [threading.Thread(target=worker) for _ in range(concurrency)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    wall = time.perf_counter() - started

    latencies = sorted(r.elapsed_ms for r in results)
    ok_count = sum(1 for r in results if r.ok and (r.code in (None, 0)))

    codes = {}
    for r in results:
        key_name = str(r.code) if r.code is not None else ("HTTP " + str(r.status))
        codes[key_name] = codes.get(key_name, 0) + 1

    return {
        "name": name,
        "total": len(results),
        "ok": ok_count,
        "wall": wall,
        "tps": (len(results) / wall) if wall else 0.0,
        "avg": statistics.mean(latencies) if latencies else 0.0,
        "p50": percentile(latencies, 50),
        "p90": percentile(latencies, 90),
        "p99": percentile(latencies, 99),
        "max": latencies[-1] if latencies else 0.0,
        "codes": codes,
    }


def print_row(r):
    rate = (r["ok"] / r["total"] * 100.0) if r["total"] else 0.0
    print(
        "| %s | %d | %.1f%% | %.1f | %.0f | %.0f | %.0f | %.0f | %.0f |"
        % (
            r["name"],
            r["total"],
            rate,
            r["tps"],
            r["avg"],
            r["p50"],
            r["p90"],
            r["p99"],
            r["max"],
        )
    )
    if len(r["codes"]) > 1 or (r["codes"] and "0" not in r["codes"]):
        print("|   └ 响应分布 | %s |" % r["codes"])


def main():
    parser = argparse.ArgumentParser(description="核心 D 对外接口压测")
    parser.add_argument("--base-url", default="http://localhost:8080/api")
    parser.add_argument("--key", required=True, help="sk- 开头的 API Key")
    parser.add_argument(
        "--path", default="/v1/agents/stream", choices=["/v1/agents/run", "/v1/agents/stream"]
    )
    parser.add_argument("--concurrency", type=int, default=8)
    parser.add_argument("--requests", type=int, default=100, help="每个并发档位的总请求数")
    parser.add_argument("--timeout", type=float, default=120.0)
    parser.add_argument("--skip-warmup", action="store_true")
    args = parser.parse_args()

    url = args.base_url.rstrip("/") + args.path

    print("目标: %s" % url)
    print("并发 %d，每档 %d 次请求" % (args.concurrency, args.requests))
    print()

    # 预热：第一波要付 JIT、连接建立、缓存冷启动的代价，混进统计会把 P99 抬高
    if not args.skip_warmup:
        one_request(url, args.key, args.timeout)
        print("预热完成\n")

    r = run_phase(
        "c%d" % args.concurrency,
        url,
        args.key,
        args.concurrency,
        args.requests,
        args.timeout,
    )

    print("| 场景 | 请求数 | 成功率 | TPS | 平均ms | P50 | P90 | P99 | 最大 |")
    print("| --- | --- | --- | --- | --- | --- | --- | --- | --- |")
    print_row(r)


if __name__ == "__main__":
    main()

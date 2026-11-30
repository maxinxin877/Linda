# -*- coding: utf-8 -*-
"""最小 OpenAI 兼容假模型服务，给压测与联调做「无上游噪声」的对照组。

为什么需要它：压测核心 D 的 /run 与 /stream 时，真实模型的排队、限流、首字抖动
会把核心 D 自身的开销淹没，测出来的数字既不是核心 D 的能力，也不可复现。
这里用一个本地即时返回的服务替掉模型层，剩下的耗时才是核心 D 的鉴权、限流、
账本、SSE 透传成本。

它**只**实现两个端点：
    POST /v1/chat/completions   支持 stream=true/false
    GET  /v1/models

用法：
    python scripts/mock-llm-server.py                 # 监听 8099
    python scripts/mock-llm-server.py --port 8099 --chunks 8 --delay 0

然后把模型配置的 Base URL 指向 http://127.0.0.1:8099/v1。

注意：这是测试设施，**不要**用于任何真实回答场景 —— 返回的是固定文案。
"""
import argparse
import json
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# 固定回答。压测只关心链路，不关心内容。
ANSWER = "这是本地假模型返回的内容，用于验证核心D的流式链路是否逐帧传递。"
MODEL_ID = "deepseek-v4-pro"

CHUNKS = 8
DELAY = 0.0


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    # 关掉默认的请求日志，压测时几十万行会把终端刷死
    def log_message(self, fmt, *args):
        pass

    def do_GET(self):
        if self.path.rstrip("/").endswith("/models"):
            body = json.dumps(
                {
                    "object": "list",
                    "data": [{"id": MODEL_ID, "object": "model", "owned_by": "mock"}],
                }
            ).encode("utf-8")
            self._send_json(body)
            return
        self._send_json(b'{"error":"not found"}', status=404)

    def do_POST(self):
        if not self.path.rstrip("/").endswith("/chat/completions"):
            self._send_json(b'{"error":"not found"}', status=404)
            return

        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        try:
            payload = json.loads(raw.decode("utf-8"))
        except ValueError:
            payload = {}

        stream = bool(payload.get("stream"))
        model = payload.get("model") or MODEL_ID
        prompt_chars = sum(
            len(str(m.get("content") or "")) for m in payload.get("messages") or []
        )

        if stream:
            self._stream(model)
        else:
            self._complete(model, prompt_chars)

    # ---------- 非流式 ----------

    def _complete(self, model, prompt_chars):
        if DELAY:
            time.sleep(DELAY)
        body = json.dumps(
            {
                "id": "chatcmpl-mock",
                "object": "chat.completion",
                "created": int(time.time()),
                "model": model,
                "choices": [
                    {
                        "index": 0,
                        "message": {"role": "assistant", "content": ANSWER},
                        "finish_reason": "stop",
                    }
                ],
                "usage": {
                    "prompt_tokens": max(1, prompt_chars // 2),
                    "completion_tokens": max(1, len(ANSWER) // 2),
                    "total_tokens": max(2, (prompt_chars + len(ANSWER)) // 2),
                },
            }
        ).encode("utf-8")
        self._send_json(body)

    # ---------- 流式 ----------

    def _stream(self, model):
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True

        step = max(1, len(ANSWER) // CHUNKS)
        pieces = [ANSWER[i:i + step] for i in range(0, len(ANSWER), step)]

        for piece in pieces:
            chunk = {
                "id": "chatcmpl-mock",
                "object": "chat.completion.chunk",
                "created": int(time.time()),
                "model": model,
                "choices": [
                    {"index": 0, "delta": {"content": piece}, "finish_reason": None}
                ],
            }
            self._write_sse("data: " + json.dumps(chunk, ensure_ascii=False) + "\n\n")
            if DELAY:
                time.sleep(DELAY)

        done = {
            "id": "chatcmpl-mock",
            "object": "chat.completion.chunk",
            "created": int(time.time()),
            "model": model,
            "choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}],
            "usage": {
                "prompt_tokens": 1,
                "completion_tokens": max(1, len(ANSWER) // 2),
                "total_tokens": max(2, len(ANSWER) // 2 + 1),
            },
        }
        self._write_sse("data: " + json.dumps(done, ensure_ascii=False) + "\n\n")
        self._write_sse("data: [DONE]\n\n")

    def _write_sse(self, text):
        try:
            self.wfile.write(text.encode("utf-8"))
            self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError):
            raise

    def _send_json(self, body, status=200):
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def main():
    global CHUNKS, DELAY

    parser = argparse.ArgumentParser(description="OpenAI 兼容假模型服务")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8099)
    parser.add_argument("--chunks", type=int, default=8, help="流式切成几块")
    parser.add_argument(
        "--delay", type=float, default=0.0, help="每块之间人为延迟秒数，用于造慢上游"
    )
    args = parser.parse_args()

    CHUNKS = max(1, args.chunks)
    DELAY = max(0.0, args.delay)

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print("mock-llm 监听 http://%s:%d/v1  chunks=%d delay=%.3fs"
          % (args.host, args.port, CHUNKS, DELAY), flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()

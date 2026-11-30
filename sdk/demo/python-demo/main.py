# -*- coding: utf-8 -*-
"""Python SDK 示例工程：同步 + 流式 + 错误处理。

用法：
    pip install -r requirements.txt
    pip install -e ../../python/minicoze-sdk-python
    export MINICOZE_BASE_URL=http://localhost:8080/api
    export MINICOZE_API_KEY=sk-xxx
    python main.py [问题]

不传问题就用默认那句。可以再传一个智能体 ID 走带 ID 的旧地址：
    python main.py "你好" 2119381890632253441
"""
import os
import sys

from minicoze import MinicozeClient, MinicozeError, StreamHandler

BASE_URL = os.environ.get("MINICOZE_BASE_URL", "http://localhost:8080/api")
API_KEY = os.environ.get("MINICOZE_API_KEY", "")

DEFAULT_QUESTION = "你们的退货政策是什么"


class Printer(StreamHandler):
    """流式回调：token 直接往外写，引用与错误单独成行。"""

    def __init__(self) -> None:
        self.chunks = []

    def on_token(self, data):
        delta = data.get("delta") or ""
        if delta:
            self.chunks.append(delta)
            print(delta, end="", flush=True)

    def on_reference(self, data):
        print("\n  [引用] %s score=%s" % (data.get("docName"), data.get("score")))

    def on_tool_call(self, data):
        print("\n  [工具] %s" % data.get("toolName"))

    def on_error(self, data):
        print("\n  [失败] code=%s message=%s" % (data.get("code"), data.get("message")))

    def text(self) -> str:
        return "".join(self.chunks)


def print_usage(data):
    usage = data.get("usage") or {}
    print(
        "  usage: prompt=%s completion=%s total=%s ttft=%sms"
        % (
            usage.get("promptTokens"),
            usage.get("completionTokens"),
            usage.get("totalTokens"),
            usage.get("ttftMs"),
        )
    )


def main() -> int:
    if not API_KEY:
        print("请先设置环境变量 MINICOZE_API_KEY", file=sys.stderr)
        return 1

    question = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_QUESTION
    agent_id = sys.argv[2] if len(sys.argv) > 2 else None

    client = MinicozeClient(BASE_URL, API_KEY)

    try:
        print("=== 同步调用 ===")
        print("  base_url=%s  agent_id=%s" % (BASE_URL, agent_id or "(由 Key 决定)"))
        resp = client.run([{"role": "user", "content": question}], agent_id=agent_id)
        # run() 返回完整信封 {code, message, data, traceId}，不是 data 本身
        data = resp["data"]
        print("  回答: %s" % data.get("content"))
        for ref in data.get("references") or []:
            print("  [引用] %s score=%s" % (ref.get("docName"), ref.get("score")))
        print_usage(data)
        print("  traceId=%s" % resp.get("traceId"))

        print("\n=== 流式调用 ===")
        printer = Printer()
        client.stream([{"role": "user", "content": question}], printer, agent_id=agent_id)
        print()
        print("  累计 %d 字" % len(printer.text()))

    except MinicozeError as e:
        # 401 / 429 / 业务码非 0 都会走到这里，带上 code 与 traceId 便于排查
        print(
            "\n调用失败: code=%s http=%s traceId=%s message=%s"
            % (e.code, e.http_status, e.trace_id, e),
            file=sys.stderr,
        )
        return 2

    return 0


if __name__ == "__main__":
    sys.exit(main())

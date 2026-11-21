# -*- coding: utf-8 -*-
"""可直接运行的最小示例：同步 + 流式。

用法：
    export MINICOZE_BASE_URL=http://localhost:8080/api
    export MINICOZE_API_KEY=sk-xxx
    python examples/basic.py
"""
import os

from minicoze import MinicozeClient, StreamHandler

BASE_URL = os.environ.get("MINICOZE_BASE_URL", "http://localhost:8080/api")
API_KEY = os.environ.get("MINICOZE_API_KEY", "")

if not API_KEY:
    raise SystemExit("请先设置环境变量 MINICOZE_API_KEY")


def main() -> None:
    client = MinicozeClient(BASE_URL, API_KEY)

    print("=== 同步调用 ===")
    resp = client.run([{"role": "user", "content": "你们的退货政策是什么"}])
    data = resp["data"]
    print(data["content"])
    for ref in data.get("references", []):
        print("[引用] %s score=%s" % (ref.get("docName"), ref.get("score")))
    print("tokens=%s" % data.get("usage", {}).get("totalTokens"))

    print("\n=== 流式调用 ===")

    class Printer(StreamHandler):
        def on_token(self, data):
            print(data.get("delta", ""), end="", flush=True)

        def on_reference(self, data):
            print("\n[引用] %s" % data.get("docName"))

    client.stream([{"role": "user", "content": "退款多久到账"}], Printer())
    print()


if __name__ == "__main__":
    main()

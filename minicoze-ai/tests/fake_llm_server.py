"""本地联调用的假大模型服务（**仅开发用**，不进生产镜像）。

用途：没有百炼 API Key 时，用它验证「Java → Python → 大模型」这条链路的
**协议层**是否正确 —— NDJSON 帧序列、事件类型、done 载荷字段名、traceId 透传。

跑法::

    python -m tests.fake_llm_server          # 监听 18081

它假装自己是 OpenAI 兼容端点：
- ``/v1/chat/completions`` 返回 SSE 格式的流（百炼同款）

⚠️ **不要打进生产镜像**：它在 ``tests/`` 下，且行为是「无脑吐固定文本」，
一旦被误当成真模型，会让所有人以为「模型通了」但实际什么都没验证。
"""

from __future__ import annotations

import json
import time
from typing import Any, Dict

from fastapi import FastAPI, Request
from fastapi.responses import StreamingResponse

app = FastAPI(title="fake-llm")

#: 本次要回给模型的文本（可用环境变量改）
REPLY = "我是 fake-llm，这是模拟回复。"


@app.get("/v1/models")
async def models() -> Dict[str, Any]:
    return {"data": [{"id": "fake-model", "object": "model"}]}


#: 最近一次请求的「连接信息」，供联调脚本回读验证
#: （验证 base_url / api_key / model_name 真的按 Agent 动态下发了）
LAST_SEEN: Dict[str, Any] = {}


@app.get("/v1/last-seen")
async def last_seen() -> Dict[str, Any]:
    """回显上一次 chat/completions 请求收到的连接信息（联调验证用）。"""
    return LAST_SEEN


@app.post("/v1/chat/completions")
async def chat_completions(request: Request):
    body = await request.json()
    want_tool = bool(body.get("tools"))
    model = body.get("model", "fake-model")

    # 🔴 记录连接信息：base_url 从 URL 体现、api_key 从 Authorization 头体现、
    #    model_name 从 body 体现。联调脚本读 /v1/last-seen 断言这三个值。
    LAST_SEEN.clear()
    LAST_SEEN.update({
        "path": str(request.url.path),
        "authorization": request.headers.get("authorization", ""),
        "model": model,
        "body_model": model,
    })

    async def gen():
        # 模仿百炼的 SSE 帧格式：data: {json}
        if want_tool:
            # 第一次调用要工具：返回 tool_calls（分两片，模拟流式分片）
            tool_args = json.dumps({"query": "报销"}, ensure_ascii=False)
            chunks = [
                {
                    "id": "1", "object": "chat.completion.chunk", "model": model,
                    "choices": [{"index": 0, "delta": {
                        "tool_calls": [{"index": 0, "id": "call_1", "type": "function",
                                        "function": {"name": "knowledge_search",
                                                     "arguments": tool_args}}]},
                        "finish_reason": None}],
                },
                {
                    "id": "1", "object": "chat.completion.chunk", "model": model,
                    "choices": [{"index": 0, "delta": {},
                                  "finish_reason": "tool_calls"}],
                    "usage": {"prompt_tokens": 30, "completion_tokens": 12,
                              "total_tokens": 42},
                },
            ]
        else:
            chunks = [
                {
                    "id": "1", "object": "chat.completion.chunk", "model": model,
                    "choices": [{"index": 0, "delta": {"content": REPLY},
                                  "finish_reason": None}],
                },
                {
                    "id": "1", "object": "chat.completion.chunk", "model": model,
                    "choices": [{"index": 0, "delta": {},
                                  "finish_reason": "stop"}],
                    "usage": {"prompt_tokens": 30, "completion_tokens": 12,
                              "total_tokens": 42},
                },
            ]

        for chunk in chunks:
            yield "data: " + json.dumps(chunk, ensure_ascii=False) + "\n\n"
            time.sleep(0.05)
        yield "data: [DONE]\n\n"

    return StreamingResponse(gen(), media_type="text/event-stream")


if __name__ == "__main__":
    import uvicorn

    uvicorn.run(app, host="127.0.0.1", port=18081, log_level="warning")

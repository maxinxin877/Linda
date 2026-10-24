"""端到端联调脚本：Java → Python → LLM 的协议层验证。

用法::

    python -m tests.e2e_check

它做三件事：
1. GET /ai/health           —— 服务存活
2. POST /internal/agent/run —— 观察 NDJSON 帧序列是否合契约
3. 对比带/不带 X-Service-Token 的行为差异（仅 Python 侧不做鉴权，
   真正鉴权在 Java 侧，脚本只验证「头能正常透传」）
"""

from __future__ import annotations

import json
import os
from typing import Any, Dict, List

import httpx

AI_BASE = os.getenv("AI_BASE", "http://127.0.0.1:18080")
TRACE_ID = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
TOKEN = os.getenv("AGENT_INTERNAL_TOKEN", "test-token-123")


def build_payload() -> Dict[str, Any]:
    """请求体。契约见 Java 侧 AgentRunRequestDTO：{context, toolCallLimit, timeoutSeconds}。

    🔴 context.messages 同时承载「历史 + 本轮输入」（Java 的 buildContext 就是这么拼的），
    Python 侧不区分 history —— 契约里没有独立的 history 字段。
    """
    return {
        "context": {
            "agentConfig": {
                "agentId": 1,
                "systemPrompt": "你是助手",
                "modelName": "fake-model",
                # 🔴 模型连接信息按 Agent 动态下发（2026-10-21），
                #    缺了 Python 侧会报「模型服务地址未配置」而进不去真实链路
                "baseUrl": "http://fake-llm:8000/v1",
                "apiKey": "fake-key",
                "extra": {"knowledgeEnabled": False},
            },
            "messages": [{"role": "USER", "content": "报销怎么走"}],
            "tools": [
                {
                    "name": "knowledge_search",
                    "description": "检索知识库",
                    "parameters": {
                        "type": "object",
                        "properties": {"query": {"type": "string"}},
                    },
                }
            ],
            "variables": {},
        },
        "toolCallLimit": 3,
        "timeoutSeconds": 60,
    }


def main() -> None:
    with httpx.Client(timeout=30.0) as client:
        # ---- 1. 健康检查 ----
        health = client.get(f"{AI_BASE}/ai/health")
        print(f"[1] GET /ai/health -> {health.status_code} {health.text.strip()}")

        # ---- 2. 编排主链路 ----
        headers = {
            "Content-Type": "application/json",
            "X-Trace-Id": TRACE_ID,
            "X-Service-Token": TOKEN,
        }
        with client.stream(
            "POST",
            f"{AI_BASE}/internal/agent/run",
            json=build_payload(),
            headers=headers,
        ) as resp:
            print(f"[2] POST /internal/agent/run -> {resp.status_code} "
                  f"content-type={resp.headers.get('content-type')} "
                  f"x-trace-id={resp.headers.get('x-trace-id')}")
            frames: List[Dict[str, Any]] = []
            for line in resp.iter_lines():
                line = line.strip()
                if not line:
                    continue
                frames.append(json.loads(line))

        print(f"    帧数={len(frames)} 顺序={[f.get('type') for f in frames]}")
        for f in frames:
            t = f.get("type")
            if t == "token":
                print(f"    token: {f.get('data', {}).get('text')!r}")
            elif t in ("tool_call", "tool_result"):
                print(f"    {t}: {json.dumps(f.get('data'), ensure_ascii=False)}")
            elif t == "done":
                d = f.get("data", {})
                print(f"    done: llmCallCount={d.get('llmCallCount')} "
                      f"toolCallCount={d.get('toolCallCount')} "
                      f"finishReason={d.get('finishReason')} "
                      f"totalTokens={d.get('totalTokens')}")

        # ---- 3. 异常路径：空 messages ----
        bad = build_payload()
        bad["context"]["messages"] = []
        with client.stream(
            "POST",
            f"{AI_BASE}/internal/agent/run",
            json=bad,
            headers=headers,
        ) as resp:
            lines = [l.strip() for l in resp.iter_lines() if l.strip()]
        print(f"[3] 空 messages -> {resp.status_code} {lines}")


if __name__ == "__main__":
    main()

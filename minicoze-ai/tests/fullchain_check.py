"""全链路验证：前端 → Java(SSE) → Python(NDJSON) → LLM → 回推前端。

步骤：
1. 注册一个测试用户（拿 JWT）
2. 调 POST /api/conversations/chat（SSE），逐帧打印
3. 查 GET /api/conversations 列表，确认会话已落库
4. 查 GET /api/traces，确认链路已落库

用法::

    python -m tests.fullchain_check
"""

from __future__ import annotations

import json
import os
import time
import uuid
from typing import Any, Dict, List

import httpx

JAVA_BASE = os.getenv("JAVA_BASE", "http://127.0.0.1:18082")
TRACE_ID = uuid.uuid4().hex  # 32 位小写 hex，模拟前端生成


def register(client: httpx.Client) -> bool:
    """注册 + 登录，返回是否成功。

    ⚠️ 基础 A 的认证方式：**令牌走 httpOnly Cookie**，响应体里【没有】token 字段。
    所以不能靠读 JSON 取令牌，必须让 httpx 客户端自己维护 Cookie（它默认就会）。
    ⚠️ 登录用【邮箱】而非 username —— 注册时 username 被 email 覆盖了。
    """
    username = "e2e_" + uuid.uuid4().hex[:10]
    password = "E2e@Passw0rd"
    email = f"{username}@example.com"

    r = client.post(f"{JAVA_BASE}/api/auth/register", json={
        "username": username,
        "password": password,
        "confirmPassword": password,
        "email": email,
        "nickname": "E2E测试",
    })
    if r.status_code != 200:
        print(f"  注册失败 HTTP {r.status_code}: {r.text.strip()[:300]}")
        return False
    print(f"  注册成功 email={email}")

    r = client.post(f"{JAVA_BASE}/api/auth/login", json={
        "username": email,
        "password": password,
    })
    if r.status_code != 200:
        print(f"  登录失败 HTTP {r.status_code}: {r.text.strip()[:300]}")
        return False
    cookies = list(client.cookies.keys())
    print(f"  登录成功 cookie={cookies}")
    return True


def main() -> None:
    with httpx.Client(timeout=60.0) as client:
        print("=== 1. 注册 + 登录（Cookie 会话）===")
        if not register(client):
            print("登录失败，后续步骤跳过")
            return
        # 令牌在 httpOnly Cookie 里，httpx 客户端已自动带上，无需 Authorization 头
        auth: Dict[str, str] = {}

        print("=== 2. POST /api/conversations/chat (SSE) ===")
        headers = {**auth, "X-Trace-Id": TRACE_ID, "Accept": "text/event-stream"}
        body = {"agentId": "1", "content": "报销怎么走", "isPreviewFlag": False}
        events: List[str] = []
        with client.stream("POST", f"{JAVA_BASE}/api/conversations/chat",
                           json=body, headers=headers) as resp:
            print(f"  HTTP {resp.status_code} content-type={resp.headers.get('content-type')}")
            cur = None
            for line in resp.iter_lines():
                if not line:
                    continue
                if line.startswith("event:"):
                    cur = line.split(":", 1)[1].strip()
                    events.append(cur)
                elif line.startswith("data:"):
                    payload = line.split(":", 1)[1].strip()
                    print(f"  [{cur}] {payload[:180]}")
        print(f"  事件序列: {events}")

        time.sleep(1.0)

        print("=== 3. GET /api/conversations ===")
        r = client.get(f"{JAVA_BASE}/api/conversations", headers=auth)
        print(f"  HTTP {r.status_code} {r.text.strip()[:400]}")

        print("=== 4. GET /api/traces ===")
        r = client.get(f"{JAVA_BASE}/api/traces", headers=auth)
        print(f"  HTTP {r.status_code} {r.text.strip()[:400]}")

        print("=== 5. GET /api/traces/{traceId} （必须校验 user_id）===")
        r = client.get(f"{JAVA_BASE}/api/traces/{TRACE_ID}", headers=auth)
        print(f"  HTTP {r.status_code} {r.text.strip()[:400]}")


if __name__ == "__main__":
    main()

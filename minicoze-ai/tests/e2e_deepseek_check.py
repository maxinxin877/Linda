"""端到端验证：Java → Python → DeepSeek → SSE 回传。

链路：
  1. 注册/登录拿 JWT（基础 A 走 httpOnly Cookie，响应体无 token）
  2. POST /api/conversations/chat 发起流式对话
  3. 逐帧读 SSE，打印 start / token / reasoning / done

用法：
  python e2e_deepseek_check.py [java_base]
"""
from __future__ import annotations

import json
import sys
import uuid

import httpx

JAVA = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8080/api"
EMAIL = f"e2e_{uuid.uuid4().hex[:8]}@test.local"
PASSWORD = "Test123456!"

GREEN, RED, YELLOW, RESET = "\033[32m", "\033[31m", "\033[33m", "\033[0m"
passed = failed = 0


def check(label: str, ok: bool, detail: str = "") -> None:
    global passed, failed
    if ok:
        passed += 1
        print(f"  {GREEN}PASS{RESET} {label}" + (f"  {detail}" if detail else ""))
    else:
        failed += 1
        print(f"  {RED}FAIL{RESET} {label}  {detail}")


def main() -> int:
    with httpx.Client(timeout=60.0, trust_env=False) as c:
        print("\n[1] 注册 + 登录")
        r = c.post(f"{JAVA}/auth/register",
                   json={"email": EMAIL, "password": PASSWORD, "confirmPassword": PASSWORD})
        if r.status_code >= 400:
            # 已存在也无所谓，换个邮箱重试
            print(f"  {YELLOW}注册返回 {r.status_code}（可能已存在），继续尝试登录{RESET}")
        r = c.post(f"{JAVA}/auth/login",
                   json={"email": EMAIL, "password": PASSWORD})
        check("登录成功", r.status_code == 200, f"status={r.status_code} body={r.text[:200]}")
        if r.status_code != 200:
            return 1

        # 认证走 httpOnly Cookie，响应体里没有 token
        cookies = dict(c.cookies)
        has_cookie = any("token" in k.lower() or "jwt" in k.lower() for k in cookies)
        check("拿到认证 Cookie", has_cookie, f"cookies={list(cookies.keys())}")

        print("\n[2] 发起流式对话")
        body = {"agentId": 1, "content": "用一句话介绍你自己", "isPreviewFlag": True}
        headers = {"X-Trace-Id": uuid.uuid4().hex,
                   "Accept": "text/event-stream"}
        started = False
        token_texts: list[str] = []
        reasoning_texts: list[str] = []
        done_data = None
        error_text = None
        frame_count = 0

        with c.stream("POST", f"{JAVA}/conversations/chat", json=body,
                      headers=headers) as resp:
            check("HTTP 200", resp.status_code == 200, f"status={resp.status_code}")
            if resp.status_code != 200:
                print(resp.text[:400])
                return 1
            event_name = None
            for line in resp.iter_lines():
                if not line.strip():
                    continue
                if line.startswith("event:"):
                    event_name = line[len("event:"):].strip()
                    continue
                if not line.startswith("data:"):
                    continue
                frame_count += 1
                payload = line[len("data:"):].strip()
                try:
                    d = json.loads(payload)
                except ValueError:
                    continue
                # 🔴 帧结构是 {code, message, data:{type, data:{...}}} —— 两层 data
                #    （外层是统一信封，内层才是事件载荷）。少取一层 → 字段全是 null。
                envelope = d.get("data") or {}
                t = envelope.get("type") or event_name
                data = envelope.get("data") or {}
                if t == "start":
                    started = True
                    print(f"     start: {json.dumps(data, ensure_ascii=False)[:200]}")
                elif t == "token":
                    if data.get("reasoning"):
                        reasoning_texts.append(data.get("text") or "")
                    else:
                        token_texts.append(data.get("text") or "")
                elif t == "done":
                    done_data = data
                elif t == "error":
                    error_text = f"{d.get('code')}: {data.get('message')}"

        check("收到 start 帧", started)
        check("无 error 帧", error_text is None, str(error_text))
        check("有 token 输出", bool(token_texts), f"frames={frame_count}")
        answer = "".join(token_texts)
        print(f"     答案({len(answer)}字): {answer[:300]}")
        if reasoning_texts:
            rsn = "".join(reasoning_texts)
            print(f"     推理({len(rsn)}字): {rsn[:150]}...")
        if done_data:
            print(f"     done: {json.dumps(done_data, ensure_ascii=False)[:400]}")
            check("done 带模型名", done_data.get("model") == "deepseek-v4-pro",
                  f"model={done_data.get('model')}")
            check("done 带 token 统计", (done_data.get("totalTokens") or 0) > 0,
                  f"total={done_data.get('totalTokens')}")
        else:
            check("收到 done 帧", False, "没有 done 帧")

    print(f"\n{'=' * 52}")
    print(f"{GREEN}通过 {passed}{RESET} / {RED}失败 {failed}{RESET}")
    print("=" * 52)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

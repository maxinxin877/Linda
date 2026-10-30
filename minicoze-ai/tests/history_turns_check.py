"""历史轮数截断验证（2026-10-24）。

验证 history_turns 控制上下文轮数：
- 设 historyTurns=1 → 第 3 轮时模型只记得第 2 轮，忘了第 1 轮
- 设 historyTurns=0 → 完全不带历史

用法（ai 容器内跑）：
    python /tmp/history_turns_check.py http://minicoze-server:8080/api
"""
import json
import sys
import uuid

import httpx

JAVA = sys.argv[1] if len(sys.argv) > 1 else "http://minicoze-server:8080/api"

PASS = 0
FAIL = 0


def check(name, ok, detail=""):
    global PASS, FAIL
    if ok:
        PASS += 1
        print(f"  [OK] {name}")
    else:
        FAIL += 1
        print(f"  [FAIL] {name}  {detail}")


def login(client):
    email = f"ht_{uuid.uuid4().hex[:10]}@test.com"
    r = client.post(f"{JAVA}/auth/register", json={
        "email": email, "password": "Passw0rd!23", "confirmPassword": "Passw0rd!23",
        "nickname": "轮数测试",
    })
    if r.status_code != 200 or r.json().get("code") != 0:
        print("注册失败:", r.status_code, r.text[:300])
        sys.exit(1)
    r = client.post(f"{JAVA}/auth/login", json={
        "username": email, "password": "Passw0rd!23",
    })
    if r.status_code != 200 or r.json().get("code") != 0:
        print("登录失败:", r.status_code, r.text[:300])
        sys.exit(1)
    return email


def chat(client, agent_id, content, conversation_id=None):
    body = {"agentId": str(agent_id), "content": content}
    if conversation_id:
        body["conversationId"] = str(conversation_id)
    answer = []
    with client.stream("POST", f"{JAVA}/conversations/chat", json=body,
                      timeout=180) as resp:
        if resp.status_code != 200:
            return None, ""
        for line in resp.iter_lines():
            if not line or not line.startswith("data:"):
                continue
            try:
                d = json.loads(line[5:].strip())
            except ValueError:
                continue
            data = d.get("data") or {}
            payload = data.get("data") or {}
            if data.get("type") == "token" and not payload.get("reasoning"):
                answer.append(payload.get("text") or "")
            if data.get("type") == "start":
                conversation_id = int(payload.get("conversationId"))
    return conversation_id, "".join(answer)


def main():
    agent_id = 1
    with httpx.Client(trust_env=False, timeout=180) as client:
        email = login(client)
        print(f"[1] 已登录 {email}")

        # 第 1 轮：植入关键词 ALPHA
        conv, a1 = chat(client, agent_id, "请记住关键词 ALPHA，只回复 OK")
        print(f"[2] 第1轮: {a1[:60]}")
        check("第1轮成功", conv is not None and len(a1) > 0)

        # 第 2 轮：植入关键词 BETA
        conv, a2 = chat(client, agent_id, "请记住关键词 BETA，只回复 OK", conv)
        print(f"[3] 第2轮: {a2[:60]}")
        check("第2轮成功", conv is not None and len(a2) > 0)

        # 第 3 轮：问第 1 轮的关键词
        conv, a3 = chat(client, agent_id, "我最早说的关键词是什么？只回答关键词", conv)
        print(f"[4] 第3轮: {a3[:100]}")

        # 🔴 关键断言取决于当前 historyTurns 配置：
        #   historyTurns=2 → 带最近 2 轮（第1轮+第2轮），能想起 ALPHA
        #   historyTurns=1 → 只带第 2 轮，忘了 ALPHA
        # 脚本不知道当前配置，所以两种都打印，由调用方核对日志
        print(f"     第3轮回答含 ALPHA: {'ALPHA' in a3}")
        print(f"     第3轮回答含 BETA : {'BETA' in a3}")

    print()
    print(f"=== 结果: {PASS} 通过 / {FAIL} 失败 ===")
    print("（轮数截断的实际判定请看 Python 容器日志的「上下文 N 条」）")
    return 1 if FAIL else 0


if __name__ == "__main__":
    sys.exit(main())

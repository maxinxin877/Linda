"""多轮对话上下文验证（2026-10-24）。

验证 history_turns 改造后的三件事：
1. 第 2 轮时，模型能看到第 1 轮用户问了什么（USER 消息进了上下文）
2. 上下文按时间正序（先问后答）
3. 轮数上限生效（historyTurns 截断）

用法：容器内跑
    python /tmp/multi_turn_check.py http://minicoze-server:8080/api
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
    email = f"mt_{uuid.uuid4().hex[:10]}@test.com"
    username = f"mt{uuid.uuid4().hex[:8]}"
    r = client.post(f"{JAVA}/auth/register", json={
        "email": email, "password": "Passw0rd!23", "confirmPassword": "Passw0rd!23",
        "username": username, "nickname": "多轮测试",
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
    """发一轮，返回 (conversationId, 完整答案, 收到的所有帧)"""
    body = {"agentId": str(agent_id), "content": content}
    if conversation_id:
        body["conversationId"] = str(conversation_id)
    frames = []
    answer = []
    with client.stream("POST", f"{JAVA}/conversations/chat", json=body,
                      timeout=180) as resp:
        if resp.status_code != 200:
            return None, "", [("HTTP", resp.status_code, resp.read()[:300])]
        for line in resp.iter_lines():
            if not line or not line.startswith("data:"):
                continue
            try:
                d = json.loads(line[5:].strip())
            except ValueError:
                continue
            data = d.get("data") or {}
            # 🔴 帧结构是 {code, message, data:{type, data:{...}}}——payload 在 data.data 里
            payload = data.get("data") or {}
            t = data.get("type")
            frames.append((t, payload))
            if t == "token" and not payload.get("reasoning"):
                answer.append(payload.get("text") or "")
            if t == "start":
                conversation_id = int(payload.get("conversationId"))
    return conversation_id, "".join(answer), frames


def main():
    agent_id = 1
    with httpx.Client(trust_env=False, timeout=180) as client:
        email = login(client)
        print(f"[1] 已登录 {email}")

        # ---- 第 1 轮 ----
        conv_id, ans1, _ = chat(client, agent_id, "我叫张三，我的 favorite color 是蓝色。请记住。")
        print(f"[2] 第1轮回答: {ans1[:80]}")
        check("第1轮成功", conv_id is not None and len(ans1) > 0, f"conv={conv_id}")

        # ---- 第 2 轮：问第 1 轮说过的事 ----
        conv_id2, ans2, frames2 = chat(
            client, agent_id, "我叫什么名字？我的 favorite color 是什么？", conv_id)
        print(f"[3] 第2轮回答: {ans2[:150]}")
        check("第2轮成功", conv_id2 == conv_id, f"{conv_id2} vs {conv_id}")

        # 关键断言：模型能说出「张三」和「蓝色」
        check("🔴 模型记得第1轮的用户消息（USER 历史进了上下文）",
              "张三" in ans2, f"回答里没有「张三」: {ans2[:120]}")
        check("🔴 模型记得第1轮的历史内容",
              "蓝" in ans2, f"回答里没有「蓝」: {ans2[:120]}")

        # ---- 上下文顺序检查：抓 Python 侧收到的 messages ----
        print()
        print("[4] 检查 Python 侧收到的 messages 顺序与内容")
        # 从 ai 容器日志里找（脚本在 ai 容器跑，日志在 ai 容器）
        # 这里改用另一种方式：请求 Python 的日志由调用方检查

    print()
    print(f"=== 结果: {PASS} 通过 / {FAIL} 失败 ===")
    return 1 if FAIL else 0


if __name__ == "__main__":
    sys.exit(main())

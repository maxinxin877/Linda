"""前端联调冒烟：知识库相关页面真实点一遍。

流程：登录拿 Cookie → 注入浏览器上下文 → 逐页访问 → 收集 console 错误 / 失败请求 / 截图。
用法：python scripts/frontend-smoke.py
"""
import json
import os
import sys
import time
import urllib.request

BASE = "http://localhost:8080/api"
WEB = "http://localhost:3000"
OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "logs", "frontend-smoke")
os.makedirs(OUT, exist_ok=True)


def api(method, path, body=None, cookie=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if cookie:
        req.add_header("Cookie", cookie)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data) as r:
            return json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        return {"__http_error": e.code, "body": e.read().decode()[:300]}


def login_cookie():
    r = api("POST", "/auth/login", {"username": "demo@example.com", "password": "Password1"})
    if r.get("code") != 0:
        raise SystemExit(f"登录失败: {r}")
    return r["_cookie"] if "_cookie" in r else None


def login_with_urllib():
    """直接用 urllib 拿 Set-Cookie。"""
    req = urllib.request.Request(BASE + "/auth/login", method="POST")
    req.add_header("Content-Type", "application/json")
    data = json.dumps({"username": "demo@example.com", "password": "Password1"}).encode()
    with urllib.request.urlopen(req, data) as r:
        raw = r.read().decode()
        cookies = r.headers.get_all("Set-Cookie") or []
    jar = "; ".join(c.split(";")[0] for c in cookies)
    return jar, json.loads(raw)


def main():
    from playwright.sync_api import sync_playwright

    cookie_str, login_res = login_with_urllib()
    print(f"[login] code={login_res.get('code')} cookie={cookie_str[:60]}...")

    kb_list = api("GET", "/knowledge-bases?page=1&pageSize=20", cookie=cookie_str)
    kbs = (kb_list.get("data") or {}).get("list") or []
    print(f"[kb] 当前用户可见知识库 {len(kbs)} 个")
    kb_id = kbs[0]["kbId"] if kbs else None
    if kb_id:
        print(f"[kb] 取第一个: {kb_id} / {kbs[0].get('name')}")

    docs = api("GET", f"/knowledge-bases/{kb_id}/documents?page=1&pageSize=20", cookie=cookie_str) if kb_id else {}
    doc_list = (docs.get("data") or {}).get("list") or []
    print(f"[doc] 文档 {len(doc_list)} 个")

    report = {"login": login_res.get("code"), "kb_count": len(kbs), "doc_count": len(doc_list), "pages": []}

    with sync_playwright() as p:
        browser = p.chromium.launch()
        ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        # 注入登录 Cookie（前端本身没有登录页，这里模拟已登录态）
        for c in cookie_str.split("; "):
            name, _, value = c.partition("=")
            ctx.add_cookies([{"name": name.strip(), "value": value, "domain": "localhost", "path": "/"}])
        page = ctx.new_page()

        console_errors, failed_reqs, api_calls = [], [], []

        page.on("console", lambda m: console_errors.append(f"{m.type}: {m.text}") if m.type == "error" else None)
        page.on("requestfailed", lambda r: failed_reqs.append(f"{r.method} {r.url} :: {r.failure}"))
        page.on("response", lambda r: api_calls.append((r.request.method, r.url, r.status))
                if "/api/" in r.url else None)

        def visit(path, name, wait=2500):
            console_errors.clear()
            failed_reqs.clear()
            api_calls.clear()
            page.goto(WEB + path, wait_until="networkidle")
            page.wait_for_timeout(wait)
            body = page.inner_text("body")[:400].replace("\n", " | ")
            shot = os.path.join(OUT, f"{name}.png")
            page.screenshot(path=shot, full_page=True)
            info = {
                "path": path,
                "title": page.title(),
                "screenshot": shot,
                "api_calls": [f"{m} {u.replace(WEB,'')} -> {s}" for m, u, s in api_calls],
                "console_errors": list(console_errors),
                "failed_requests": list(failed_reqs),
                "body_head": body,
            }
            report["pages"].append(info)
            print(f"\n--- {name} ({path}) ---")
            print("API:", *info["api_calls"], sep="\n  ")
            print("console errors:", info["console_errors"])
            print("failed requests:", info["failed_requests"])
            print("body:", body[:300])

        visit("/", "welcome")
        visit("/app/knowledge", "knowledge-list")
        if kb_id:
            visit(f"/app/knowledge/{kb_id}", "knowledge-detail")
            visit(f"/app/knowledge/test/{kb_id}", "knowledge-retrieve-test")
        visit("/app/knowledge/files", "file-list")
        visit("/app/models", "models")

        # 检索测试页真实填表查询
        if kb_id:
            page.goto(WEB + f"/app/knowledge/test/{kb_id}", wait_until="networkidle")
            page.wait_for_timeout(1500)
            try:
                page.fill("input[type=text], textarea", "退货政策")
                page.keyboard.press("Enter")
                page.wait_for_timeout(2500)
                shot = os.path.join(OUT, "retrieve-search.png")
                page.screenshot(path=shot, full_page=True)
                txt = page.inner_text("body")[:600].replace("\n", " | ")
                report["retrieve_search"] = {"screenshot": shot, "body": txt}
                print("\n--- 检索测试（实际查询 退货政策） ---")
                print(txt)
            except Exception as e:  # noqa: BLE001
                print("检索测试交互失败:", e)
                report["retrieve_search_error"] = str(e)

        browser.close()

    with open(os.path.join(OUT, "report.json"), "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=2)
    print(f"\n[report] {os.path.join(OUT, 'report.json')}")


if __name__ == "__main__":
    main()

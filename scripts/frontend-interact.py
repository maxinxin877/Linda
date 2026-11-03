"""前端联调交互测试：新建知识库 + 上传文档（真实点击）。"""
import json
import os
import urllib.request

WEB = "http://localhost:3000"
BASE = "http://localhost:8080/api"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "logs", "frontend-smoke")
os.makedirs(OUT, exist_ok=True)


def login_cookie():
    req = urllib.request.Request(BASE + "/auth/login", method="POST")
    req.add_header("Content-Type", "application/json")
    data = json.dumps({"username": "demo@example.com", "password": "Password1"}).encode()
    with urllib.request.urlopen(req, data) as r:
        cookies = r.headers.get_all("Set-Cookie") or []
    return "; ".join(c.split(";")[0] for c in cookies)


def main():
    from playwright.sync_api import sync_playwright

    cookie_str = login_cookie()
    result = {}

    with sync_playwright() as p:
        browser = p.chromium.launch()
        ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        for c in cookie_str.split("; "):
            n, _, v = c.partition("=")
            ctx.add_cookies([{"name": n.strip(), "value": v, "domain": "localhost", "path": "/"}])
        page = ctx.new_page()
        api_log = []
        page.on("response", lambda r: api_log.append(f"{r.request.method} {r.url.replace(WEB,'')} -> {r.status}")
                if "/api/" in r.url else None)

        # ---------- 1. 新建知识库 ----------
        page.goto(WEB + "/app/knowledge", wait_until="networkidle")
        page.wait_for_timeout(1500)
        page.get_by_role("button", name="新建知识库").click()
        page.wait_for_timeout(800)
        page.locator("#name").fill("联调冒烟-知识库")
        page.locator("#description").fill("frontend smoke test")
        page.get_by_role("button", name="确认创建").click()
        page.wait_for_timeout(2500)
        page.screenshot(path=os.path.join(OUT, "create-kb.png"), full_page=True)
        body = page.inner_text("body")
        result["create_kb"] = {
            "api": list(api_log),
            "has_new_kb": "联调冒烟-知识库" in body,
            "body_head": body[:300].replace("\n", " | "),
        }
        print("\n[新建知识库]", json.dumps(result["create_kb"], ensure_ascii=False)[:800])

        # ---------- 2. 上传文档（真实选文件） ----------
        api_log.clear()
        page.goto(WEB + "/app/knowledge", wait_until="networkidle")
        page.wait_for_timeout(1200)
        # 点进第一个知识库详情
        page.locator(".ant-card, .ant-list-item, a").filter(has_text="联调冒烟-知识库").first.click()
        page.wait_for_timeout(2000)
        url = page.url
        file_input = page.locator("input[type=file]")
        if file_input.count():
            file_input.first.set_input_files(os.path.join(ROOT, "tmp-fileserver", "demo-refund.txt"))
            page.wait_for_timeout(4000)
        page.screenshot(path=os.path.join(OUT, "upload-doc.png"), full_page=True)
        body2 = page.inner_text("body")
        result["upload_doc"] = {
            "detail_url": url,
            "api": list(api_log),
            "body_head": body2[:400].replace("\n", " | "),
            "has_error_toast": ("上传失败" in body2) or ("错误" in body2),
        }
        print("\n[上传文档]", json.dumps(result["upload_doc"], ensure_ascii=False)[:900])

        browser.close()

    with open(os.path.join(OUT, "interact-report.json"), "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)
    print("\n[saved]", os.path.join(OUT, "interact-report.json"))


if __name__ == "__main__":
    main()

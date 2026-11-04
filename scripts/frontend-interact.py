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
        # 向量模型现在是动态加载的（不再写死 mock ID），必须选一个才能建库
        page.locator("#embeddingModelId").click()
        page.wait_for_timeout(1200)
        page.locator(".ant-select-item-option").first.click()
        page.wait_for_timeout(400)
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
        # 点进刚建的知识库详情
        page.locator(".ant-card, .ant-list-item, a").filter(has_text="联调冒烟-知识库").first.click()
        page.wait_for_timeout(2000)
        url = page.url
        file_input = page.locator("input[type=file]")
        if file_input.count():
            # 每次用唯一文件名：同名重复登记后端会返回 44005（幂等），测不到新文档的索引流程
            import time
            tmp = os.path.join(ROOT, "tmp-fileserver", f"upload-{int(time.time())}.txt")
            with open(os.path.join(ROOT, "tmp-fileserver", "demo-refund.txt"), "rb") as src, open(tmp, "wb") as dst:
                dst.write(src.read())
                # 内容也要唯一：后端按 file_hash 判重，同内容换个文件名照样 44005
                dst.write(f"\n// smoke {int(time.time())}\n".encode())
            file_input.first.set_input_files(tmp)
            # 等上传→登记→索引轮询完成
            for _ in range(40):
                page.wait_for_timeout(1000)
                if any("索引完成" in m or "索引失败" in m
                       for m in page.locator(".ant-message-notice-content").all_inner_texts()):
                    break
        page.screenshot(path=os.path.join(OUT, "upload-doc.png"), full_page=True)
        body2 = page.inner_text("body")
        result["upload_doc"] = {
            "detail_url": url,
            "api": list(api_log),
            "toasts": page.locator(".ant-message-notice-content").all_inner_texts(),
            "body_head": body2[:400].replace("\n", " | "),
            "has_error_toast": ("上传失败" in body2) or ("错误" in body2),
            "doc_rows": [t.replace("\t", " ")[:80] for t in page.locator(".ant-table-tbody tr").all_inner_texts()],
        }
        print("\n[上传文档]", json.dumps(result["upload_doc"], ensure_ascii=False)[:900])

        browser.close()

    with open(os.path.join(OUT, "interact-report.json"), "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)
    print("\n[saved]", os.path.join(OUT, "interact-report.json"))


if __name__ == "__main__":
    main()

"""字段级对齐验证：把后端 API 返回的字段与前端页面实际渲染出来的文本逐项比对。

用法：python scripts/verify-field-alignment.py
前置：后端 :8080 已起、前端 Vite :3000 已起、库里已有可检索的知识库
"""
import json
import os
import re
import urllib.request

BASE = "http://localhost:8080/api"
WEB = "http://localhost:3000"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "logs", "frontend-smoke")
os.makedirs(OUT, exist_ok=True)


def api(method, path, body=None, cookie=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if cookie:
        req.add_header("Cookie", cookie)
    data = json.dumps(body).encode() if body is not None else None
    with urllib.request.urlopen(req, data) as r:
        return json.loads(r.read().decode())


def login_cookie():
    req = urllib.request.Request(BASE + "/auth/login", method="POST")
    req.add_header("Content-Type", "application/json")
    data = json.dumps({"username": "demo@example.com", "password": "Password1"}).encode()
    with urllib.request.urlopen(req, data) as r:
        cookies = r.headers.get_all("Set-Cookie") or []
    return "; ".join(c.split(";")[0] for c in cookies)


def fmt_size(n):
    if n == 0:
        return "0 B"
    units = ["B", "KB", "MB", "GB"]
    i = min(int(n // (1024 ** k)) for k in range(len(units)))
    return f"{n / (1024 ** i):.0f} {units[i]}" if i == 0 else f"{n / (1024 ** i):.2f} {units[i]}"


def norm(s):
    """归一化：去掉空白，便于在页面文本里找。"""
    return re.sub(r"\s+", "", str(s))


def main():
    from playwright.sync_api import sync_playwright

    cookie = login_cookie()
    kb_resp = api("GET", "/knowledge-bases?page=1&pageSize=20", cookie=cookie)
    kbs = (kb_resp.get("data") or {}).get("list") or []
    if not kbs:
        raise SystemExit("当前用户没有知识库，先造数据")
    kb = kbs[0]
    kb_id = kb["kbId"]
    doc_resp = api("GET", f"/knowledge-bases/{kb_id}/documents?page=1&pageSize=20", cookie=cookie)
    docs = (doc_resp.get("data") or {}).get("list") or []
    doc = docs[0] if docs else None
    chunks = []
    if doc:
        c_resp = api("GET", f"/documents/{doc['docId']}/chunks?page=1&pageSize=50", cookie=cookie)
        chunks = (c_resp.get("data") or {}).get("list") or []
    hits = []
    if kb_id:
        r_resp = api("POST", f"/knowledge-bases/{kb_id}/retrieve-test",
                     {"query": "退货政策", "topK": 5, "minScore": 0.1}, cookie=cookie)
        hits = (r_resp.get("data") or {}).get("hits") or []

    checks = []

    def chk(page, field, api_value, shown, ok):
        checks.append({"page": page, "field": field, "api": api_value, "shown": shown, "ok": ok})

    with sync_playwright() as p:
        browser = p.chromium.launch()
        ctx = browser.new_context(viewport={"width": 1440, "height": 900})
        for c in cookie.split("; "):
            n, _, v = c.partition("=")
            ctx.add_cookies([{"name": n.strip(), "value": v, "domain": "localhost", "path": "/"}])
        page = ctx.new_page()

        # ---------- 知识库列表 ----------
        page.goto(WEB + "/app/knowledge", wait_until="networkidle")
        page.wait_for_timeout(2000)
        txt = norm(page.inner_text("body"))
        chk("列表", "name", kb["name"], kb["name"], norm(kb["name"]) in txt)
        chk("列表", "description", kb["description"], kb["description"],
            norm(kb["description"]) in txt or kb["description"] == "")
        chk("列表", "documentCount", kb["documentCount"], f"{kb['documentCount']} 个文档",
            norm(f"{kb['documentCount']} 个文档") in txt)
        page.screenshot(path=os.path.join(OUT, "align-kb-list.png"), full_page=True)

        # ---------- 知识库详情 ----------
        if doc:
            page.goto(WEB + f"/app/knowledge/{kb_id}", wait_until="networkidle")
            page.wait_for_timeout(2000)
            txt = norm(page.inner_text("body"))
            status_cn = {"READY": "就绪", "UPLOADED": "未知", "FAILED": "失败"}.get(doc["status"], doc["status"])
            chk("详情", "originalName", doc["originalName"], doc["originalName"],
                norm(doc["originalName"]) in txt)
            chk("详情", "fileType", doc["fileType"], doc["fileType"].upper(),
                norm(doc["fileType"].upper()) in txt)
            chk("详情", "fileSize", doc["fileSize"], fmt_size(doc["fileSize"]),
                norm(fmt_size(doc["fileSize"])) in txt)
            chk("详情", "status", doc["status"], status_cn, norm(status_cn) in txt)
            chk("详情", "totalChunks", doc["totalChunks"], doc["totalChunks"],
                norm(doc["totalChunks"]) in txt)
            chk("详情", "createdAt", doc["createdAt"], doc["createdAt"].replace("T", " "),
                norm(doc["createdAt"][:19].replace("T", " ")) in txt)
            page.screenshot(path=os.path.join(OUT, "align-kb-detail.png"), full_page=True)

        # ---------- 切片页 ----------
        if doc and chunks:
            page.goto(WEB + f"/app/knowledge/documents/{doc['docId']}/chunks", wait_until="networkidle")
            page.wait_for_timeout(2000)
            txt = norm(page.inner_text("body"))
            c0 = chunks[0]
            chk("切片", "content(前20字)", c0["content"][:20], c0["content"][:20],
                norm(c0["content"][:20]) in txt)
            chk("切片", "charCount", c0["charCount"], c0["charCount"], norm(c0["charCount"]) in txt)
            chk("切片", "chunkOrd→卡片序号", c0["chunkOrd"], f"切片 #{c0['chunkOrd'] + 1}",
                norm(f"切片 #{c0['chunkOrd'] + 1}") in txt)
            n_cards = page.locator(".ant-card").count()
            chk("切片", "切片条数", len(chunks), f"页面 {n_cards} 张卡片", n_cards >= len(chunks))
            page.screenshot(path=os.path.join(OUT, "align-chunks.png"), full_page=True)

        # ---------- 检索测试页 ----------
        if hits:
            page.goto(WEB + f"/app/knowledge/test/{kb_id}", wait_until="networkidle")
            page.wait_for_timeout(1500)
            page.fill("input[placeholder*='退货政策']", "退货政策")
            page.keyboard.press("Enter")
            page.wait_for_timeout(3000)
            txt = norm(page.inner_text("body"))
            h0 = hits[0]
            chk("检索", "documentName", h0["documentName"], h0["documentName"],
                norm(h0["documentName"]) in txt)
            # antd Progress 的数字渲染在 SVG 里，inner_text 抓不到，用 aria-valuenow 取
            pv = page.locator(".ant-progress").first.get_attribute("aria-valuenow")
            chk("检索", "score→进度条数值", h0["score"], f"{round(h0['score'] * 100)} (aria-valuenow={pv})",
                pv is not None and abs(float(pv) - round(h0["score"] * 100)) <= 1)
            chk("检索", "content(前20字)", h0["content"][:20], h0["content"][:20],
                norm(h0["content"][:20]) in txt)
            page.screenshot(path=os.path.join(OUT, "align-retrieve.png"), full_page=True)

        browser.close()

    # ---------- 打印对齐表 ----------
    print(f"{'页面':6s} {'字段':16s} {'API 返回':38s} {'页面显示':30s} 结果")
    print("-" * 110)
    bad = 0
    for c in checks:
        ok = "✅" if c["ok"] else "❌"
        if not c["ok"]:
            bad += 1
        print(f"{c['page']:6s} {c['field']:16s} {str(c['api'])[:38]:38s} {str(c['shown'])[:30]:30s} {ok}")
    print(f"\n合计 {len(checks)} 项，通过 {len(checks) - bad}，不一致 {bad}")

    with open(os.path.join(OUT, "field-alignment.json"), "w", encoding="utf-8") as f:
        json.dump(checks, f, ensure_ascii=False, indent=2)
    print("[saved]", os.path.join(OUT, "field-alignment.json"))


if __name__ == "__main__":
    main()

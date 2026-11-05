"""字段级对齐验证：把后端 API 返回的字段与前端页面实际渲染出来的文本逐项比对。

用法：python scripts/verify-field-alignment.py
前置：后端 :8080 已起、前端 Vite :3000 已起
（知识库与文档由脚本自建，不依赖库里已有数据）
"""
import json
import os
import re
import time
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


def upload_file(cookie, filename, content):
    """走真实上传接口拿一个 OSS 公网 URL（登记文档依赖它）。"""
    boundary = "----minicoze" + str(int(time.time() * 1000))
    body = b""
    body += f"--{boundary}\r\n".encode()
    body += b'Content-Disposition: form-data; name="type"\r\n\r\nfile\r\n'
    body += f"--{boundary}\r\n".encode()
    body += (f'Content-Disposition: form-data; name="file"; filename="{filename}"\r\n'
             'Content-Type: text/plain\r\n\r\n').encode()
    body += content.encode("utf-8") + b"\r\n"
    body += f"--{boundary}--\r\r\n".encode()
    req = urllib.request.Request(BASE + "/upload", data=body, method="POST")
    req.add_header("Cookie", cookie)
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    with urllib.request.urlopen(req) as r:
        return json.loads(r.read().decode())["data"]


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
    # 🔑 自建带文档的知识库，而不是用列表里碰巧存在的那个：
    # 依赖存量数据会让断言数量随环境浮动（库被别的脚本删了就会静默少测几项），
    # 回归报告看起来「全绿」其实根本没测到东西。
    kb_resp = api("POST", "/knowledge-bases", {
        "name": f"字段对齐-{int(time.time())}", "description": "字段级对齐回归",
        "embeddingModelId": "1900000000000000001"}, cookie=cookie)
    kb = (kb_resp.get("data") or {})
    kb_id = kb["kbId"]
    doc = None
    chunks = []
    hits = []
    try:
        up = upload_file(cookie, f"align-{int(time.time())}.txt",
                         "退货政策：商品支持 7 天无理由退货，退货运费由卖家承担。\n")
        d_resp = api("POST", f"/knowledge-bases/{kb_id}/documents", {
            "fileId": up["fileId"], "fileName": f"align-{int(time.time())}.txt",
            "fileUrl": up["fileUrl"]}, cookie=cookie)
        doc = (d_resp.get("data") or {})
        for _ in range(40):
            s_resp = api("GET", f"/documents/{doc['docId']}/index-status", cookie=cookie)
            if (s_resp.get("data") or {}).get("status") == "READY":
                break
            time.sleep(1)
        # 🔑 索引完成后重新拉一次文档快照：登记响应里的 status 还是 UPLOADED，
        # 拿旧快照去比页面（页面此时已是「就绪」）会误判成不一致。
        d_list = api("GET", f"/knowledge-bases/{kb_id}/documents?page=1&pageSize=20", cookie=cookie)
        dl = (d_list.get("data") or {}).get("list") or []
        doc = next((d for d in dl if d["docId"] == doc["docId"]), doc)
        c_resp = api("GET", f"/documents/{doc['docId']}/chunks?page=1&pageSize=50", cookie=cookie)
        chunks = (c_resp.get("data") or {}).get("list") or []
        r_resp = api("POST", f"/knowledge-bases/{kb_id}/retrieve-test",
                     {"query": "退货政策", "topK": 5, "minScore": 0.1}, cookie=cookie)
        hits = (r_resp.get("data") or {}).get("hits") or []
    finally:
        pass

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

    # ---------- 清理：自建的数据用完就删，不给库里留垃圾 ----------
    try:
        api("DELETE", f"/knowledge-bases/{kb_id}", cookie=cookie)
    except Exception:
        pass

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

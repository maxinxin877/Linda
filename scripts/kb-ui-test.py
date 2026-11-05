"""知识库前端功能全流程实测：建库 → 上传 → 索引 → 切片 → 检索 → 文件页 → 删除。

每个步骤都截图到 logs/frontend-smoke/kb-ui/，并收集 console 错误与失败请求。
"""
import json
import os
import time
import urllib.request

WEB = "http://localhost:3000"
BASE = "http://localhost:8080/api"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "logs", "frontend-smoke", "kb-ui")
os.makedirs(OUT, exist_ok=True)

USER = {"username": "demo@example.com", "password": "Password1"}


def login_cookie():
    req = urllib.request.Request(BASE + "/auth/login", method="POST")
    req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, json.dumps(USER).encode()) as r:
        return [c.split(";")[0] for c in (r.headers.get_all("Set-Cookie") or [])]


def main():
    from playwright.sync_api import sync_playwright

    cookies = login_cookie()
    report = {"steps": [], "console_errors": [], "failed_requests": []}

    def step(name, ok, detail=""):
        report["steps"].append({"step": name, "ok": bool(ok), "detail": detail})
        print(f"[{'OK ' if ok else 'FAIL'}] {name} {detail}")

    with sync_playwright() as p:
        browser = p.chromium.launch()
        ctx = browser.new_context(viewport={"width": 1560, "height": 960})
        for c in cookies:
            n, _, v = c.partition("=")
            ctx.add_cookies([{"name": n.strip(), "value": v, "domain": "localhost", "path": "/"}])
        page = ctx.new_page()
        page.on("console", lambda m: report["console_errors"].append(m.text) if m.type == "error" else None)
        page.on("requestfailed", lambda r: report["failed_requests"].append(f"{r.method} {r.url}"))
        page.on("response", lambda r: report["failed_requests"].append(f"{r.request.method} {r.url} -> {r.status}")
                if "/api/" in r.url and r.status >= 400 else None)

        # ---------- 1. 知识库列表 ----------
        page.goto(WEB + "/app/knowledge", wait_until="networkidle")
        page.wait_for_timeout(1200)
        page.screenshot(path=os.path.join(OUT, "1-kb-list.png"), full_page=True)
        kb_cards = page.locator(".ant-card, .ant-list-item").count()
        step("知识库列表页", kb_cards > 0, f"卡片数={kb_cards}")

        # ---------- 2. 新建知识库（向量模型动态选择） ----------
        kb_name = f"UI实测-{time.strftime('%H%M%S')}"
        page.get_by_role("button", name="新建知识库").click()
        page.wait_for_timeout(800)
        page.locator("#name").fill(kb_name)
        page.locator("#description").fill("知识库前端功能全流程实测")
        page.locator("#embeddingModelId").click()
        page.wait_for_timeout(1000)
        opts = page.locator(".ant-select-item-option").count()
        page.locator(".ant-select-item-option").first.click()
        page.get_by_role("button", name="确认创建").click()
        page.wait_for_timeout(2500)
        page.screenshot(path=os.path.join(OUT, "2-kb-created.png"), full_page=True)
        created = kb_name in page.inner_text("body")
        step("新建知识库（动态选向量模型）", created and opts > 0, f"名称={kb_name} 模型选项={opts}")

        # ---------- 3. 进入详情 → 上传文档 ----------
        page.locator(".ant-card, .ant-list-item, a").filter(has_text=kb_name).first.click()
        page.wait_for_timeout(2000)
        kb_id = page.url.rstrip("/").split("/")[-1]
        tmp = os.path.join(ROOT, "tmp-fileserver", f"kbui-{int(time.time())}.txt")
        with open(os.path.join(ROOT, "tmp-fileserver", "demo-refund.txt"), "rb") as src, open(tmp, "wb") as dst:
            dst.write(src.read())
            dst.write(f"\n// kb-ui smoke {int(time.time())}\n".encode())
        page.locator("input[type=file]").first.set_input_files(tmp)
        toasts = []
        for _ in range(45):
            page.wait_for_timeout(1000)
            toasts = page.locator(".ant-message-notice-content").all_inner_texts()
            if any("索引完成" in t or "索引失败" in t for t in toasts):
                break
        page.wait_for_timeout(800)
        page.screenshot(path=os.path.join(OUT, "3-upload-indexed.png"), full_page=True)
        rows = [t.replace("\t", " ").replace("\n", " ") for t in page.locator(".ant-table-tbody tr").all_inner_texts()]
        doc_row = next((r for r in rows if ".txt" in r), "")
        step("上传→登记→索引", any("索引完成" in t for t in toasts), f"toast={[t for t in toasts]}")
        step("文档表格出现新文档", bool(doc_row), f"row={doc_row[:70]}")

        # ---------- 4. 切片管理页 ----------
        page.get_by_role("button", name="切片管理").first.click()
        page.wait_for_timeout(2500)
        page.screenshot(path=os.path.join(OUT, "4-chunks.png"), full_page=True)
        body = page.inner_text("body")
        chunk_cards = page.locator(".ant-card").count()
        has_chunk_tag = "切片 #" in body
        step("切片管理页", has_chunk_tag and chunk_cards > 0,
             f"卡片数={chunk_cards} 含切片标识={has_chunk_tag}")
        base_cards = chunk_cards

        # ---------- 4.1 新增切片 ----------
        new_text = "优惠券叠加规则：优惠券不可与其他促销活动叠加使用。"
        page.get_by_role("button", name="新增切片").click()
        page.wait_for_timeout(800)
        page.locator(".ant-modal textarea").first.fill(new_text)
        page.screenshot(path=os.path.join(OUT, "4-1-add-chunk.png"), full_page=True)
        page.get_by_role("button", name="确认新增").click()
        page.wait_for_timeout(2500)
        page.screenshot(path=os.path.join(OUT, "4-2-added.png"), full_page=True)
        body = page.inner_text("body")
        cards_after_add = page.locator(".ant-card").count()
        step("新增切片（UI）", cards_after_add == base_cards + 1 and "优惠券叠加规则" in body,
             f"卡片数 {base_cards} → {cards_after_add} 含新内容={'优惠券叠加规则' in body}")

        # ---------- 4.2 编辑切片 ----------
        edit_text = "发票寄送规则：发票会在付款后七个工作日内寄出。"
        # 最后一张卡片就是刚新增的切片
        page.locator(".ant-card").last.get_by_role("button", name="编辑").click()
        page.wait_for_timeout(800)
        page.locator(".ant-modal textarea").first.fill(edit_text)
        page.screenshot(path=os.path.join(OUT, "4-3-edit-chunk.png"), full_page=True)
        page.get_by_role("button", name="保存修改").click()
        page.wait_for_timeout(2500)
        page.screenshot(path=os.path.join(OUT, "4-4-edited.png"), full_page=True)
        body = page.inner_text("body")
        step("编辑切片（UI）", "发票寄送规则" in body and "优惠券叠加规则" not in body,
             f"含新内容={'发票寄送规则' in body} 旧内容残留={'优惠券叠加规则' in body}")

        # ---------- 4.3 禁用切片 ----------
        page.locator(".ant-switch").last.click()
        page.wait_for_timeout(2000)
        page.screenshot(path=os.path.join(OUT, "4-5-disabled.png"), full_page=True)
        body = page.inner_text("body")
        step("禁用切片（UI）", "已禁用" in body, f"含已禁用标识={'已禁用' in body}")
        # 恢复启用，避免影响后续步骤
        page.locator(".ant-switch").last.click()
        page.wait_for_timeout(1500)

        # ---------- 4.4 删除切片 ----------
        cards_before_del = page.locator(".ant-card").count()
        page.locator(".ant-card").last.get_by_role("button", name="删除").click()
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(OUT, "4-6-delete-confirm.png"), full_page=True)
        modal = page.locator(".ant-modal-confirm")
        if modal.count():
            modal.get_by_role("button", name="确认删除").click()
        page.wait_for_timeout(2500)
        page.screenshot(path=os.path.join(OUT, "4-7-deleted.png"), full_page=True)
        cards_after_del = page.locator(".ant-card").count()
        body = page.inner_text("body")
        step("删除切片（UI）", cards_after_del == cards_before_del - 1 and "发票寄送规则" not in body,
             f"卡片数 {cards_before_del} → {cards_after_del} 内容残留={'发票寄送规则' in body}")

        # ---------- 5. 检索测试 ----------
        page.goto(WEB + f"/app/knowledge/test/{kb_id}", wait_until="networkidle")
        page.wait_for_timeout(1500)
        page.get_by_placeholder("请输入你想测试的问题，例如：退货政策是什么？").fill("退货政策")
        page.get_by_role("button", name="立即检索").click()
        page.wait_for_timeout(3000)
        page.screenshot(path=os.path.join(OUT, "5-retrieve.png"), full_page=True)
        body = page.inner_text("body")
        has_top1 = "Top 1" in body
        score_txt = ""
        try:
            # antd v5 Progress 的数值在 aria-valuenow 上
            score_txt = page.locator(".ant-progress").first.get_attribute("aria-valuenow") or ""
            score_ok = float(score_txt) > 0
        except Exception:
            score_ok = False
        step("检索测试（命中+相似度）", has_top1 and score_ok,
             f"Top1存在={has_top1} 相似度={score_txt}%")

        # ---------- 6. 文件资源页 ----------
        page.goto(WEB + "/app/knowledge/files", wait_until="networkidle")
        page.wait_for_timeout(1800)
        page.screenshot(path=os.path.join(OUT, "6-file-list.png"), full_page=True)
        fbody = page.inner_text("body")
        step("文件资源页", ".txt" in fbody, f"含txt记录={'.txt' in fbody}")

        # ---------- 7. 删除文档 ----------
        page.goto(WEB + f"/app/knowledge/{kb_id}", wait_until="networkidle")
        page.wait_for_timeout(1800)
        # 只数文档行（antd 表格还有一个空的 measure row，不能混进行数）
        def doc_rows():
            return [t for t in page.locator(".ant-table-tbody tr").all_inner_texts() if ".txt" in t]

        before = len(doc_rows())
        page.get_by_role("button", name="删除").first.click()
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(OUT, "7-delete-confirm.png"), full_page=True)
        # 删除用的是统一 Modal.confirm（utils/confirm.tsx），不是 Popconfirm
        modal = page.locator(".ant-modal-confirm")
        if modal.count():
            modal.get_by_role("button", name="确认删除").click()
        page.wait_for_timeout(3000)
        page.screenshot(path=os.path.join(OUT, "8-deleted.png"), full_page=True)
        after = len(doc_rows())
        toast_txt = " ".join(page.locator(".ant-message-notice-content").all_inner_texts())
        step("删除文档", after < before or "删除成功" in toast_txt,
             f"文档行 {before} → {after} toast={toast_txt!r}")

        browser.close()

    real_errors = [e for e in report["console_errors"] if "antd" not in e]
    step("console 无真实错误", len(real_errors) == 0, f"errors={real_errors[:3]}")
    step("无失败请求", len(report["failed_requests"]) == 0, f"failed={report["failed_requests"][:3]}")

    with open(os.path.join(OUT, "kb-ui-report.json"), "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=2)
    passed = sum(1 for s in report["steps"] if s["ok"])
    print(f"\n合计 {len(report['steps'])} 步，通过 {passed}，失败 {len(report['steps']) - passed}")
    print("[截图]", OUT)


if __name__ == "__main__":
    main()

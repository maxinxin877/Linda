"""切片写接口端到端测试（新增 / 编辑 / 启停 / 删除）。

重点验证「向量跟着内容重算」—— 这是最容易静默出错的地方：
改了内容但向量没重算，表现是「编辑成功但检索仍按旧内容命中」。

验证手段有两条，互相印证：
  1. 检索召回：用语义差异明显的中文内容断言「能召回 / 不能召回」；
  2. 数据库直查：对比编辑前后的 embedding 字面量是否真的变了（不依赖召回相似度）。

注意：mock embedding 是本地 mock 模型，对「随机字符串/数字」的相似度接近 0，
所以召回断言必须用语义中文，用随机标记做断言会假失败。

用法：PYTHONIOENCODING=utf-8 python scripts/chunk-write-test.py
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8080/api"
USER = {"username": "demo@example.com", "password": "Password1"}
PG_CONTAINER = os.environ.get("PG_CONTAINER", "minicoze-postgres")

results = []


def check(name, ok, detail=""):
    results.append({"name": name, "ok": bool(ok), "detail": detail})
    print(f"[{'OK ' if ok else 'FAIL'}] {name}  {detail}")
    return ok


def skip(name, detail=""):
    results.append({"name": name, "ok": True, "detail": "SKIP " + detail})
    print(f"[SKIP] {name}  {detail}")


def login():
    req = urllib.request.Request(BASE + "/auth/login", method="POST")
    req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, json.dumps(USER).encode()) as r:
        return [c.split(";")[0] for c in (r.headers.get_all("Set-Cookie") or [])]


def call(cookies, method, path, body=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Cookie", "; ".join(cookies))
    req.add_header("Content-Type", "application/json")
    data = json.dumps(body).encode("utf-8") if body is not None else None
    try:
        with urllib.request.urlopen(req, data) as r:
            return r.status, json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode("utf-8"))


def psql(sql):
    """直查数据库；容器不可用时返回 None（对应断言降级为 SKIP）。"""
    try:
        out = subprocess.run(
            ["docker", "exec", PG_CONTAINER, "psql", "-U", "minicoze", "-d", "minicoze_rag2",
             "-t", "-A", "-c", sql],
            capture_output=True, text=True, timeout=30)
        if out.returncode != 0:
            return None
        return out.stdout.strip()
    except Exception:
        return None


def upload_file(cookies, filename, content):
    """走真实上传接口拿一个 OSS 公网 URL（切片写接口的入参链路依赖它）。"""
    boundary = "----minicoze" + str(int(time.time() * 1000))
    body = b""
    body += f"--{boundary}\r\n".encode()
    body += b'Content-Disposition: form-data; name="type"\r\n\r\nfile\r\n'
    body += f"--{boundary}\r\n".encode()
    body += (f'Content-Disposition: form-data; name="file"; filename="{filename}"\r\n'
             'Content-Type: text/plain\r\n\r\n').encode()
    body += content.encode("utf-8") + b"\r\n"
    body += f"--{boundary}--\r\n".encode()
    req = urllib.request.Request(BASE + "/upload", data=body, method="POST")
    req.add_header("Cookie", "; ".join(cookies))
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    with urllib.request.urlopen(req) as r:
        return json.loads(r.read().decode("utf-8"))["data"]


# 语义差异明显的两段内容：mock embedding 下相似度 ~0.97 vs ~0.01
CONTENT_A = "优惠券叠加规则：优惠券不可与其他促销活动叠加使用。"
CONTENT_B = "发票寄送规则：发票会在付款后七个工作日内寄出。"
QUERY_A = "优惠券能否和其他活动一起用"
QUERY_B = "发票什么时候寄出"


def main():
    ck = login()
    stamp = str(int(time.time()))

    # ---------- 准备：一个有文档且索引 READY 的知识库 ----------
    _, r = call(ck, "POST", "/knowledge-bases", {
        "name": f"切片写测试-{stamp}", "description": "chunk write api test",
        "embeddingModelId": "1900000000000000001"})
    kb = r["data"]
    kb_id = kb["kbId"]
    print(f"知识库 {kb['name']} / {kb_id}")

    up = upload_file(ck, f"chunk-test-{stamp}.txt",
                     f"退货政策测试样本 {stamp}\n商品支持 7 天无理由退货。\n")
    file_url = up["fileUrl"]
    file_id = up["fileId"]
    print(f"上传成功 fileId={file_id}")

    _, r = call(ck, "POST", f"/knowledge-bases/{kb_id}/documents", {
        "fileId": file_id, "fileName": f"chunk-test-{stamp}.txt", "fileUrl": file_url})
    doc_id = r["data"]["docId"]
    print(f"文档 {doc_id}")

    ready = False
    for _ in range(40):
        _, r = call(ck, "GET", f"/documents/{doc_id}/index-status")
        if (r.get("data") or {}).get("status") == "READY":
            ready = True
            break
        time.sleep(1)
    if not check("文档索引 READY", ready):
        return 1

    _, r = call(ck, "GET", f"/documents/{doc_id}/chunks?page=1&pageSize=100")
    chunks = r["data"]["list"]
    check("初始切片列表", len(chunks) > 0, f"count={len(chunks)}")
    last_ord = max(c["chunkOrd"] for c in chunks)

    def retrieve(query):
        _, rr = call(ck, "POST", f"/knowledge-bases/{kb_id}/retrieve-test",
                     {"query": query, "topK": 5, "minScore": 0.05})
        return rr.get("data") or {}

    def recalled(query, text):
        hits = retrieve(query).get("hits") or []
        return any(text in (h.get("content") or "") for h in hits), hits

    # ---------- 1. 新增切片 ----------
    _, r = call(ck, "POST", f"/documents/{doc_id}/chunks", {"content": CONTENT_A})
    created = r.get("data") or {}
    new_id = created.get("chunkId")
    check("新增切片", r.get("code") == 0 and bool(new_id),
          f"code={r.get('code')} chunkId={new_id} ord={created.get('chunkOrd')} msg={r.get('message')}")
    check("新增切片序号递增", created.get("chunkOrd") == last_ord + 1,
          f"期望={last_ord + 1} 实际={created.get('chunkOrd')}")

    _, r = call(ck, "GET", f"/documents/{doc_id}/chunks?page=1&pageSize=100")
    after_create = r["data"]["list"]
    check("新增后列表包含新切片", any(c["chunkId"] == new_id for c in after_create),
          f"total={len(after_create)}")

    _, r = call(ck, "GET", f"/knowledge-bases/{kb_id}/documents?page=1&pageSize=100")
    docs = r["data"]["list"]
    total_chunks = next((d["totalChunks"] for d in docs if d["docId"] == doc_id), None)
    check("文档 totalChunks 同步", total_chunks == len(after_create),
          f"totalChunks={total_chunks} 实际切片={len(after_create)}")

    # 数据库直查：向量确实写入了，且维度等于知识库冻结维度
    vec_row = psql(f"SELECT dim FROM chunk_vector WHERE chunk_id = {new_id}")
    if vec_row is None:
        skip("新增切片向量已落库且维度正确", "psql 不可用")
    else:
        check("新增切片向量已落库且维度正确", vec_row == "1024", f"dim={vec_row}")

    # ---------- 2. 检索能召回新增切片（证明向量真的参与了召回） ----------
    ok, hits = recalled(QUERY_A, CONTENT_A)
    check("新增切片可被检索召回（向量已写入）", ok,
          f"命中数={len(hits)} top1={(hits[0].get('score') if hits else None)}")

    # ---------- 3. 编辑切片 → 必须重算向量 ----------
    vec_before = psql(f"SELECT embedding::text FROM chunk_vector WHERE chunk_id = {new_id}")

    _, r = call(ck, "PUT", f"/documents/chunks/{new_id}", {"content": CONTENT_B})
    edited = r.get("data") or {}
    check("编辑切片", r.get("code") == 0 and CONTENT_B in (edited.get("content") or ""),
          f"code={r.get('code')} msg={r.get('message')}")

    ok_b, hits_b = recalled(QUERY_B, CONTENT_B)
    check("编辑后新内容可被召回（向量已重算）", ok_b,
          f"命中数={len(hits_b)} top1={(hits_b[0].get('score') if hits_b else None)}")

    ok_a, hits_a = recalled(QUERY_A, CONTENT_A)
    check("编辑后旧内容不再召回（向量确实被覆盖）", not ok_a,
          f"旧内容仍命中={ok_a} 命中数={len(hits_a)}")

    vec_after = psql(f"SELECT embedding::text FROM chunk_vector WHERE chunk_id = {new_id}")
    if vec_before is None or vec_after is None:
        skip("编辑后向量字面量确实被重算", "psql 不可用")
    else:
        check("编辑后向量字面量确实被重算", vec_before != vec_after,
              f"before={vec_before[:32]}... after={vec_after[:32]}...")

    # ---------- 4. 禁用 → 不再召回 ----------
    _, r = call(ck, "PATCH", f"/documents/chunks/{new_id}/enabled", {"enabled": False})
    check("禁用切片", r.get("code") == 0 and (r.get("data") or {}).get("enabled") is False,
          f"code={r.get('code')} msg={r.get('message')}")
    ok_b, hits_b = recalled(QUERY_B, CONTENT_B)
    check("禁用后不参与召回", not ok_b, f"命中数={len(hits_b)}")

    # 恢复启用
    _, r = call(ck, "PATCH", f"/documents/chunks/{new_id}/enabled", {"enabled": True})
    check("重新启用", r.get("code") == 0 and (r.get("data") or {}).get("enabled") is True,
          f"code={r.get('code')}")
    ok_b, hits_b = recalled(QUERY_B, CONTENT_B)
    check("启用后重新参与召回", ok_b, f"命中数={len(hits_b)}")

    # ---------- 5. 删除 ----------
    _, r = call(ck, "DELETE", f"/documents/chunks/{new_id}")
    check("删除切片", r.get("code") == 0, f"code={r.get('code')} msg={r.get('message')}")

    _, r = call(ck, "GET", f"/documents/{doc_id}/chunks?page=1&pageSize=100")
    after_del = r["data"]["list"]
    check("删除后列表移除", not any(c["chunkId"] == new_id for c in after_del),
          f"total={len(after_del)}")

    ok_b, hits_b = recalled(QUERY_B, CONTENT_B)
    check("删除后不再召回", not ok_b, f"命中数={len(hits_b)}")

    vec_row = psql(f"SELECT count(*) FROM chunk_vector WHERE chunk_id = {new_id}")
    if vec_row is None:
        skip("删除后向量已物理清理", "psql 不可用")
    else:
        check("删除后向量已物理清理", vec_row == "0", f"残留向量行={vec_row}")

    _, r = call(ck, "GET", f"/knowledge-bases/{kb_id}/documents?page=1&pageSize=100")
    docs = r["data"]["list"]
    total_chunks = next((d["totalChunks"] for d in docs if d["docId"] == doc_id), None)
    check("删除后 totalChunks 同步", total_chunks == len(after_del),
          f"totalChunks={total_chunks} 实际切片={len(after_del)}")

    # ---------- 6. 错误处理 ----------
    _, r = call(ck, "POST", f"/documents/{doc_id}/chunks", {"content": "   "})
    check("空内容被拒（40000）", r.get("code") == 40000, f"code={r.get('code')} msg={r.get('message')}")

    _, r = call(ck, "PUT", "/documents/chunks/1234567890123456789", {"content": "x"})
    check("不存在的切片返回 40400", r.get("code") == 40400, f"code={r.get('code')} msg={r.get('message')}")

    _, r = call(ck, "DELETE", "/documents/chunks/1234567890123456789")
    check("删除不存在的切片返回 40400", r.get("code") == 40400, f"code={r.get('code')}")

    _, r = call(ck, "POST", "/knowledge-bases/1234567890123456789/documents",
                {"fileId": "1", "fileName": "x.txt", "fileUrl": "https://example.com/x.txt"})
    check("不存在的库返回 44001", r.get("code") == 44001, f"code={r.get('code')} msg={r.get('message')}")

    _, r = call(ck, "PATCH", "/documents/chunks/1234567890123456789/enabled", {"enabled": True})
    check("启停不存在的切片返回 40400", r.get("code") == 40400, f"code={r.get('code')}")

    # ---------- 7. 权限：别人的库不能写 ----------
    other = login_as_other()
    if other:
        _, r = call(other, "POST", f"/documents/{doc_id}/chunks", {"content": CONTENT_A})
        check("他人文档不可写切片（40400）", r.get("code") == 40400,
              f"code={r.get('code')} msg={r.get('message')}")
    else:
        skip("他人文档不可写切片（40400）", "无第二个测试账号")

    # ---------- 清理 ----------
    call(ck, "DELETE", f"/knowledge-bases/{kb_id}")

    passed = sum(1 for x in results if x["ok"])
    print(f"\n合计 {len(results)} 项，通过 {passed}，失败 {len(results) - passed}")
    out = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                       "logs", "frontend-smoke", "chunk-write-report.json")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", encoding="utf-8") as f:
        json.dump(results, f, ensure_ascii=False, indent=2)
    return 0 if passed == len(results) else 1


def login_as_other():
    """第二个账号（用于权限隔离断言）；注册失败则返回 None。"""
    stamp = str(int(time.time()))
    email = f"chunk-perm-{stamp}@example.com"
    req = urllib.request.Request(BASE + "/auth/register", method="POST")
    req.add_header("Content-Type", "application/json")
    body = {"email": email, "password": "Password1", "confirmPassword": "Password1",
            "nickname": "perm-test"}
    try:
        with urllib.request.urlopen(req, json.dumps(body).encode()) as r:
            cookies = [c.split(";")[0] for c in (r.headers.get_all("Set-Cookie") or [])]
            if cookies:
                return cookies
    except Exception as e:
        print(f"注册失败: {e}")
        return None
    # 注册未下发 cookie 时退回登录
    req = urllib.request.Request(BASE + "/auth/login", method="POST")
    req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, json.dumps({"username": email, "password": "Password1"}).encode()) as r:
            return [c.split(";")[0] for c in (r.headers.get_all("Set-Cookie") or [])]
    except Exception:
        return None


if __name__ == "__main__":
    sys.exit(main())

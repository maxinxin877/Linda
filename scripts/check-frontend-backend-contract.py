"""比对前端实际调用的接口与后端已实现的路由，找出「前端有、后端没有」的清单。

2026-11-11（知识库二期批次 0）起，这个脚本是 **CI 的守门员**，行为变了三处：

1. **会失败**：以前只打印，永远退出 0 —— CI 里等于纸面绿灯。现在「新增缺口」会退出码 1；
2. **有基线**：已知缺口登记在本文件末尾的 `KNOWN_MISSING`（每行 `(METHOD, 路径)`）。
   基线里的条目不算失败（它们多半在别人的模块里，本期无权改）；但基线条目如果**已经不存在**
   会打印提醒（该从基线里删掉了），不失败 —— 免得 CI 因为「修好了」而红；
3. **带断言**：除了路由缺口，还断言「知识库域的关键契约形态」（分页参数、错误码登记）。
   断言项在 `KNOWLEDGE_ASSERTIONS` 里，改接口时同步改这里。

已知缺口登记在下面 `KNOWN_MISSING`（**故意不单独建文件**：`scripts/` 下的 `*.txt`
被 `.gitignore` 的 `*.txt` 规则忽略，另建基线文件会提交不上去）。

编码坑：`minicoze-web/src/router/index.tsx` 不是 UTF-8（GBK 中文注释），
`io.open(..., encoding="utf-8")` 会直接抛 UnicodeDecodeError 把整个检查打断 ——
所以这里一律用 `errors="replace"`，宁可读到乱码也不能崩。
"""
import io
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAVA_SRC = os.path.join(ROOT, "minicoze-server/src/main/java/com/minicoze/server")
WEB_SRC = os.path.join(ROOT, "minicoze-web/src")

# 已知缺口：「前端调用了、后端没实现」且**本期改不了**的。
# 登记原则：只在「确实改不了」时登记，并写清为什么不改。
# 知识库域（knowledge/** + 知识库前端）**不允许**登记缺口 —— 那是要修的，不是要容忍的。
# 格式：(METHOD, 归一化路径)，路径里的 {} 表示模板变量段（通配）。
KNOWN_MISSING = {
    # 示例（当前为空）：
    # ("GET", "/agents/{}/{}/{}"),
}


def java_source(rel_path):
    """读后端源码（相对 common/../ 下），不存在返回空串。"""
    p = os.path.join(JAVA_SRC, rel_path)
    return read_text(p) if os.path.exists(p) else ""


def code_contains(rel_path, *needles):
    """源码里是否同时含这些片段（用于契约类断言：参数名/DTO 字段被删掉时能及时发现）。"""
    s = java_source(rel_path)
    if not s:
        return False, f"文件不存在：{rel_path}"
    missing = [n for n in needles if n not in s]
    if missing:
        return False, "缺少：" + ",".join(missing)
    return True, "已含 " + ",".join(needles)


def web_code_contains(rel_path, *needles):
    """前端源码里是否同时含这些片段（相对 minicoze-web/src）。"""
    p = os.path.join(WEB_SRC, rel_path)
    if not os.path.exists(p):
        return False, f"文件不存在：{rel_path}"
    s = read_text(p)
    missing = [n for n in needles if n not in s]
    if missing:
        return False, "缺少：" + ",".join(missing)
    return True, "已含 " + ",".join(needles)


def migration_contains(rel_path, *needles):
    """迁移脚本里是否含这些片段（相对 minicoze-server/src/main/resources）。"""
    p = os.path.join(ROOT, "minicoze-server/src/main/resources", rel_path)
    if not os.path.exists(p):
        return False, f"迁移不存在：{rel_path}"
    s = read_text(p)
    missing = [n for n in needles if n not in s]
    if missing:
        return False, "缺少：" + ",".join(missing)
    return True, "已含 " + ",".join(needles)


def doc_contains(rel_name, *needles):
    """顶层 docs/ 文档里是否同时含这些片段。"""
    p = os.path.join(ROOT, "docs", rel_name)
    if not os.path.exists(p):
        return False, f"文档不存在：{rel_name}"
    s = read_text(p)
    missing = [n for n in needles if n not in s]
    if missing:
        return False, "缺少：" + ",".join(missing)
    return True, "已含 " + ",".join(needles)


def read_text(path):
    """统一读文本：非 UTF-8 不抛异常（见模块 docstring 的编码坑）。"""
    with io.open(path, encoding="utf-8", errors="replace") as f:
        return f.read()


def request_param_names(text):
    """取出片段里 @RequestParam 声明的**参数名**。

    别用 `@RequestParam[^)]*\\s*(\\w+)\\s*\\)` 这种写法 —— 它匹配不到
    `@RequestParam(required = false) Integer page`：注解括号里没有 `)` 之前的参数名，
    正则会一路滑到下一个 `)` 才停，结果永远抓不到 page / pageSize。
    正确做法：先跳掉整个注解括号，再取剩下的类型+变量名里的**最后一个**标识符。
    """
    names = set()
    for m in re.finditer(r'@RequestParam\b(?:\([^)]*\))?', text):
        frag = re.split(r'[,)]', text[m.end():])[0]
        ids = re.findall(r'\b(\w+)\b', frag)
        if ids:
            names.add(ids[-1])
    return names


# ---------------- 后端 ----------------
backend = set()
backend_params = {}
for root, _, files in os.walk(JAVA_SRC):
    for f in files:
        if not f.endswith("Controller.java"):
            continue
        s = read_text(os.path.join(root, f))
        m = re.search(r'@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"', s)
        base = m.group(1) if m else ""
        for mm in re.finditer(r'@(Get|Post|Put|Delete|Patch)Mapping(?:\s*\(\s*(?:value\s*=\s*)?"([^"]*)"[^)]*\))?', s):
            meth = mm.group(1).upper()
            p = mm.group(2)
            tail = s[mm.end():mm.end() + 500]
            if p is None:
                pvs = re.findall(r'@PathVariable(?:\(\s*(?:name\s*=\s*)?"([^"]*)"\s*\))?\s*(\w+)\s*\)', tail)
                names = [a or b for a, b in pvs]
                rps = request_param_names(tail)
                names = [n for n in names if n not in rps]
                p = ("/" + "/".join("{" + n + "}" for n in names)) if names else ""
            full = (base + p).replace("//", "/")
            backend.add((meth, full))
            # 同一个方法后面还有别的 @RequestParam（分页/筛选），一并记下来
            params = backend_params.setdefault((meth, full), set())
            params.update(request_param_names(tail))

# ---------------- 前端 ----------------
frontend = []
# 🔑 必须包含 patch：漏掉 PATCH 会让「前端调用了、后端没实现」这类缺口静默漏检
# （切片启停用的就是 PATCH，漏了就等于没做契约检查）
pat = re.compile(r'http\.(get|post|put|delete|patch)\s*(?:<[^>]*>)?\s*\(\s*([`\'"])(.*?)\2', re.S)
for root, _, files in os.walk(WEB_SRC):
    for f in files:
        if not f.endswith((".ts", ".tsx")):
            continue
        p = os.path.join(root, f)
        s = read_text(p)
        for m in pat.finditer(s):
            meth = m.group(1).upper()
            raw = m.group(3)
            norm = re.sub(r"\$\{[^}]*\}", "{}", raw)
            norm = norm.split("?")[0].rstrip("/")
            if not norm.startswith("/"):
                continue
            frontend.append((meth, norm, raw, p))


def match(meth, path):
    """路径段数相同即可能匹配；`{xxx}`（后端占位）与 `{}`（前端模板变量）都是通配。

    前端把 `${id}` 归一成 `{}` 是通配符：像
    `getBindings(id, 'plugins'|'workflows'|'knowledge-bases')` 这种写法，
    静态扫描看不出来，只能当通配处理 —— 否则会误报成「后端没实现」。
    代价：模板变量那一段写错字查不出来（字面量段仍然严格比对）。
    """
    for bm, bp in backend:
        if bm != meth:
            continue
        pp, ff = bp.split("/"), path.split("/")
        if len(pp) != len(ff):
            continue
        if all(a.startswith("{") or b == "{}" or a == b for a, b in zip(pp, ff)):
            return True
    return False


def normalize_entry(entry):
    """基线条目归一：`GET /x/{id}` 与前端归一后的路径比较。"""
    parts = entry.split()
    if len(parts) != 2:
        return None
    meth, path = parts[0].upper(), parts[1].split("?")[0].rstrip("/")
    return (meth, path)


baseline = set()
for e in KNOWN_MISSING:
    normalized = normalize_entry(" ".join(e))
    if normalized:
        baseline.add(normalized)

missing = []
for meth, norm, raw, src in sorted(set(frontend)):
    if not match(meth, norm):
        missing.append((meth, norm, raw, src))

print("=== 前端调用了、后端没有实现 ===")
for meth, norm, raw, src in missing:
    print(f"  {meth:6s} {raw:46s} <- {os.path.relpath(src, ROOT)}")
print(f"合计 {len(missing)} 个（基线内 {len(missing) - len([m for m in missing if (m[0], m[1]) in baseline])} 个新增）")

new_missing = [m for m in missing if (m[0], m[1]) not in baseline]
stale = [e for e in sorted(baseline) if not any((m[0], m[1]) == e for m in missing)]

print("\n=== 基线提醒（这些缺口已经不存在了，可以从基线里删掉） ===")
if stale:
    for meth, path in stale:
        print(f"  {meth:6s} {path}")
else:
    print("  （无）")

print("\n=== 后端已实现、前端未调用（仅参考） ===")
for meth, bp in sorted(backend):
    if "/mock-model-service" in bp or "/internal/" in bp:
        continue
    if not any(match(meth, fp) for fm, fp, _, _ in frontend):
        print(f"  {meth:6s} {bp}")

# ---------------- 知识库域契约断言 ----------------
# 这些是「硬指标」的可判定形态：分页参数必须在服务端（前端不该自己截断）、
# 错误码必须先登记再抛出。断言失败 = CI 红。
ERROR_CODE_FILE = os.path.join(JAVA_SRC, "common/ErrorCode.java")


def params_of(meth, path):
    """按路径匹配取 @RequestParam 名字（路径里的 {x} 允许任意值）。"""
    out = set()
    for (bm, bp), ps in backend_params.items():
        if bm != meth:
            continue
        pp, ff = bp.split("/"), path.split("/")
        if len(pp) != len(ff):
            continue
        if all(a.startswith("{") or a == b for a, b in zip(pp, ff)):
            out |= ps
    return out


KNOWLEDGE_ASSERTIONS = [
    # (编号, 描述, 判定函数)
    ("KB-CONTENT-1", "GET /knowledge-bases 支持 page/pageSize/keyword（库列表真分页在服务端）",
     lambda: {"page", "pageSize", "keyword"} <= params_of("GET", "/knowledge-bases")),
    ("KB-CONTENT-2", "GET /knowledge-bases/{kbId}/documents 支持 page/pageSize（文档列表真分页）",
     lambda: {"page", "pageSize"} <= params_of("GET", "/knowledge-bases/{kbId}/documents")),
    ("KB-CONTENT-3", "GET /documents/{docId}/chunks 支持 page/pageSize（切片列表真分页）",
     lambda: {"page", "pageSize"} <= params_of("GET", "/documents/{docId}/chunks")),
    ("KB-CONTENT-4", "切片启停用走 PATCH /documents/chunks/{chunkId}/enabled（别改成 PUT/POST）",
     lambda: ("PATCH", "/documents/chunks/{chunkId}/enabled") in backend),
    ("KB-CONTENT-6", "GET /documents/{docId}/chunks 支持 keyword/enabled（切片筛选在服务端）",
     lambda: {"keyword", "enabled"} <= params_of("GET", "/documents/{docId}/chunks")),
    ("KB-CONTENT-7", "GET /knowledge-bases/{kbId}/documents 支持 status（文档状态筛选在服务端）",
     lambda: "status" in params_of("GET", "/knowledge-bases/{kbId}/documents")),
    ("KB-CONTENT-10", "GET /knowledge-bases/{kbId}/documents 支持 keyword（文档名筛选在服务端）",
     lambda: "keyword" in params_of("GET", "/knowledge-bases/{kbId}/documents")),
    ("KB-CONTENT-11", "库级切片配置端点在（PUT /knowledge-bases/{kbId}/chunk-config）",
     lambda: ("PUT", "/knowledge-bases/{kbId}/chunk-config") in backend),
    ("KB-CONTENT-12", "库级切片配置读取在（GET /knowledge-bases/{kbId} 的 KbVO 里带 chunkConfig）",
     lambda: code_contains("knowledge/vo/KbVO.java", "chunkConfig")),
]

# 覆盖确认契约（ADR-KB2-04）：代码类断言。
# 为什么不用路由断言：confirmOverwrite 是 **body 字段**，不是 query 参数，
# 静态路由扫描看不见它 —— 只能直接查源码里字段还在不在。
CODE_ASSERTIONS = [
    ("KB-CONTENT-8", "reparse 的覆盖确认契约在（DocumentController + ReparseDocDTO 含 confirmOverwrite）",
     lambda: code_contains("knowledge/controller/DocumentController.java", "confirmOverwrite")
     and code_contains("knowledge/dto/ReparseDocDTO.java", "confirmOverwrite")),
    ("KB-CONTENT-9", "批量重解析的覆盖确认契约在（BatchDocDTO 含 confirmOverwrite）",
     lambda: code_contains("knowledge/dto/BatchDocDTO.java", "confirmOverwrite")),
    ("KB-CONTENT-13", "文档级切分覆盖契约在（RegisterDocDTO / ReparseDocDTO / BatchDocDTO 都含 chunkConfig）",
     lambda: code_contains("knowledge/dto/RegisterDocDTO.java", "chunkConfig")
     and code_contains("knowledge/dto/ReparseDocDTO.java", "chunkConfig")
     and code_contains("knowledge/dto/BatchDocDTO.java", "chunkConfig")),
    ("KB-CONTENT-14", "三档切分策略的校验在（ChunkConfig 支持 default/markdown/custom）",
     lambda: code_contains("knowledge/chunk/ChunkConfig.java", "STRATEGY_MARKDOWN")
     and code_contains("knowledge/chunk/ChunkConfig.java", "STRATEGY_CUSTOM")),
    # ---------------- 创建即配置扩展（2026-11-17） ----------------
    ("KB-CONTENT-15", "库级解析配置端点在（PUT /knowledge-bases/{kbId}/parse-config）",
     lambda: ("PUT", "/knowledge-bases/{kbId}/parse-config") in backend),
    ("KB-CONTENT-16", "KbVO 暴露 parseConfig / hybridAlpha / effectiveHybridAlpha",
     lambda: code_contains("knowledge/vo/KbVO.java", "parseConfig")
     and code_contains("knowledge/vo/KbVO.java", "hybridAlpha")
     and code_contains("knowledge/vo/KbVO.java", "effectiveHybridAlpha")),
    ("KB-CONTENT-17", "HitVO 暴露 fusedScore / lexicalScore（混合检索观测）",
     lambda: code_contains("knowledge/vo/HitVO.java", "fusedScore")
     and code_contains("knowledge/vo/HitVO.java", "lexicalScore")),
    ("KB-CONTENT-18", "建库入参含 parseConfig / chunkConfig / hybridAlpha",
     lambda: code_contains("knowledge/dto/CreateKbDTO.java", "parseConfig")
     and code_contains("knowledge/dto/CreateKbDTO.java", "chunkConfig")
     and code_contains("knowledge/dto/CreateKbDTO.java", "hybridAlpha")),
    ("KB-CONTENT-19", "迁移脚本 V2.1.2 含 parse_config / embed_content / hybrid_alpha",
     lambda: migration_contains("db/migration/V2.1.2__kb_parse_config_and_hybrid.sql",
                                "parse_config", "embed_content", "hybrid_alpha")),
    ("KB-CONTENT-20", "前端存在 ParseConfigForm 且明示「仅 PDF 生效」",
     lambda: web_code_contains("components/knowledge/ParseConfigForm.tsx", "仅 PDF 生效")),
    ("KB-CONTENT-21", "前端建库入参加 parseConfig / hybridAlpha",
     lambda: web_code_contains("api/knowledge.ts", "parseConfig")
     and web_code_contains("api/knowledge.ts", "hybridAlpha")),
    # 文档同步断言：接口改了但 rag-api.md 忘了跟，是最容易溜过去的一类漂移。
    ("KB-CONTENT-22", "docs/rag-api.md 已同步新端点与融合分字段",
     lambda: doc_contains("rag-api.md",
                          "parse-config", "retrieve-config",
                          "fusedScore", "lexicalScore", "V2.1.2")),
    # 回归断言：default / markdown 两档后端只接受 strategy，多带 chunkSize/overlap/boundary
    # 就是 40000。前端曾把草稿整体提交，导致「新建知识库」100% 失败（2026-11-17 修）。
    # 这条锁住「必须走 chunkConfigForRequest 转换」，别再手工拼同一份 body。
    ("KB-CONTENT-23", "前端切分配置统一走 chunkConfigForRequest（禁止手拼 boundary）",
     lambda: web_code_contains("components/knowledge/ChunkConfigForm.tsx",
                              "export function chunkConfigForRequest")
     and web_code_contains("pages/KnowledgePage.tsx", "chunkConfigForRequest(")
     and web_code_contains("pages/KnowledgeDetailPage.tsx", "chunkConfigForRequest(")),
    # 单文档命中上限（2026-11-22 补前端入口）：
    # 后端 V2.1.3 起就支持，但前端一直没暴露 —— 用户看得见「命中文档数」却改不了。
    # 这四条锁住「后端能存 + 前端能读 + 前端能写 + 写的是同一个字段名」，
    # 少一条就会出现「界面能改但存不进去」这类半截实现。
    ("KB-CONTENT-24", "库级检索配置入参含 maxHitsPerDocument（后端可存）",
     lambda: code_contains("knowledge/dto/UpdateKbRetrieveConfigDTO.java", "maxHitsPerDocument")
     and code_contains("knowledge/dto/CreateKbDTO.java", "maxHitsPerDocument")
     and code_contains("knowledge/vo/KbVO.java", "maxHitsPerDocument")),
    ("KB-CONTENT-25", "前端 api/knowledge.ts 暴露 maxHitsPerDocument（前后端同名字段）",
     lambda: web_code_contains("api/knowledge.ts", "maxHitsPerDocument")),
    ("KB-CONTENT-26", "前端检索配置面板渲染单文档命中上限",
     lambda: web_code_contains("components/knowledge/RetrievalConfigPanel.tsx",
                              "单文档命中上限")
     and web_code_contains("components/knowledge/RetrievalConfigPanel.tsx", "showMaxHits")),
    ("KB-CONTENT-27", "建库页与详情页都把 maxHitsPerDocument 提交到后端",
     lambda: web_code_contains("pages/KnowledgePage.tsx", "maxHitsPerDocument")
     and web_code_contains("pages/KnowledgeDetailPage.tsx", "maxHitsPerDocument")),
]

# 错误码登记断言：只查「码位已登记」，不查「有抛出点」——
# 抛出点在 file/ 与 common/，属越界项（计划 §0.10 的 X-1），本期不要求。
REGISTERED_ERROR_CODES = ["44011", "44012", "44013", "44014"]


def error_codes_registered():
    if not os.path.exists(ERROR_CODE_FILE):
        return False, "ErrorCode.java 不存在"
    s = read_text(ERROR_CODE_FILE)
    missing_codes = [c for c in REGISTERED_ERROR_CODES if c not in s]
    if missing_codes:
        return False, "未登记：" + ",".join(missing_codes)
    return True, "已登记 " + ",".join(REGISTERED_ERROR_CODES)


print("\n=== 知识库域契约断言 ===")
assert_failed = []
for code, desc, fn in KNOWLEDGE_ASSERTIONS + CODE_ASSERTIONS:
    try:
        result = fn()
        if isinstance(result, tuple):
            ok, detail = result
        else:
            ok, detail = bool(result), ""
    except Exception as e:  # 断言本身崩了也算失败，别让 CI 假绿
        ok, detail = False, f"判定异常：{e}"
    print(f"  [{'OK' if ok else 'FAIL'}] {code} {desc}" + (f"  ({detail})" if detail else ""))
    if not ok:
        assert_failed.append(code)

ok, detail = error_codes_registered()
print(f"  [{'OK' if ok else 'FAIL'}] KB-CONTENT-5 文件错误码 44011~44014 已登记（抛出点属越界项 X-1，本期不要求）  ({detail})")
if not ok:
    assert_failed.append("KB-CONTENT-5")

# ---------------- 退出码 ----------------
if new_missing:
    print(f"\n[FAIL] 新增 {len(new_missing)} 个「前端调用了、后端没实现」的缺口，未登记在基线里")
    sys.exit(1)
if assert_failed:
    print(f"\n[FAIL] 契约断言未通过：" + ",".join(assert_failed))
    sys.exit(1)
print("\n[OK] 无新增接口缺口，知识库域契约断言全部通过")
sys.exit(0)

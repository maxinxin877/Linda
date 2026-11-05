"""比对前端实际调用的接口与后端已实现的路由，找出「前端有、后端没有」的清单。"""
import io
import os
import re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# ---------------- 后端 ----------------
backend = set()
for root, _, files in os.walk(os.path.join(ROOT, "minicoze-server/src/main/java/com/minicoze/server")):
    for f in files:
        if not f.endswith("Controller.java"):
            continue
        s = io.open(os.path.join(root, f), encoding="utf-8").read()
        m = re.search(r'@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"', s)
        base = m.group(1) if m else ""
        for mm in re.finditer(r'@(Get|Post|Put|Delete|Patch)Mapping(?:\s*\(\s*(?:value\s*=\s*)?"([^"]*)"[^)]*\))?', s):
            meth = mm.group(1).upper()
            p = mm.group(2)
            if p is None:
                tail = s[mm.end():mm.end() + 500]
                pvs = re.findall(r'@PathVariable(?:\(\s*(?:name\s*=\s*)?"([^"]*)"\s*\))?\s*(\w+)\s*\)', tail)
                names = [a or b for a, b in pvs]
                rps = re.findall(r'@RequestParam[^)]*\s*(\w+)\s*\)', tail)
                names = [n for n in names if n not in rps]
                p = ("/" + "/".join("{" + n + "}" for n in names)) if names else ""
            full = (base + p).replace("//", "/")
            backend.add((meth, full))

# ---------------- 前端 ----------------
frontend = []
# 🔑 必须包含 patch：漏掉 PATCH 会让「前端调用了、后端没实现」这类缺口静默漏检
# （切片启停用的就是 PATCH，漏了就等于没做契约检查）
pat = re.compile(r'http\.(get|post|put|delete|patch)\s*(?:<[^>]*>)?\s*\(\s*([`\'"])(.*?)\2', re.S)
for root, _, files in os.walk(os.path.join(ROOT, "minicoze-web/src")):
    for f in files:
        if not f.endswith((".ts", ".tsx")):
            continue
        p = os.path.join(root, f)
        s = io.open(p, encoding="utf-8").read()
        for m in pat.finditer(s):
            meth = m.group(1).upper()
            path = m.group(3)
            # 🔑 剥离查询串：分页参数（?page=1&pageSize=100）属于后端的 @RequestParam，
            # 不是路径的一部分。不剥离会把「后端明明实现了」的接口误报成缺口。
            path = path.split("?")[0]
            norm = re.sub(r"\$\{[^}]+\}", "{X}", path)
            frontend.append((meth, norm, p.replace(os.sep, "/").replace(ROOT + "/", ""), path))


def match(meth, path):
    if (meth, path) in backend:
        return True
    for bm, bp in backend:
        if bm != meth:
            continue
        pp, ff = bp.split("/"), path.split("/")
        if len(pp) != len(ff):
            continue
        if all(a.startswith("{") or a == b for a, b in zip(pp, ff)):
            return True
    return False


print("=== 前端调用了、后端没有实现 ===")
missing = []
for meth, norm, f, orig in sorted(set(frontend)):
    if not match(meth, norm):
        missing.append((meth, orig, f))
        print(f"  {meth:6s} {orig:46s} <- {f}")
print(f"合计 {len(missing)} 个")

print("\n=== 后端已实现、前端未调用（仅参考） ===")
for meth, bp in sorted(backend):
    if "/mock-model-service" in bp or "/internal/" in bp:
        continue
    if not any(match(meth, fp) for fm, fp, _, _ in frontend):
        print(f"  {meth:6s} {bp}")

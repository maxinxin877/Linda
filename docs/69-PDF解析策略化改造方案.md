# PDF 解析策略化改造方案（v2 · 基于当前代码重分析）

> 整理时间：2026-11-21（决策更新）
> 代码基线：`74e3a9a`（`feat(knowledge): 库级重建入口、切分预览、库不可用状态语义收口`）
> 性质：**方案文档**，不改任何代码
> ⚠️ 本文取代 11-20 的初版方案：那一版基于旧代码（当时只有 `DocumentTextParser` 单一路径），
> 现在仓库里已经有 `knowledge/parser` 框架、`DocBlock` 块契约、结构感知切片和混合检索，结论需要重写。
>
> 决策状态（2026-11-21）：**已定 4 项**（见下一节「决策记录」），剩余待定项只有「首期做 Phase 0 还是 0+1」。
>
> 结论先行：**方案可行，但「统一输出 Markdown 再切分」这一步不做**。现有代码已经把解析产物统一成
> `ParsedDocument`（块序列 + 页码），这正是切片与溯源的基础；正确做法是在 **PDF 解析器内部**加一层
> 「复杂度策略」，输出仍是块序列。Markdown 渲染视图**本轮不做**（决策 D2）。
> 表格/版面采用 **Java 主导 + Python（pdfplumber）只做表格识别**（决策 D1）。

---

## 决策记录（2026-11-21）

| # | 决策项 | 结论 | 影响 |
|---|---|---|---|
| **D1** | Standard（表格/版面）的运行时 | **Java 主导 + Python 子服务（pdfplumber MIT）**：Java 负责探测、编排、清洗、切片；Python 只做「页面 → 表格结构」 | 新增内部端点、依赖与降级；Fast 档仍纯 Java，不受影响 |
| **D2** | Markdown 渲染视图 | **不做** | 少一个组件与一套渲染契约；切片链路保持「块 → 清洗 → 切片 → 向量化」 |
| **D3** | OCR / VLM | **只留接口 + 默认关闭**，Phase 2/3 暂不实现具体能力 | 扫描件仍返回 44018（文案提示可开启 OCR）；不产生额外成本与部署依赖 |
| **D4** | 切分输入 | **按项目的块（`DocBlock`）**，Markdown 不作为切分输入 | 表格原子性、标题链、页码溯源全部保留 |
| **D5** | 首期范围 | **Phase 0 + Phase 1**（骨架 + Fast + 表格） | 表格是本次最大收益点，OCR/VLM 仍推后 |
| **D6** | Python 端点归属 | **放进现有 `minicoze-ai`** | 复用现有 FastAPI/容器/内部 token；不单独起服务 |

> 原第 1 条曾同时勾选「纯 Java」与「pdfplumber」，两者互斥（pdfplumber 是 Python 库）。按 D1 的解释：
> **Fast/探测/切片是纯 Java；只有 Standard 档的表格识别走 Python**，这样既满足「主链路纯 Java」，
> 又拿到 pdfplumber 的表格质量。

---

## 一、先纠正三个前提（你的设想 vs 现有代码）

| 你的设想 | 现有实现 | 结论 |
|---|---|---|
| 用策略模式按 **PDF 复杂度** 路由 | 已有策略模式，但路由维度是 **文件类型**（`DocumentParser` + `ParserRegistry`，一个类型一个实现，冲突直接启动失败） | 你的想法是「**第二层**」路由：外层按格式，内层按 PDF 复杂度。不用推翻现有框架 |
| 统一输出 **Markdown** 供切分 | 统一产物是 **块序列** `ParsedDocument(DocBlock...)`：类型（标题/段落/表格/代码）+ 标题层级 + 页码 | **不要把切分输入改成 Markdown**：会丢掉块类型和页码，现有「表格/代码原子块」「标题链」「页码区间」全部失效 |
| 用户**上传后**自动判断类型 | 上传/登记不解析；解析在异步 `DocumentIndexJob` 里 | 判定应放在**索引 Job 内**（`DocumentIndexJob:109` 附近）。上传接口同步跑解析会把接口拖到秒级，还会与索引重复解析 |

补充：`register()` 阶段已经拉过一次文件（算 sha256 去重、校验魔数），所以「判定需要的字节」在 Job 里也有，不需要额外下载。

---

## 二、现状盘点（代码级）

### 2.1 解析层：已经是策略模式，但只按格式分

```java
// knowledge/parser/DocumentParser.java:10-27
public interface DocumentParser {
    boolean supports(String fileType);              // pdf / docx / md / txt / doc
    ParsedDocument parse(byte[] bytes, String fileType);
}
```

```java
// knowledge/parser/ParserRegistry.java:22-32（节选）
public ParserRegistry(List<DocumentParser> documentParsers) {
    for (DocumentParser parser : documentParsers) {
        for (String fileType : supportedTypes(parser)) {
            DocumentParser exists = parsers.putIfAbsent(fileType, parser);
            if (exists != null) {
                // 装配期就暴露歧义：同一类型多个实现直接启动失败
                throw new IllegalStateException("文件类型 " + fileType + " 有多个解析器：...");
            }
        }
    }
}
```

这套框架做对了三件事：**启动期校验歧义**、**统一接口**、**解析器可插拔**。你的「策略模式」只是要在这个
框架内再加一层，不需要另起炉灶。

### 2.2 PDF 解析器：一条路径（PDFBox，逐页文本）

```java
// knowledge/parser/PdfDocumentParser.java:35-68（节选）
try (PDDocument document = Loader.loadPDF(bytes)) {
    int pageCount = document.getNumberOfPages();
    PDFTextStripper stripper = new PDFTextStripper();
    stripper.setSortByPosition(true);      // 按坐标排序，缓解多栏交错（但不是版面分析）
    stripper.setLineSeparator("\n");
    stripper.setParagraphEnd("\n\n");

    for (int page = 1; page <= pageCount; page++) {
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        String pageText = stripper.getText(document);
        for (String segment : pageText.split("\n\\s*\n")) {
            blocks.add(DocBlock.paragraph(text, page));   // 页码天然落在块上
        }
    }
    if (blocks.isEmpty() && pageCount > 0) {
        throw new BusinessException(ErrorCode.DOCUMENT_NO_TEXT_LAYER, "PDF 无文本层（可能是扫描件）...");
    }
}
```

要点：

- **逐页抽取**，所以 `DocBlock.page` 可用 → 检索命中能回答「第几页」；
- `setSortByPosition(true)` 只解决字符坐标排序，**不是栏检测/表格识别**；
- 扫描件报 **44018**（`DOCUMENT_NO_TEXT_LAYER`），不是静默空结果 —— 这个语义要保留；
- 加载失败报 **44017**（`DOCUMENT_PARSE_FAILED`）。

### 2.3 清洗与切片：已经吃「块」，不吃格式

```java
// knowledge/parser/DocumentCleaner.java:48-63（节选）
public List<DocBlock> clean(List<DocBlock> blocks, ParseConfig config) {
    if (config == null) return blocks;                 // 全关 = 与上线前一致
    if (config.removePageNumbers())     result = removePageNumbers(result);
    if (config.removeDuplicateBlocks()) result = removeDuplicateBlocks(result);
    if (config.removeHeaderFooter())    result = removeHeaderFooter(result);
    return result;                                     // 只删块，不改类型与页码
}
```

```java
// knowledge/chunk/DocumentChunker.java:104-130（节选）
for (DocBlock block : document.blocks()) {
    if (block.isHeading()) { flush(...); titles.put(level, block.text()); chain = renderChain(...); continue; }
    if (block.isAtomic())  { flush(...); emitAtomic(...); continue; }   // 表格/代码不跨块切断
    appendParagraph(...);                                              // 按句/词边界累积
}
```

这两层是本次改造**必须保住**的能力：清洗规则可开关、原子块不被切断、标题链进 chunk、`pageStart/pageEnd` 落库。

### 2.4 配置快照与已有配套（改造要接进这套语义）

| 已有能力 | 位置 | 与本次改造的关系 |
|---|---|---|
| 库级 `parse_config` / `chunk_config`（JSONB，文档登记时快照） | `V2.1.1`、`V2.1.2`；`ParseConfig.fromMap` | PDF 策略配置建议**放同一份快照**，保证「库改配置不影响已入库文档，reparse 才生效」 |
| 结构感知切片 + 默认字符窗 | `ChunkConfig.STRATEGY_DEFAULT` 分支 | 改造后 PDF 产出的块仍走结构档，default 档行为不变 |
| 切分预览接口 | `ChunkPreviewServiceImpl:87-105`（同一 `ParserRegistry` + `Cleaner` + `Chunker`） | **预览必须与实际索引同一策略**，否则用户看到的切片和最终入库不一致 |
| 库级重建 / batch-reparse | `DocumentController`（`batch-reparse`、库级重建） | 策略升级后的迁移手段：重建时重新 detect，并记录新策略 |
| 混合检索（词法 + 向量，`hybrid_alpha`） | `V2.1.2` | 与解析无直接冲突；解析质量直接影响两路召回 |

---

## 三、纠偏后的目标架构

```
上传/登记（不解析）
   │
   ▼  异步 DocumentIndexJob
ParserRegistry.parse(fileType)                 ← 第一层（已有）：按格式选解析器
   │
   └─ PdfDocumentParser（改为「编排器」）
        ├─ ① Fast 探测（PDFBox 抽一次 + 资源统计，几乎零成本）
        │      → PdfProfile{pages, charsPerPage, imageCoverage, garbledRatio, encrypted}
        ├─ ② PdfStrategyRouter 选策略（fast / standard / ocr / precise）
        ├─ ③ 策略执行 → List<DocBlock>（带 page）
        ├─ ④ QualityGate 不达标 → 升级下一策略（最多 2 次）
        └─ ⑤ 输出 ParsedDocument（现有契约不变）
   │
   ▼
DocumentCleaner（按 parse_config 剔除页眉页脚/页码/重复块）
   │
   ▼
DocumentChunker（结构感知；表格/代码原子；标题链；页码区间）
   │
   ▼
向量化（embed_content 优先）→ chunk_vector
```

**关键边界**：四策略只在 `PdfDocumentParser` 内部；对外仍是 `ParsedDocument`。
这样：`ParserRegistry`、`DocumentChunker`、`ChunkPreviewServiceImpl`、`DocumentIndexJob` 的契约都不用动。

---

## 四、我会改哪些地方（文件级清单）

### 4.1 新增（实际落地在 `knowledge/parser/pdf/`）

| 新文件 | 职责 |
|---|---|
| `PdfStrategyKind` | 枚举：`FAST / STANDARD / OCR / PRECISE` |
| `PdfProbe` | 探测结果：`pages / blocks / charsPerPage / imageCoverage / garbledRatio`，`textless()` 便于判扫描件 |
| `PdfParserStrategy` | 策略接口：`kind() / supports(PdfProbe) / parse(PdfProbe)` |
| `PdfStrategyResult` | 单策略产出：`kind / blocks / warnings` |
| `PdfTypeDetector` | 一次 PDFBox 遍历产出 `PdfProbe`（逐页文本 + 图片 XObject 页占比 + 乱码率），**不渲染页面** |
| `PdfQualityGate` | 质量门：每页字符数、乱码率、图片覆盖率 → 只产出 warnings，不阻断 |
| `PdfParseService` | 编排：探测 →（页数上限）→ 路由 → 执行 → 质量门 → 降级 → `ParsedDocument` |
| `FastPdfStrategy` | 直接复用探测出的块（零额外成本），是兜底策略 |
| `StandardPdfStrategy` | 表格：候选页判定 → 调 pdfplumber 子服务 → 追加 `TABLE` 块；失败由编排层降级 |
| `PdfParseProperties` | 配置：`enabled-strategies`、`max-pages`、`strategy-timeout-ms`、检测阈值、`table-service`、`ocr/vlm` 开关 |
| `PdfTableClient` / `HttpPdfTableClient` | 表格识别客户端：接口 + HTTP 实现（`X-Service-Token`、超时、响应解析） |
| `app/parsing/`（Python） | `pdf_tables.py`（pdfplumber 抽表）+ `router.py`（`POST /internal/parse/pdf-tables`）+ 令牌校验 |

> OCR / VLM 本轮**没有建策略类**（决策 D3）：只保留枚举值与配置开关，等 Phase 2/3 再实现，
> 避免出现「注册了但永远不可用」的死代码。路由代码已经按 `enabled + supports` 判断，
> 将来加实现时只需新增一个 `@Component`，不用改编排。

### 4.2 修改（实际落地）

| 文件 | 改动 |
|---|---|
| `knowledge/parser/PdfDocumentParser.java` | 变成薄壳：构造注入 `PdfParseService`，`parse()` 直接委托；`supports("pdf")` 不变 |
| `knowledge/parser/ParsedDocument.java` | 增加 `strategy / parseMs / warnings` 三个组件；保留 3 参兼容构造，`withBlocks` 保留新字段（清洗不丢可观测信息） |
| `knowledge/service/impl/DocumentIndexJob.java` | `updateParsedStats` 同时写 `parse_strategy / parse_ms / parse_warnings`（警告一行一条、限长 2000） |
| `knowledge/entity/KnowledgeDocumentEntity.java` | 增加三个字段与手写 getter/setter（MyBatis-Plus 下划线自动映射） |
| `knowledge/vo/IndexStatusVO.java` + `DocumentServiceImpl.toIndexStatus` | 暴露 `parseStrategy / parseMs / parseWarnings` |
| `application.yml` | `minicoze.knowledge.pdf.*`：缺省 `enabled-strategies=fast,standard`，OCR/VLM 关闭 |
| `minicoze-ai/app/main.py` | 注册 `parsing_router`（`/internal/parse/pdf-tables`） |
| `minicoze-ai/requirements.txt` | 新增 `pdfplumber==0.11.4`（MIT） |

> **不需要改**：
> - `ChunkPreviewServiceImpl`：它走 `ParserRegistry`，自动复用同一 `PdfParseService`，天然与索引一致；
> - `ParseConfig`：策略选择走全局配置（`minicoze.knowledge.pdf.enabled-strategies`），暂不放进库级 JSONB；
>   将来要做「按库选档」时再加键（JSONB 无需迁移）；
> - `ErrorCode`：复用 44017/44018，不新增 44019；
> - `DocumentTextParser`（文件预览用）：保持独立，预览不需要重策略。

### 4.3 数据库（建议 `V2.1.4__kb_parse_strategy.sql`）

```sql
ALTER TABLE knowledge_document
    ADD COLUMN IF NOT EXISTS parse_strategy VARCHAR(16),   -- FAST/STANDARD/OCR/PRECISE
    ADD COLUMN IF NOT EXISTS parse_ms        INT,
    ADD COLUMN IF NOT EXISTS parse_warnings  TEXT;         -- 回退链路、质量提示（脱敏）
```

- 版本号：本模块当前已用 `V2.1.1/2/3`，顺延 `V2.1.4` 最一致；不要动 `V1.1.x` 已执行脚本。
- `parse_config` 是 JSONB，PDF 策略偏好（auto/固定某档、页数上限）**直接加键即可，不用迁移**；
  真正「用了哪档」是运行结果，才需要独立列（便于查询/统计）。
- 页码链路**已经通了**：`ChunkResult` 带 `pageStart/pageEnd`，`V2.1.1` 已给 `knowledge_chunk` 加 `page_start/page_end`，
  实体也已映射。本次改造只需保证新策略产出的块仍带 `page`，页码能力自动继承，不需要额外迁移。

### 4.4 配置（建议）

```yaml
minicoze:
  knowledge:
    pdf:
      max-pages: 500                  # 超限直接 FAILED，避免页数炸弹
      strategy-timeout-ms: 120000     # 单策略超时，别顶到 index-timeout 30min
      enabled-strategies: [fast, standard]   # Phase 0 只开 fast；Phase 1 加 standard
      detect:
        text-chars-per-page: 300      # >= 判为有文本层
        scan-chars-per-page: 50       # < 判为扫描件
        garbled-ratio-max: 0.02
        image-coverage-scan: 0.5
      # D1：表格识别走 Python 子服务（pdfplumber）；Fast 档不调用
      table-service:
        enabled: true
        base-url: ${TABLE_SERVICE_URL:http://localhost:8000}
        path: /internal/parse/pdf-tables
        connect-timeout-ms: 3000
        read-timeout-ms: 60000
        max-pages-per-call: 30        # 单次最多送多少页
      # D3：OCR / VLM 本轮不实现，只保留接口与开关
      ocr:
        enabled: false
      vlm:
        enabled: false
        model-config-id: null
        max-pages-per-doc: 20
```

### 4.5 前端（可选，不阻塞）

- 文档详情/列表展示「解析方式」徽标（Fast/Standard/OCR/Precise）与 warnings；
- 扫描件失败时的提示从「解析结果为空」改为「疑似扫描件，OCR 未开启」；
- 修复后仍可 `reparse` 或库级重建。

### 4.6 测试

| 类型 | 用例 |
|---|---|
| 回归（最重要） | `enabled-strategies=[fast]` 时，同一 PDF 的块序列与改造前**完全一致**（黄金对比 `PdfDocumentParserTest`） |
| 检测 | 表驱动：纯文本 / 扫描件 / 多栏 / 加密 / 0 页 / 超页数 |
| 质量门 | 空文本触发升级；乱码率高触发升级；预算耗尽保留当前结果 + warning |
| 失败语义 | 无文本层且 OCR 关闭 → 仍是 44018；解析异常 → 44017 |
| 一致性 | `chunk-preview` 与索引使用同一策略（同一 PDF 两边块数一致） |
| 安全 | 超大页数、畸形 PDF、zip bomb；策略超时能中断 |

### 4.7 Python 解析子服务（D1 落地细节）

**职责边界**：只接受「若干页的 PDF 字节 + 页码范围」，返回「表格结构」；不读 OSS、不写库、不做切片。

```jsonc
// POST /internal/parse/pdf-tables   （带 X-Service-Token）
// request
{ "pdfBase64": "...", "pages": [3, 4, 5] }
// response
{
  "tables": [
    { "page": 3, "rows": [["列1", "列2"], ["a", "b"]] }
  ],
  "warnings": ["page 5: 无表格线，按文本行返回"]
}
```

| 项 | 约定 |
|---|---|
| 鉴权 | `X-Service-Token`（与现有内部通道同源）；不走 JWT |
| 大小/页数 | 单次 ≤ 30 页、≤ 20MB；超限 Java 侧直接跳过（不调用） |
| 超时 | 连接 3s、读取 60s；超时/非 2xx → **降级为 PDFBox 文本 + warning**，不失败整篇 |
| 失败降级 | Python 不可用 ≠ 文档失败；Standard 档降级为 Fast 结果 |
| 依赖 | `minicoze-ai/requirements.txt` 加 `pdfplumber`（MIT），镜像会变大 |
| 数据安全 | Java 传字节（base64），不传 OSS 凭据；Python 不落盘、不打日志正文 |

Java 侧新增：`client/PdfTableClient`（RestClient + 重试一次 + 熔断/超时）；Python 侧新增：
`app/parsing/router.py`、`app/parsing/pdf_tables.py`。

> 为什么不让 Python 直接读 OSS：会把 OSS 凭据扩散到 Python 进程，且绕过了 Java 侧的归属/大小校验。

---

## 五、判定与回退（建议初版）

```
1) Fast 抽取一次（现成 PDFBox 路径）：text、pages、图像页数、替换字符数
2) profile = {
     pages,
     charsPerPage = 文本字符 / pages,
     imageCoverage = 含图像页 / pages,      // PDResources XObject 统计
     garbledRatio = (U+FFFD + 不可打印) / 总字符
   }
3) 路由：
   charsPerPage >= 300 且 garbledRatio < 0.02 → FAST
   (50, 300)                                  → STANDARD（未启用则 FAST + warning）
   < 50 且 imageCoverage >= 0.5               → OCR（未启用 → 保留 44018，文案提示可开 OCR）
   显式指定（库 parse_config）或已启用且预算允许 → PRECISE
4) 质量门（每次策略产出后）：
   有效字符/页 < 下限 → 升级
   garbledRatio 超限   → 升级
   升级次数 <= 2（防策略震荡）
5) 记录：最终 strategy、回退链、每策略耗时、warnings → 落库 + 日志
```

注意：**检测只用于路由，不作为永久结论**。`reparse` / 库级重建时必须重新检测。

---

## 六、Markdown：确认不做（决策 D2）

本轮**不产出整篇 Markdown**，也不新增 `DocBlockRenderer`。理由：

1. 切片内容是「标题链 + 正文 + 表格行」，本来就带 Markdown 片段（`renderChain` 输出 `#`，表格块 text 是 `| a | b |`），
   整篇 md 只是给「预览/导出」用的额外产物；
2. 切分必须吃块（类型/层级/页码），Markdown 再解析回来会丢这些信息；
3. 少一个组件、少一套渲染契约（页码锚点、表格转义、HTML 禁用规则），Phase 0/1 不必背这个包袱。

**将来需要时再加**：`DocBlockRenderer`（块 → md）只服务预览/导出/评测，不改切片链路；
届时再定页码锚点（`<!-- page: N -->`）与表格转义规则。

---

## 七、分阶段落地

| 阶段 | 内容 | 新依赖 | 风险 |
|---|---|---|---|
| **Phase 0**（1–2 天） | 策略接口 + 检测器 + Fast（搬现有逻辑）+ 质量门骨架 + DB 字段 + `parse_config` 键 + 日志/预览一致性 + 回归黄金测试 | 无 | 低；**行为必须零变化** |
| **Phase 1**（3–5 天） | Standard：Java 判定「表格候选页」→ 调 pdfplumber 子服务 → 产出 `TABLE` 块；失败降级为文本 | pdfplumber（MIT）+ Python 端点 | 中；表格识别质量、跨语言超时 |
| Phase 2（暂不做） | OCR：扫描件。**本轮只写 `OcrPdfStrategy` stub + 开关** | 无（将来：Tesseract 或云 OCR） | — |
| Phase 3（暂不做） | Precise：VLM 按页采样。**本轮只写 `PrecisePdfStrategy` stub + 开关** | 无（将来：vision 模型） | — |

Phase 0 就能解决两个现存短板：**扫描件失败原因不可解释**（现在统一 44018）与**解析质量不可观测**（没有 strategy/耗时/警告）。

### 7.1 附：本地 Tesseract 是什么（供 Phase 2 决策参考）

Tesseract 是一个**开源的 OCR 引擎**（Apache-2.0，最早由 HP 开发、后来由 Google 维护）。它在本机是一个
可执行程序（Windows 上是 `tesseract.exe`），配上语言包（中文简体 `chi_sim`、英文 `eng`）后，可以：

```
页面图片 → 版面分析（找出文字块/行）→ 字符识别 → 输出文本（可选带坐标）
```

和「云 OCR / VLM」的区别：

| 维度 | 本地 Tesseract | 云 OCR（阿里/腾讯/百度） | VLM（视觉大模型） |
|---|---|---|---|
| 费用 | 免费 | 按页计费 | 按 token 计费 |
| 数据 | 不出内网 | 上传到厂商 | 上传到模型服务商 |
| 准确率 | 印刷体尚可，表格/手写/复杂版式差 | 高（尤其票据/表格） | 最高（能理解版面与语义） |
| 速度 | 慢，CPU 单页 0.5–3s | 快（网络往返） | 慢（数秒/页） |
| 额外部署 | 装程序 + 语言包 | 配 Key/Secret + 出网 | 登记 vision 模型 |
| 能否重建表格结构 | 不能（只出文本行，要自己按坐标拼） | 部分支持（返回表格坐标） | 可以（但要自己约束输出） |

所以在项目里落地 OCR 的真实工作量不是「装个 tesseract」：还要 ① PDFBox 把页面渲染成图片（控 DPI/内存）；
② Java 调 Tesseract（Tess4J 或子进程）；③ 表格结构重建；④ 页数/并发/超时限制。这也是本轮把它推后的原因。

---

## 八、风险与对策

| 风险 | 对策 |
|---|---|
| 许可：PyMuPDF/iText 是 AGPL | 保留 PDFBox（Apache-2.0）；Python 侧只用 pdfplumber（MIT）；AGPL 组件不进链路 |
| 表格识别不可靠 | 置信度低时**保留原文本块**，不强行输出错误表格；`TABLE` 块加 warning |
| Python 子服务不可用 | 超时/非 2xx → 降级为 PDFBox 文本 + warning；**不能让整篇入库失败** |
| 成本/超时（OCR/VLM） | 本轮不实现；将来默认关闭 + 页数上限 + 采样 + 单策略超时 |
| 预览与索引不一致 | 两者共用 `PdfParseService`，同一份 `parse_config` 快照 |
| 配置快照语义被破坏 | 策略偏好放 `parse_config`；库改配置不影响已入库文档，`reparse` 才生效 |
| 回归风险 | Phase 0 用黄金测试锁定 fast-only 输出；`enabled-strategies` 缺省 `[fast]` |
| 安全（恶意 PDF） | 页数/体积上限、独立线程池、策略超时、失败即 FAILED 不无限重试 |

---

## 九、决策状态：全部确认，无待定

| # | 决策 | 结论 |
|---|---|---|
| D1 | Standard 运行时 | Java 主导 + `minicoze-ai` 的 pdfplumber 子服务只做表格 |
| D2 | Markdown 渲染视图 | 不做 |
| D3 | OCR / VLM | 只留接口 + 默认关闭（Phase 2/3 推后） |
| D4 | 切分输入 | 按 `DocBlock` 块 |
| D5 | 首期范围 | **Phase 0 + Phase 1** |
| D6 | Python 端点 | 放进现有 `minicoze-ai` |

实施顺序：Phase 0（骨架/Fast/检测/质量门/字段/日志/黄金回归）→ Phase 1（Standard + pdfplumber 端点 + 降级 + 表格验收）。

---

## 十、实施进度

### Phase 0：已完成（2026-11-21）

| 项 | 结果 |
|---|---|
| 策略骨架 | `knowledge/parser/pdf/`：`PdfStrategyKind / PdfProbe / PdfParserStrategy / PdfStrategyResult / PdfTypeDetector / PdfQualityGate / PdfParseService / FastPdfStrategy / StandardPdfStrategy(骨架) / PdfParseProperties` |
| 对外契约 | `PdfDocumentParser` 变成薄壳委托；`ParsedDocument` 增加 `strategy/parseMs/warnings`（保留 3 参兼容构造） |
| 落库 | 迁移 `V2.1.4__kb_parse_strategy.sql` 已应用到本地库（`parse_strategy/parse_ms/parse_warnings` 三列均存在，可空） |
| 接口 | `index-status` 返回 `parseStrategy/parseMs/parseWarnings` |
| 配置 | `application.yml` 增加 `minicoze.knowledge.pdf.*`，缺省 `enabled-strategies=fast` |
| 回归 | 定向测试 **60 run / 0 fail**（`PdfDocumentParserTest` 9、`ParserRegistryTest` 5、`DocumentChunkerTest` 19、`DocumentCleanerTest` 8、`ChunkPreviewServiceImplTest` 10、`DocumentIndexJobTest` 9） |
| 全量 | **1078 run / 0 failures / 69 errors / 29 skipped**；69 个 error 全部是 `knowledge.acceptance.*` 的 `Could not find a valid Docker environment`（与本次改动无关） |
| 启动验证 | 本地起 jar（18080）：5 个待应用迁移（含 2.1.1–2.1.4）全部成功，`Started MinicozeServerApplication`，`PdfParseProperties` 绑定无报错 |

### Phase 1：已完成（2026-11-21）

| 项 | 结果 |
|---|---|
| Java 客户端 | `PdfTableClient` + `HttpPdfTableClient`（套接字超时 3s/60s、`X-Service-Token`、JSON 契约解析） |
| 策略实现 | `StandardPdfStrategy`：候选页启发式（≥3 行带多空格/制表符/竖线）→ 调子服务 → 表格转 GFM `TABLE` 块（按页追加）→ **同页重复表格行去重**（整块都是表格行才删，混有正文保留）→ 失败/无表格保留原块 + warning |
| Python 端点 | `POST /internal/parse/pdf-tables`（`minicoze-ai/app/parsing/`）：`pdfplumber` 抽表、页数/大小上限、令牌校验（未配置令牌时本地放行） |
| 依赖 | `requirements.txt` 加 `pdfplumber==0.11.4`（MIT） |
| 默认行为 | `enabled-strategies=fast,standard`；子服务不可用时自动降级 FAST 并写 warning（不影响入库） |
| Java 测试 | `PdfParseServiceTest` 4 + `StandardPdfStrategyTest` 7，**全部通过**（覆盖：路由、未启用不路由、失败降级、页数上限、候选页、表格合并/转义、无表格保留原文、单次页数上限、不可用不路由、**重复行去重、混排块保留**） |
| Python 冒烟 | 临时装 `pdfplumber 0.11.4` + 手工构造 2×2 表格 PDF：`extract_tables` 返回 `[{'page': 1, 'rows': [['Name','Amount'],['Alpha','10']]}]`；越界页返回 warning |
| 真实 HTTP 端到端 | 启动 `minicoze-ai`（PDFplumber 已装）后：① Python 端点带正确 token → 200 且表格正确、错 token → 401；② Java `HttpPdfTableClient` 经真实 HTTP 拿到同一张表（opt-in 测试 `HttpPdfTableClientE2ETest`，`PARSE_HTTP_E2E=true` 时运行） |
| 全量 | **1087+ run / 0 failures / 69 errors / 29 skipped**（69 个 error 仍是 Docker 未启动导致） |

---

## 十一、验收清单

### Phase 0（已完成，见上节证据）

- [x] `enabled-strategies=[fast]` 时，纯文本 PDF 的块序列与改造前一致（黄金测试通过）
- [x] 扫描件仍是 `44018`，但文案写明「疑似扫描件，OCR 未启用」
- [x] 新增 `parse_strategy / parse_ms / parse_warnings` 落库，`index-status` 可读
- [x] `chunk-preview` 与索引共用 `ParserRegistry` → 同一解析策略
- [x] 超过 `max-pages` → `44017` + 明确 reason（有单测）
- [x] 现有 `PdfDocumentParserTest`、`ParserRegistryTest`、`DocumentChunkerTest` 全绿
- [x] `parse_config` 未新增键（存量文档）时行为与上线前一致

### Phase 1（表格，已完成）

- [x] 有线框表格的样本：识别为 `TABLE` 块，行列数正确（Java 单测 + Python 冒烟）
- [x] 无线框/跨页表格：识别失败/无表格时**保留原文 + warning**，不输出错位表格
- [x] Python 子服务停机/超时：文档仍能入库（降级 FAST + warning，有单测）
- [x] 单次调用页数上限生效（>30 页只送前 30 页，有单测）
- [x] 表格识别不改变非表格页的块序列（合并逻辑按页追加，有单测）
- [x] 真实 HTTP 端到端（启动 `minicoze-ai` + pdfplumber：Python 端点 200/401 正确；Java `HttpPdfTableClient` 拿到同一张表）
- [x] 同页表格行去重（整块重复才删，混有正文的块保留；有单测）

---

## 附录：Phase 3（OCR / VLM）需要准备什么

> 现状：`PdfStrategyKind` 里已有 `OCR` / `PRECISE` 两个枚举值，配置里有 `minicoze.knowledge.pdf.ocr.enabled` / `vlm.enabled`，
> 但**没有对应策略实现**——即使打开开关也不会被路由（`supports()` 不存在）。要真正启用，按下面清单推进。

### A. 已确认（2026-11-21）

| 决策项 | 结论 |
|---|---|
| OCR 通道 | **阿里云 OCR** |
| VLM 定位 | **只兜底**：只对「OCR 后仍低质量 / 前序策略解决不了」的页面使用 |
| 开启方式 | **知识库级许可（形态 B）**：默认关闭，创建者在库设置里勾选「允许云端增强」 |
| 路由粒度 | **页级补扫**：文本页走 Fast；无文本/低质量页才送 OCR；OCR 仍失败的页再送 VLM |

> 因此「上传后自动判断」由系统完成，创建者**不选手策略**；他只在建库/设置里决定
> 「这个库允不允许花钱做云端增强」。开关是费用与数据外发的治理闸门，不是策略选择器。

### A2. 实现拆解（待开工）

| 阶段 | 内容 | 依赖 |
|---|---|---|
| **3A 许可与页级路由骨架** | `ParseConfig` 增加 `cloudEnhance`（随库配置快照进文档）；`ParserRegistry.parse` 增加带 `ParseConfig` 的重载；`PdfParseService` 按页规划（有文本→Fast/Standard、无文本→OCR、低质量→VLM），OCR/VLM 客户端接口 + 不可用时降级 | 无外部依赖，可先做 |
| **3B 阿里云 OCR** | `AliyunOcrClient`（签名/重试/限流）+ 页渲染（PDFBox `PDFRenderer`，150–200 DPI）；`OcrPdfStrategy` 按页补扫；页数/超时上限 | 需要：阿里云 **AccessKey/Secret**、region、确认用哪个 OCR 接口（通用文字识别 `RecognizeGeneral` 还是文档智能） |
| **3C VLM 兜底** | `PrecisePdfStrategy`：对 OCR 失败页渲染成图 → 多模态请求（凭据走模型管理 `vision` 模型）→ 结果解析回块；按页采样与预算上限 | 需要：一个已登记的 `vision` 模型配置 id |
| **3D 前端** | 知识库设置里的两个「云端识别 / 视觉模型兜底」开关；能力探测接口；文档详情展示策略/警告 | 3A 后端字段就绪 |

**3A 已落地（2026-11-21）**：`ParseConfig` 增加 `cloudOcr` / `cloudVlm`（`cloudVlm` 依赖 `cloudOcr`，只存 VLM=true 时读回视为关）；
`ParseConfigDTO` / `ParseConfigVO` 同步；`ParserRegistry.parse(bytes, fileType, config)` 增加三参重载；
`DocumentIndexJob` / `ChunkPreviewServiceImpl` 在 **parse 之前**取快照并传入（保证预览与索引同一口径）；
`PdfParseService` 新增页级补扫：无文本/文本过稀的页交给 `CloudOcrClient`（可选 Bean），OCR 后仍低质量的页交 `CloudVlmClient`；
失败只记 warning、不改变整篇结果；实际使用后 strategy 记为 `OCR` / `PRECISE`。
定向测试 **86 run / 0 fail**（含云端开关读写、VLM 依赖 OCR、OCR 补扫/关闭/失败降级/只开 VLM 跳过）。
**待做**：3C VLM 客户端（KB 级选模型，凭据走模型管理）；3D 前端两个开关。

**3B 已落地（2026-11-21）**：`com.aliyun:ocr_api20210707:3.1.3`（官方 Java SDK）+ `AliyunOcrClient`
（PDFBox 逐页渲染 200 DPI → `RecognizeGeneral`，单页失败不中断、全部失败抛真实原因、
调用间隔 200ms 限流、Key 不进日志）；配置键 `minicoze.knowledge.pdf.ocr.*`（AK/SK/endpoint/region/dpi/超时/间隔）。
单测：可用性、空页短路、真实单页冒烟（opt-in `ALIYUN_OCR_SMOKE=true`）。
**当前阻塞**：无。2026-11-21 用户开通阿里云「文字识别 OCR」后，真实单页冒烟**通过**（识别出渲染页文字）。
**3C 已落地（后端 + 前端，2026-11-21）**：
`ParseConfig.vlmModelConfigId`（库级选择，空 = 不启用 VLM、不回落全局默认）；
`ModelVlmClient`：`ModelGatewayService.credentials(id)` 取凭据 → 页面渲染 200 DPI → OpenAI（`image_url`）/
Anthropic（`image` block）两种协议 → 取 Markdown；校验 `modelType=vision`，Key 不进日志；
全局开关 `minicoze.knowledge.pdf.ocr.enabled` / `vlm.enabled` 默认 true（能力就绪），是否真正调用由**库级开关**决定；
前端 `ParseConfigForm` 增加「云端识别」「视觉模型兜底」两个勾选 + 视觉模型下拉（来自 `/models?modelType=vision&onlyAvailable=true`），
关掉识别会强制关掉兜底；`KbTemplates` 五个模板同步新字段。
**待做**：无（真实 VLM 冒烟已通过：`modelId=2124029069867732994`，上游返回 15 字符文本）。
**保存校验已加**：`ModelCatalogClient.requireVisionModel(id)`（vision + active，40401/44007/40000），
建库与「更新解析配置」都会先校验；顺带修了 `updateParseConfig` 的 clear 判断（此前只传云端字段会被当成“清空”）。
**验证**：后端定向 63 run / 0 fail / 1 skip（真实 OCR 冒烟单独跑过）；前端 `tsc --noEmit` 通过。

### A3. 待你提供/确认（否则 3B/3C 只能写接口不能联调）

> **2026-11-21 补充决策**：VLM 模型 **只认知识库级选择**（`parse_config.vlmModelConfigId`），
> 不设全局默认；开启「视觉模型兜底」时必须选一条可用 vision 模型，没选就不启用 VLM（记 warning）。
> OCR 与 OSS 可复用同一把 AccessKey，前提是该 RAM 身份挂了 OCR 权限（`AliyunOCRFullAccess`）。

1. 阿里云 OCR 的 **AccessKey / Secret**（建议放 `.env.local` 与部署环境变量，不进库）；
2. **region / endpoint**（默认 `ocr-api.cn-hangzhou.aliyuncs.com`？）；
3. 用哪个接口：**通用文字识别（按图）** 还是 **文档智能（直接吃 PDF）**？前者要我们逐页渲染，后者按文档计费；
4. VLM 用哪个 **模型配置 id**（模型管理里类型为 `vision` 的那条）。

### A4. 先定产品策略（原始选项，已按上表定版，保留供追溯）

| 问题 | 选项 | 影响 |
|---|---|---|
| OCR 用本地还是云 | 本地 Tesseract / 云 OCR（阿里、腾讯、百度） | 本地免费但慢、要装环境；云按页计费、数据出内网 |
| VLM 用不用 | 不用 / 只对超复杂文档按页采样 | 按 token 计费，500 页不可全量 |
| 谁能开启 | 运维全局开关 / 知识库创建者按库选 / 两者都要 | 决定了要不要做前端「解析设置」与能力探测接口 |
| 预算上限 | 每文档页数、每库每日页数、总费用告警 | 没有上限就等于给外部服务开无限账单 |

### B. 后端实现（Java）

1. **页面渲染**：`PDFBox PDFRenderer` 逐页转 PNG（建议 150–200 DPI），单页尺寸/内存上限；**逐页渲染**，不要一次把 500 页放进堆。
2. **OCR 策略**：`OcrPdfStrategy implements PdfParserStrategy`
   - 本地：Tess4J（JNA 封装 Tesseract）或 `ProcessBuilder` 调 `tesseract.exe`；语言包 `chi_sim+eng`；
   - 云：HTTP 客户端 + AccessKey 签名 + 重试/限流；
   - 输出转 `DocBlock.paragraph(text, page)`，置信度低时加 warning。
3. **VLM 策略**：`PrecisePdfStrategy`
   - 按页渲染图片 → 多模态请求（OpenAI `image_url` / Anthropic `image` block，两种协议不同）；
   - 模型凭据复用 **模型管理**：`ModelGatewayService.credentials(visionModelConfigId)` 拿 baseUrl/apiKey/modelName/protocol（key 不落日志）；
   - 提示词约束输出为「Markdown 文本」→ 解析回块（标题/表格/段落），解析失败则整页降级为 OCR/Fast；
   - 页数采样（如只送表格页/复杂版式页）、单页 token 上限、超时与重试。
4. **能力探测**：新增只读接口（如 `GET /api/knowledge-bases/parse-capabilities`）返回 `{ocr:false, vlm:false, standard:true}`，前端据此置灰档位。
5. **预算与熔断**：每文档页数上限、单策略超时（已有配置）、连续失败熔断（避免每个文档都白等）。
6. **失败语义**：OCR/VLM 都失败 → 降级 Fast + warning（与 Standard 一致），不新增错误码；完全无文本且 OCR 未开 → 仍 44018。
7. **可观测**：`parse_strategy=OCR/PRECISE`、`parse_ms`、`parse_warnings` 已就绪；可再加 `parse_pages_used` 统计成本。

### C. Python 侧（可选）

如果 OCR 想用 **PaddleOCR**（中文效果好）而不是 Tesseract：在 `minicoze-ai` 新增 `/internal/parse/pdf-ocr`，依赖 PaddleOCR + onnxruntime（体积大、CPU 慢，GPU 更快）；与表格端点同构（字节 + 页号 → 文本/坐标）。Java 侧只多一个 client。

### D. 部署与凭据

| 项 | 需要准备 |
|---|---|
| Tesseract（本地） | 安装包 + 语言包（约 100MB）、PATH 配置、并发上限（吃 CPU） |
| 云 OCR | AccessKey/Secret（建议与 OSS 一样放环境变量/密钥管理）、开通服务、配额与计费、**出网/代理**（本机有代理，OCR 域名要能直连或走代理） |
| VLM | 模型管理里登记 `vision` 模型（已支持），确认协议（openai/anthropic）与图片入参格式、baseUrl、Key |
| 镜像 | 若走 Python OCR，ai-service 镜像体积显著增大；本地 Tesseract 则要改 Java 运行环境 |

### E. 前端（若允许用户选档位）

- 知识库「解析设置」增加档位选择（自动 / 快速 / 标准 / OCR / 精细），不可用档位置灰并给出原因；
- 文档详情展示解析方式、耗时、警告（接口字段已就绪）；
- 扫描件失败提示「可开启 OCR 后重建」，并链到重建入口（已有库级重建接口）。

### F. 验收与测试（Phase 3）

- 扫描件（纯图片 PDF）：开启 OCR 后 `parse_strategy=OCR`，切出内容且页码正确；关闭时仍 `44018`；
- 模糊/倾斜/表格扫描件：识别质量下降时有 warning，不静默丢内容；
- VLM：超页数按上限采样；单页超时降级；模型不可用不影响整篇入库；
- 成本：单文档页数上限生效；连续失败触发熔断；
- 安全：渲染图片不落盘；不把 API Key 写进日志/警告；
- 回归：不开 OCR/VLM 时，Fast/Standard 输出与 Phase 1 完全一致。

### G. 建议顺序与工作量（粗估）

1. 页面渲染 + 本地 Tesseract：**2–3 天**（含语言包/部署文档）；
2. 云 OCR 客户端：**1–2 天**（签名/重试/配额）；
3. VLM 多模态调用 + 结果解析：**3–5 天**（协议差异、结构化输出不稳定，需要重试与降级）；
4. 前端档位 + 能力探测：**1–2 天**；
5. 测试与验收：**2 天**。

> 起步建议：先只做「本地 Tesseract + OCR 档」，VLM 留到有明确多栏/论文场景再做；两者都默认关闭，按库开启。
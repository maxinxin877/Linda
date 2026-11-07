# 文件上传模块改造方案 —— 对接 `file/` 模块负责人

> 提出人：核心 E（对话模块）
> 时间：2026-11-07
> 涉及模块：`file/`（归队友），本文**只给方案，未改任何代码**
> 实测环境：本机 8080 + 真实 OSS 桶 `minicoze`

---

## 一、结论先行

文件上传是一个**能用但不可信**的模块。实测确认 5 个问题，其中 1 个是真实安全缺口：

| # | 问题 | 严重度 | 实测证据 |
|---|---|---|---|
| **1** | **无任何类型校验，`.exe` 可直接上传** | **P0 安全** | 上传 `evil.exe` 返回 `code:0` 成功 |
| 2 | `type` 参数无校验，可路径穿越 | **P0** | `type=../../../evil` → **500** |
| 3 | 删除不清理 OSS 对象 | P1 成本 | 全仓 `grep deleteObject` **0 处** |
| 4 | 列表全员可见，不记上传者 | P1 安全 | `selectList(null)`；`uploader_id` 字段从未写入 |
| 5 | 上传无事务，DB 与 OSS 会不一致 | P2 | 先 `putObject` 再 `insert`，insert 失败则 OSS 留孤儿 |

**好消息**：`/files/{id}/raw` 和 `/files/{id}/preview` 两个接口写得比上传好得多
（SVG 白名单防 XSS、`nosniff`、`no-store`、RFC 5987 文件名编码、流式输出）。
说明后来的开发者认知是到位的，只是**上传/删除这两个老接口没跟着升级**。

---

## 二、先说清一个设计冲突（决定方案走向）

改造白名单之前，必须先回答一个问题：**`/upload` 到底允不允许传任意文件？**

现在的状态是**矛盾的**：

| 位置 | 现状 | 含义 |
|---|---|---|
| `FileListPage.tsx:172-173` | `accept="*"`，注释「文件资源页是通用文件管理，**不限文档格式**」 | 前端**有意**放开 |
| `FileUploader.tsx:48` | 默认 `.pdf,.md,.doc,.docx,.txt` | 知识库场景**有意**收紧 |
| `FileServiceImpl` | 完全无校验 | 后端**从不**设防 |

所以「加白名单」不是纯技术决策，需要产品确认。我建议的方案是区分**两个通道**：

- **知识库通道**（`type=file`，供 RAG 用）：严格白名单 + 魔数校验
- **通用文件通道**（`type=file` 但来自文件资源页）：允许更多格式，但**仍然禁止可执行文件**

**如果产品坚持「真的什么都能传」，那至少要做三件事**（见方案 4.1 的降级版）：
禁止危险扩展名黑名单、强制 `Content-Disposition: attachment`、OSS 桶开 `x-oss-force-download`。

---

## 三、现状代码问题定位

### `FileServiceImpl.java`（75 行，全部问题集中在这里）

```java
@Override
public FileEntity uploadFile(MultipartFile file, String type) {
    try {
        String originalFilename = file.getOriginalFilename();
        String extension = originalFilename != null && originalFilename.contains(".")
                ? originalFilename.substring(originalFilename.lastIndexOf(".")) : "";

        String newFileName = UUID.randomUUID().toString() + extension;
        String date = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());

        // ❌ 问题2：type 未校验，直接拼路径
        String objectName = type + '/' + date + '/' + newFileName;

        // ❌ 问题5：先传 OSS，后写库，无事务无补偿
        ossClient.putObject(bucketName, objectName, file.getInputStream());

        String fileUrl = "https://" + bucketName + "." + endpoint.replace("https://", "") + "/" + objectName;

        FileEntity entity = new FileEntity();
        entity.setFileName(originalFilename);
        // ❌ 问题4：从不设置 uploaderId
        // ❌ 问题1：全程无文件类型校验
        fileMapper.insert(entity);

        return entity;
    } catch (IOException e) {
        // ❌ 只捕获 IOException；OSSException 直接冒成 500，用户看不到原因
        throw new RuntimeException("文件上传失败", e);
    }
}
```

### 其他细节

| 位置 | 问题 |
|---|---|
| `FileServiceImpl:46` | `SimpleDateFormat` **非线程安全**，作为局部变量尚可接受，但同一秒内所有文件挤同一目录 |
| `FileServiceImpl:29-33` | `@Value` 读 `aliyun.oss.*`，与 `OssObjectReader` 的配置来源不统一，两处可能漂移 |
| `FileController:63` | `fileMapper.selectList(null)` 直接查全表，Controller 层直连 Mapper（违反分层） |
| `FileController:69` | `deleteById` 只删库，OSS 对象永久残留 |

---

## 四、改造方案

### 4.1 上传安全校验（P0，必做）

#### 第一步：`type` 参数白名单化

现状 `type` 是任意字符串，直接拼进 OSS 路径。改为**枚举校验**：

```java
/** 允许的上传通道白名单。放行任意字符串会让 ../ 之类的值拼进 OSS 路径。 */
private static final Set<String> ALLOWED_TYPES = Set.of("file", "image", "avatar");

private static String requireSafeType(String type) {
    String value = type == null ? "" : type.trim().toLowerCase();
    if (!ALLOWED_TYPES.contains(value)) {
        throw new BusinessException(ErrorCode.PARAM_INVALID, "不支持的上传类型：" + type);
    }
    return value;
}
```

> 目前前端只传 `type=file` / `image` / `avatar` 三种（见 `FileUploader.tsx:48`），
> 如果后续要加新通道，在这里扩枚举，不要退回「任意字符串」。

#### 第二步：扩展名 + 魔数校验

**这里有个前提要先确认**：现有的 `common/document/FileSignatureValidator` **只支持 5 种类型**
（`pdf` / `docx` / `doc` / `md` / `txt`），**不支持图片**。

见 `FileSignatureValidator:59-71`：

```java
switch (type) {
    case "pdf", "docx", "doc", "md", "txt" -> { }
    default -> throw new BusinessException(ErrorCode.PARAM_INVALID, "不支持的文件类型：" + fileType);
}
```

所以有两条路：

**路线 A（推荐）：扩展 `FileSignatureValidator`，增加图片魔数**

补充常量：

```java
/** PNG: 89 50 4E 47 0D 0A 1A 0A */
private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
/** JPEG: FF D8 FF */
private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
/** GIF: "GIF8" */
private static final byte[] GIF = {'G', 'I', 'F', '8'};
/** WEBP: "RIFF" + 4字节长度 + "WEBP"（需单独判中间 4 字节） */
```

`validate()` 的 switch 增加 `case "png", "jpg", "jpeg", "gif", "webp"`。

> **注意**：改 `FileSignatureValidator` 属于 `common/` 包，`knowledge` 模块也在用。
> 这是**向后兼容的新增**（只加 case，不改已有分支），但要跑 `knowledge` 的测试确认没影响。

**路线 B：上传侧独立一套校验**，不动 `common/`。

如果评估改动 `common/` 风险大，可以在 `file/` 下新建 `UploadSignatureValidator`。
缺点是又出现「同一件事两处实现」——正是这次 `ModelProbe` 404 的病灶。
**我倾向路线 A**。

#### 第三步：落到 `uploadFile`

```java
@Override
public FileEntity uploadFile(MultipartFile file, String type) {
    String safeType = requireSafeType(type);
    String originalFilename = file.getOriginalFilename();
    String ext = extensionOf(originalFilename);          // 小写、无点

    // 通道级格式白名单
    requireAllowedExtension(safeType, ext);

    // 魔数校验：读前 8000 字节，复用 common 的校验器
    byte[] head = readHead(file);
    FileSignatureValidator.validate(head, ext);
    ...
}
```

`requireAllowedExtension` 逻辑：

```java
private static final Map<String, Set<String>> TYPE_EXTENSIONS = Map.of(
    "image",  Set.of("png", "jpg", "jpeg", "gif", "webp"),
    "avatar", Set.of("png", "jpg", "jpeg", "webp"),
    "file",   Set.of("pdf", "doc", "docx", "md", "txt", "xls", "xlsx", "ppt", "pptx",
                     "png", "jpg", "jpeg", "gif", "webp", "zip", "csv")
);
```

**`zip` / `xlsx` / `pptx` 都是 ZIP 头（`PK\03\04`）**，魔数无法区分彼此，
但只要不是可执行文件就够用了 —— 校验目标是**拦住 `MZ` / ELF 等可执行文件**，不是精确鉴别子类型。

#### 关于「公共文件页 accept="*"」

如果产品确认公共文件页必须能传任意文件（包括 `.zip`、`.csv`、设计稿等），
建议**新增一个 `type=asset` 通道**：

- `type=asset`：只做**黑名单**校验（禁 `exe/bat/cmd/sh/ps1/jsp/php/...`），不限制白名单
- 同时该通道的文件**强制** `Content-Disposition: attachment`（已由 `FileRawServiceImpl` 的下载表处理）

这样既满足业务，又不给「上传可执行文件」开口子。

### 4.2 删除时清理 OSS（P1）

```java
@Override
public void deleteFile(Long id, Long currentUserId) {
    FileEntity entity = requireOwned(id, currentUserId);   // 见 4.3 的归属校验
    if (entity == null) {
        return;   // 幂等
    }
    // 顺序：先删 OSS 再删库。
    // 反过来的话 OSS 删除失败就永远留下孤儿对象（库里已经没有记录了，没人知道该删谁）。
    ossObjectReader.deleteQuietly(entity.getFileUrl());
    fileMapper.deleteById(id);
}
```

`OssObjectReader` 补一个 `deleteQuietly`：

```java
/**
 * 删除对象，失败只记日志不抛。
 *
 * <p>为什么吞异常：对象可能本来就不存在（历史数据、重复删除），
 * 抛出去会让用户看到一个「删除失败」但其实库里该删的已经删了。
 * 真正需要告警的是「桶不可用」，由日志采集侧兜。
 */
public void deleteQuietly(String fileUrl) {
    if (!isOwnBucketUrl(fileUrl)) {
        return;   // 非本桶地址一律不碰
    }
    try {
        oss.deleteObject(bucketName, objectKey(fileUrl));
    } catch (Exception e) {
        log.warn("[file] OSS 删除失败，已忽略 url={}", fileUrl, e);
    }
}
```

> **历史数据怎么办**：`sys_file` 里已删除记录的 OSS 对象不会有记录了。
> 建议单独写一个一次性清理脚本：列出桶内对象 → 与 `sys_file.file_url` 取差集 → 人工确认后删除。
> 这一步**不要在应用代码里做**，风险太高。

### 4.3 归属隔离（P1）

`sys_file.uploader_id` 字段**已经存在**（`varchar(50)`），只是从没写入过。改造：

1. 上传时写入：`entity.setUploaderId(String.valueOf(CurrentUserHolder.requireUserId()));`
2. 列表按 owner 过滤：

```java
@GetMapping("/files")
public Result<List<FileVO>> getFiles() {
    Long userId = CurrentUserHolder.requireUserId();
    List<FileEntity> list = fileService.listByOwner(userId);   // Controller 不直连 Mapper
    return Result.success(list.stream().map(FileVO::of).toList());
}
```

3. **不要直接返回 `FileEntity`**。现状 `Result<List<FileEntity>>` 把整个实体暴露给前端，
   以后加字段（比如内部标记）会自动泄露。应加 `FileVO` 收敛出参。

**历史数据迁移**：现有记录的 `uploader_id` 为空，`selectByOwner` 需要决定空值怎么处理。建议：

```sql
-- 迁移脚本：现有文件统一归属到系统账号，避免改造后突然「全部消失」
UPDATE sys_file SET uploader_id = '0' WHERE uploader_id IS NULL;
```

查询时 `uploader_id = #{userId} OR uploader_id = '0'`，与模型管理模块的 `created_by=0` 表示内置的约定一致。

> **需要产品确认**：公共文件页的既有文件，让所有人可见是否可接受？
> 如果可接受，用上面的 `'0'` 方案最简单；如果要严格隔离，就得人工分配归属。

### 4.4 上传顺序与事务（P2）

当前 `putObject` → `insert`，中间失败会留孤儿。两种解法：

**解法 1（推荐，改动小）：先入库拿 id，再传 OSS，回填 url**

```java
FileEntity entity = new FileEntity();
entity.setFileName(...);
entity.setUploaderId(...);
entity.setFileUrl("");               // 占位，NOT NULL 约束下要允许空串
fileMapper.insert(entity);            // 先拿到 id

String objectName = safeType + '/' + idPrefix(entity.getId()) + '/' + newFileName;
ossClient.putObject(bucketName, objectName, in);

entity.setFileUrl(buildUrl(objectName));
fileMapper.updateUrlById(entity.getId(), entity.getFileUrl());
```

失败时的处理：`insert` 成功但 `putObject` 失败 → 删掉那条占位记录（`deleteById`），
或留一个 `status=UPLOADING` 状态由定时任务清理。**前者更简单，建议前者。**

**解法 2：用 `@Transactional` 包住 DB 部分**

注意 **`@Transactional` 不能回滚 OSS 上传**，它只管数据库。所以必须配合「失败补偿」：

```java
@Transactional
public FileEntity uploadFile(...) {
    try {
        String objectName = uploadToOss(...);
        FileEntity entity = ...;
        fileMapper.insert(entity);
        return entity;
    } catch (RuntimeException e) {
        // 事务会回滚 DB，但 OSS 已经传上去了，必须手动删
        deleteOssQuietly(objectName);
        throw e;
    }
}
```

两解法的差别：解法 1 不会有「事务已提交但 OSS 没传」；解法 2 依赖补偿代码正确执行。
**我推荐解法 1。**

### 4.5 其他修正（顺手做）

| 项 | 改法 |
|---|---|
| `catch (IOException)` 范围太窄 | 改为 `catch (Exception e)`，记日志后抛 `BusinessException(ErrorCode.UPSTREAM_ERROR, "文件上传失败")`。**注意：不要吞掉 `BusinessException`** |
| `SimpleDateFormat` | 路径前缀改用 `LocalDate.now()` 格式化为 `yyyy/MM/dd`，顺便解决同秒挤一个目录的问题 |
| 配置来源 | `bucketName` / `endpoint` 统一从 `OssObjectReader` 或一个 `@ConfigurationProperties` 取，不在 Service 里 `@Value` |
| Controller 直连 Mapper | `getFiles` / `delete` / `raw` 都改成走 Service |

---

## 五、验证方法（改完必须逐条过）

### 5.1 安全用例（必做，每条都要有）

| # | 用例 | 期望 |
|---|---|---|
| 1 | 上传 `evil.exe` | **40000** 拒绝 |
| 2 | 上传 MZ 头但扩展名 `.png` | **40000** 拒绝（魔数不符） |
| 3 | 上传 PNG 头但扩展名 `.exe` | **40000** 拒绝（扩展名不符） |
| 4 | `type=../../../evil` | **40000** 拒绝，**不能是 500** |
| 5 | `type=` 空值 / `type=xxx` 非法值 | **40000** 拒绝 |
| 6 | 正常 `.pdf` / `.md` / `.png` | **code=0** 成功 |
| 7 | 0 字节文件 | **40000** 拒绝 |

> 用例 2 和 3 是**双向**的：只测「扩展名对但内容是假的」，测不出「内容对但扩展名假」。
> 按 AGENTS.md 第七节，防错测试必须让缺陷真能发生。

### 5.2 归属隔离用例

| # | 用例 | 期望 |
|---|---|---|
| 1 | 用户 A 上传，用户 A 能查到 | 可见 |
| 2 | 用户 B 登录后查列表 | **看不到 A 的文件** |
| 3 | 用户 B 直接访问 `/files/{A的文件id}/raw` | 40400（当前是能访问的！） |

> 第 3 条要特别注意：现在 `raw` 接口**完全不做 owner 校验**，
> 只要知道 id 就能读任何人的文件。这是比列表泄露更严重的问题。

### 5.3 删除用例

| # | 用例 | 期望 |
|---|---|---|
| 1 | 删除文件后查 OSS | 对象**确实不存在**（用 `listObjects` 或控制台确认，不要只看 raw 404） |
| 2 | 重复删除同一 id | 幂等，不报错 |
| 3 | OSS 不可用时删除 | 库记录**仍然删除成功**，日志有 WARN |

> 第 1 条的验证方式很关键：现在删完 raw 返回 404，但那是**查不到 DB 记录**导致的，
> 不代表 OSS 对象没了。必须直接查桶。

### 5.4 回归

- 知识库文档上传 → 解析 → READY 链路不受影响
- `FileSignatureValidator` 改动后跑 `knowledge` 全量测试
- 管理端若传 `xlsx` / `zip`，确认没被误伤

---

## 六、分阶段实施建议

不要一次全改，按风险和依赖拆：

| 阶段 | 内容 | 风险 | 阻塞 |
|---|---|---|---|
| **P0-1** | `type` 枚举校验（4.1 第一步） | 低 | 无，可立刻做 |
| **P0-2** | 扩展名 + 魔数校验（4.1 第二三步） | 中，需扩 `FileSignatureValidator` | 需确认「公共文件页是否允许任意格式」 |
| **P1-1** | 删除清理 OSS（4.2） | 低 | 无 |
| **P1-2** | 归属隔离（4.3） | 中，需数据迁移 | 需确认历史文件归属策略 |
| **P2** | 上传顺序（4.4）、配置统一（4.5） | 低 | 无 |

**建议先做 P0-1 + P1-1**：这两项零依赖、改动小、收益直接（堵住 500 和桶膨胀）。

---

## 七、需要你确认的问题

1. **`/upload` 的定位到底是什么？**「通用文件管理，什么都能传」还是「受限的业务附件」？
   这决定白名单是「白名单模式」还是「黑名单模式 + force-download」（详见第二节）。
2. **历史文件（`uploader_id` 全为空）怎么处理？** 统一归到 `'0'`（所有人可见）还是严格隔离？
3. **`/files/{id}/raw` 要不要加 owner 校验？** 现在是任意登录用户凭 id 就能读。
   如果文件资源页设计上就是「团队共享」，那可以接受，但要写进文档明确它是共享语义。
4. **是否同意扩展 `common/document/FileSignatureValidator`？**
   它会影响到 `knowledge` 模块（虽然只是新增 case）。

---

## 八、附：我做过和没做的事

**做过（全部为实测，非纯代码阅读）：**

- 上传 `evil.exe` → `code:0` 成功，确认无类型校验
- 上传 MZ 头伪装成 `.png` → `code:0` 成功
- `type=../../../evil` → **500**，确认参数未校验
- `DELETE /upload/files/{id}` 后查库为空；`grep deleteObject` 全仓 0 处，确认不清理 OSS
- `GET /upload/files` 返回全表，确认无 owner 过滤
- 查 `sys_file` 表结构，确认 `uploader_id` 字段存在但全部为空
- 读 `FileSignatureValidator`，确认它只支持 5 种文档类型、不支持图片
- 读前端 `FileUploader` / `FileListPage`，确认「公共文件页 accept=*」是**有意为之**

**没做（有意为之）：**

- **没有改 `file/` 模块任何代码**，该模块归队友
- **没有改 `common/FileSignatureValidator`**，它被 `knowledge` 共用，改动要协调
- **没有清理桶里的历史孤儿对象**。这需要先盘点，脚本化会误删，建议人工确认

---

## 九、现场证据：孤儿对象实物清单

「删库不删 OSS」这条不是推断，是**用 OSS SDK 直接列桶确认过的**。

我上传了 4 个测试文件，然后全部通过 `DELETE /upload/files/{id}` 删除，
确认 `sys_file` 表里对应记录已不存在（`total=1`，只剩用户原有那条）。

然后直接用服务端凭据 `listObjects(prefix="file/2026110721")` 查桶：

```
对象总数: 4
  file/20261107211304/2013fab8-9a41-4452-92b8-35a34e3ad5f2.png  (16 bytes)
  file/20261107211305/eed75d44-2e5f-4fe4-a6e7-11b2749234d9.exe  (8 bytes)   ← 可执行文件！
  file/20261107211320/20c3dc9d-15d7-4a18-a943-6ee6f4f8226b.png  (16 bytes)
  file/20261107211320/e3d93a13-4e72-49b8-96cc-ba87ab1b57aa      (16 bytes)
```

**DB 记录已全部删除，OSS 对象一个不少。** 这三件事同时成立：

1. 删除接口只删库不删桶（`grep deleteObject` 全仓 0 处）
2. 桶里真的留下了 4 个孤儿对象，其中包括一个 `.exe`
3. 「删完访问 raw 返回 404」是**假象** —— 那只是查不到 DB 记录，对象仍在桶里

> 这 4 个测试对象我**没有擅自删除**，保留作现场证据。
> 如需清理，建议你确认后手动删（对象 key 如上），不要跑批量脚本 —— 容易误伤。
> 后续修复（方案 4.2）上线后再清理历史孤儿，避免边删边产生新的。

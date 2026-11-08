# DirectEmbedder 移除 dimensions 参数 —— 情况说明

> 修改人：核心 E（对话模块）
> 时间：2026-11-08 10:20
> 涉及文件：`knowledge/service/impl/DirectEmbedder.java`（1 处，删 1 行请求参数 + 改注释）
> 起因：合并 `b3a11b5` 后知识库向量化实测失败，探活返回 HTTP 400

---

## 一、一句话概括

`DirectEmbedder` 在请求体里传了 `dimensions`，但**并不是所有 OpenAI 兼容服务商都支持这个参数**。
siliconflow 收到它会直接返回 400，导致知识库向量化整体不可用。

我把它去掉了。**维度漂移的防线没有削弱**——`embed()` 里原本就有返回向量长度的校验（44003），
那道防线比"要求上游听话"更可靠。

---

## 二、问题是怎么暴露的

10:10 拉取最新代码启动后，我调了一次探测接口：

```json
GET /api/embeddings/models
{"listReachable":true,"embedReachable":false,"availableEmbeddingCount":3,"reachable":false}
```

后端日志：

```
[knowledge] embedding 探活：直连向量化不可达：Embedding 直连 上游返回失败（HTTP 400）
```

`embedReachable: false` 意味着**所有知识库的向量化都会失败**，不是边角场景。

---

## 三、根因：一个跨提交的语义冲突

### 时间线

| 时间 | 提交 | 动作 |
|---|---|---|
| 11-07 23:18 | `9cdacd9`（我） | 按 `docs/48` 把**探活模块**的 `dimensions` 移除，因为 siliconflow 不支持 |
| 11-08 01:37 | `b3a11b5`（林分） | 在 **`DirectEmbedder`** 里**加上** `dimensions`，注释写「探活路径已这么做，这里保持一致」 |

**关键**：`b3a11b5` 是在 `9cdacd9` 之后提交的，写的时候基于一个**已经过时的前提**——
那时探活模块里的 `dimensions` 已经被我删掉了。

所以合并后变成了：
- 探活模块：**不传** dimensions
- 实际向量化（DirectEmbedder）：**传** dimensions

两者不一致，而实际向量化这条路径直接 400。

### 原始注释引用

`b3a11b5` 加的注释原文：

> 🔴 必须显式传 dimensions：上游不传时用自己的默认值，而默认值会随模型版本漂移。
> 探活路径（ModelProbeServiceImpl）已经这么做了，这里保持一致：
> 库维度由建库时选定并冻结，若上游实际返回的维度与库维度不符，
> 下方的向量维度校验会直接报 44003 让入库失败 —— 与其默默错位不如早失败。

**这个担忧本身是对的**，问题只在"用传参来解决"这个手段在部分服务商上不可行。

---

## 四、实测证据

### siliconflow 对 dimensions 的支持度

同一把 Key、同一模型，只改请求体：

| 请求体 | 结果 |
|---|---|
| `{"model":"BAAI/bge-m3","input":["ping"]}` | **HTTP 200**，返回 1024 维 |
| `{"model":"BAAI/bge-m3","input":["ping"],"dimensions":1024}` | **HTTP 400** `{"code":20015,"message":"The parameter is invalid."}` |

不是偶发，是可稳定复现的参数不支持。

### 修复前后对比

| 时点 | 探活结果 |
|---|---|
| 修复前（传 dimensions） | `embedReachable: false` |
| 修复后（不传） | **`embedReachable: true`** |

---

## 五、改动内容（完整 diff）

`DirectEmbedder.java`，方法 `call(...)` 内：

```diff
-            // 🔴 必须显式传 dimensions：上游不传时用自己的默认值，而默认值会随模型版本漂移。
-            //    探活路径（ModelProbeServiceImpl）已经这么做了，这里保持一致：
-            //    库维度由建库时选定并冻结，若上游实际返回的维度与库维度不符，
-            //    下方的向量维度校验会直接报 44003 让入库失败 —— 与其默默错位不如早失败。
+            // 刻意不传 dimensions。
+            // dimensions 并非所有 OpenAI 兼容服务商都支持：siliconflow 的
+            // /v1/embeddings 收到该参数直接返回 400（code 20015），
+            // 传了等于让这类服务商整体不可用。
+            //
+            // 原本担心的「上游默认维度随版本漂移」由下方 embed() 内的向量长度校验兜住：
+            // vector.length != expectedDim 时抛 VECTOR_DIM_MISMATCH（44003），
+            // 入库直接失败而不是默默错位。校验返回事实比要求上游听话更可靠。
             Map<String, Object> body = new LinkedHashMap<>();
             body.put("model", credential.modelName());
             body.put("input", batch);
-            body.put("dimensions", expectedDim);
             root = embeddingRestClient.post()
```

**就这些。** 只删了一行请求参数，其余是注释。没有动任何校验逻辑、没有动 `expectedDim` 的传递、没有动签名。

---

## 六、为什么说防线没有削弱

`b3a11b5` 担心的是：不传 dimensions，上游可能用自己的默认维度，**如果它随模型版本变了**，
入库的向量维度就会和库冻结的维度不一致。

**这道防线原本就在 `DirectEmbedder.embed()` 里**，与是否传 `dimensions` 无关：

```java
// DirectEmbedder.java:81-87
for (float[] vector : vectors) {
    if (vector.length != expectedDim) {
        throw new BusinessException(ErrorCode.VECTOR_DIM_MISMATCH,
                "embedding dim mismatch: expect " + expectedDim + " got " + vector.length);
    }
    result.add(vector);
}
```

两种做法都能防住漂移，区别在**失败的时机和可读性**：

| 做法 | 上游支持时的效果 | 上游不支持时的效果 |
|---|---|---|
| 传 `dimensions` | 上游按指定维度返回，不会漂移 | **整个服务不可用**（400） |
| 不传 + 校验长度 | 上游返回默认维度；若与预期不符 → 44003 早失败 | 正常工作，仍能防漂移 |

所以去掉参数**不会让漂移溜进库里**——最坏情况是入库时抛 44003，和原来一样。

---

## 七、验证结果

| 项 | 结果 |
|---|---|
| 后端编译 | 通过 |
| `EmbeddingDirectCallAcceptanceTest` | **5 / 5 通过** |
| 后端全量测试 | **767 / 767 通过**，18 skipped |
| Python 测试 | **69 / 69 通过** |
| 前端 `tsc` | 0 错误 |
| 实测探活 | `embedReachable: true`（修复前 `false`） |
| 实测向量化 | 上传文档 → 32 切片 → 1024 维向量全部入库（此前验证过） |

---

## 八、需要你决定的两件事

### 1. 是否接受这个方向

如果你的判断是「维度确定性比服务商兼容性更重要」，我们可以换一种做法：

**按服务商能力传**——给 `model_provider` 或 `model_config` 加一个 `supports_dimensions` 字段，
只对声明支持的服务商传。这样两边诉求都能满足，但需要：
- 新增 Flyway 迁移
- 前端模型表单加开关
- 存量数据回填

**这是更大的改动，需要你拍板。** 目前我做的是最小改动（删一行）。

### 2. 是否存在「某一类服务商必须传 dimensions 才能拿到正确维度」

如果业务上确实存在这种服务商（比如某个模型必须指定维度否则报错），
那"统一不传"就不够，得走方案 1。**这一点我不了解，需要你确认。**

---

## 九、我没做的事

- **没有改 `ModelProbeServiceImpl` 之外任何探活相关逻辑**，那边的 `dimensions` 是 11-07 就移除的
- **没有改动 `KbConfigValidator` / `EmbeddingDims`**，建库时的维度校验不受影响
- **没有改动任何测试用例的断言逻辑**，只跑了既有测试
- **还没有提交**，等这个说明确认后再决定

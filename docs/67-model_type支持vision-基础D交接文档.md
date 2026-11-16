# model_type 支持 vision — 交接文档（给基础 D）

> 日期：2026-11-15
> 交接方：对话模块（zhutao）
> 接收方：基础 D（modelmanagement 模块）
> 前置阅读：`docs/65-对话文件与图片上传-C方案设计.md`

---

## 一、背景

对话模块新增「图片上传」能力，需要调用视觉理解模型（智谱 GLM-4.6V-FlashX）
把图片转成文字。

当前 `model_config.model_type` 只有 `chat` / `embedding` 两个取值，
**存不下视觉模型**。需要扩展到三个。

**注意：这不是紧急的前置条件。** 对话模块暂时用 `.env.local` 里的
`VISION_API_KEY` 直连，绕开了模型管理，功能可以先行跑通。
本改动是为了让「视觉模型能在模型管理界面里配置」，属于最终形态。

---

## 二、需要你做的事

### 2.1 数据库约束（必改）

当前约束（实测查询 `pg_constraint` 得到）：

```sql
ck_model_config_model_type:
    CHECK (model_type IN ('chat', 'embedding'))

ck_model_config_embedding_dim:
    CHECK ((model_type = 'embedding' AND embedding_dim IS NOT NULL AND embedding_dim > 0)
        OR (model_type = 'chat' AND embedding_dim IS NULL))
```

建议新增 `V2.3.x__model_type_vision.sql`（**版本号请按你的模块号段取，
不要用我的 V2.4.x**）：

```sql
-- 视觉理解模型：对话图片上传需要
-- 与 chat 一样不需要 embedding_dim，所以第二个约束要一起放开

ALTER TABLE model_config DROP CONSTRAINT IF EXISTS ck_model_config_model_type;
ALTER TABLE model_config ADD CONSTRAINT ck_model_config_model_type
    CHECK (model_type IN ('chat', 'embedding', 'vision'));

ALTER TABLE model_config DROP CONSTRAINT IF EXISTS ck_model_config_embedding_dim;
ALTER TABLE model_config ADD CONSTRAINT ck_model_config_embedding_dim
    CHECK ((model_type = 'embedding' AND embedding_dim IS NOT NULL AND embedding_dim > 0)
        OR (model_type IN ('chat', 'vision') AND embedding_dim IS NULL));
```

**两个约束都要改**：只改第一个的话，插入 `vision` 记录会因为
`embedding_dim IS NULL` 违反第二个约束而失败。

**幂等写法**：`DROP CONSTRAINT IF EXISTS` + `ADD CONSTRAINT`。
二期规范要求（一期有过无保护的 ALTER 导致结构不全的库报 duplicate 的先例）。

### 2.2 DTO 校验（必改）

文件：`modelmanagement/dto/ModelConfigCreateDTO.java`

当前：

```java
@Pattern(regexp = "^$|^(chat|embedding)$", message = "modelType 只能是 chat 或 embedding")
String modelType,
```

改为：

```java
@Pattern(regexp = "^$|^(chat|embedding|vision)$", message = "modelType 只能是 chat / embedding / vision")
String modelType,
```

### 2.3 前端模型类型选项（必改）

`minicoze-web` 的模型管理页面，类型下拉当前只有 chat / embedding，
需要加 `vision`（展示名建议「视觉理解」）。

### 2.4 一处需要你判断的地方

`model_type` 是否有其他地方按 `chat|embedding` 二值判断？我查到的是：

- `ModelConfigController` 的 `modelType` 查询参数（无需改，只是透传）
- `ModelConfigCreateDTO` 的 `@Pattern`（2.2 已覆盖）

**但我不确定是否还有别处**（比如某个 ServiceImpl 里的 if/else 分支）。
请你全局搜一下 `"chat"` / `"embedding"` 字面量确认，
我做的是对话模块的排查，可能漏掉你模块内的细节。

---

## 三、为什么是 vision 而不是复用 chat

视觉模型和 chat 模型在**管理语义**上不同：

| 维度 | chat | vision |
|---|---|---|
| 用途 | 主对话 | 辅助能力（图片转文字） |
| 是否会绑到 Agent | 会（Agent 的模型配置） | 不会（全局一份） |
| 界面上要能选 | 是 | 否（不进 Agent 的模型下拉） |

如果混进 `chat`，用户在 Agent 的模型下拉里会看到一堆视觉模型，
选错了整轮对话就没法用。

---

## 四、验收标准

| # | 场景 | 期望 |
|---|---|---|
| 1 | 插入 `model_type='vision'` 的记录 | 成功，不违反约束 |
| 2 | 插入 `model_type='vision'` 且 `embedding_dim` 非空 | 被约束拒绝 |
| 3 | `model_type='chat'` 的记录 | 行为不变（回归） |
| 4 | `model_type='embedding'` 的记录 | 行为不变（回归） |
| 5 | 前端创建模型时选「视觉理解」 | 能创建成功 |
| 6 | Agent 的模型下拉 | **看不到** vision 类型 |

第 3、4 条是防回归的关键：改约束最容易把老类型一起改坏。
第 6 条是产品要求：视觉模型不该出现在 Agent 的模型选择里。

---

## 五、时间

预计 **0.5 天**（迁移 + DTO + 前端下拉 + 测试）。

**不阻塞对话模块**，你按自己的节奏做即可。

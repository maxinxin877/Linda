# Agent 模块改动 — 交接文档（给 gjy）

> 日期：2026-11-17
> 交接方：对话模块（zhutao）
> 接收方：gjy（`agent/` 包）
> 前置阅读：`docs/65-对话文件与图片上传-完整开发文档.md`
> 预计工期：**1.5 天**

---

## 一、要做什么（一句话）

让用户**创建 Agent 时能选一个视觉理解模型**，以及**设置工具调用轮数上限**。
Agent 模块只负责「存下这两个选择」，不负责调用。

```
模型管理里配好了 vision 模型（可配多个）
  → Agent 编辑页选一个 → 存 agent_version.vision_config_id
                                              ↓
                              对话模块读取它去调视觉模型（不是你的事）
```

## 二、为什么需要你改

对话模块的读取链路是：

```
AgentInfoAdapter.find()                       ← 对话模块的
  → agentService.getRuntimeConfig(agentId, isPreview)   ← 你的
  → new AgentInfo(...)                        ← 跨模块契约
```

`AgentRuntimeConfigVO` 里没有 `visionConfigId`，对话模块就**永远读不到**用户的选择。

同理，工具调用轮数上限（`toolCallLimit`）目前在对话模块里硬编码传 `null`，
必须由 Agent 配置提供实际值。

## 三、两个字段一起做

这两个字段共用同一套模式，建议在一个分支里做完：

| 字段 | 表列 | 类型 | 可空 |
|---|---|---|---|
| 视觉理解模型 | `vision_config_id` | BIGINT | 是（不选=不支持读图） |
| 工具调用轮数上限 | `tool_call_limit` | INTEGER | 是（不填=默认 3） |

---

## 四、任务清单

### G1. 迁移（0.5 小时）

新建 `minicoze-server/src/main/resources/db/migration/V2.4.5__agent_vision_and_tool_limit.sql`：

```sql
-- Agent 绑定视觉理解模型 + 工具调用轮数上限。
--
-- 为什么是两个字段一起加：它们都是"Agent 级别的执行配置"，共用同一套
-- 草稿/发布/快照流程。分两次改要动两遍同样的六个文件，且容易漏。
--
-- 为什么都可空：
-- - vision_config_id：不是每个 Agent 都需要读图。强制必填会逼用户随便选一个，
--   产生一堆装了却没用、还要付费的配置。
-- - tool_call_limit：不填走对话模块的默认值 3（防死循环），不需要强制选择。
--
-- 为什么没有外键：与项目其他表一致（model_config_id 也没有外键），
-- 删除模型时的引用校验由业务层做。

ALTER TABLE agent_version ADD COLUMN vision_config_id BIGINT;
ALTER TABLE agent_version ADD COLUMN tool_call_limit INTEGER;

COMMENT ON COLUMN agent_version.vision_config_id IS
    '视觉理解模型（model_config.model_type=vision）。可空：不选则不支持读图';
COMMENT ON COLUMN agent_version.tool_call_limit IS
    '工具调用轮数上限。可空：不填走默认 3。用于防止模型反复调同一工具的死循环';

CREATE INDEX IF NOT EXISTS idx_agent_version_vision_config
    ON agent_version (vision_config_id) WHERE vision_config_id IS NOT NULL;

-- 与已有的 ck_agent_max_tokens 同风格：只挡明显非法值，不绑死上限
ALTER TABLE agent_version ADD CONSTRAINT ck_agent_tool_call_limit
    CHECK (tool_call_limit IS NULL OR (tool_call_limit >= 1 AND tool_call_limit <= 20));
```

**版本号说明**：`V2.4.1/2/4` 是对话模块的，`V2.1.x` 是知识库的，`V2.9.x` 是模型管理的。
用 **`V2.4.5`**（对话模块号段里下一个可用号）。

**坑**：Flyway 已经执行过的脚本不能改内容（checksum 会变）。如果本地跑过之后要改，
必须删掉 `flyway_schema_history` 里对应记录再重跑。

---

### G2. 实体加字段（0.5 小时）

`agent/entity/AgentVersionEntity.java`：

```java
/** 视觉理解模型 id（model_config.model_type=vision）。可空 */
private Long visionConfigId;

/** 工具调用轮数上限。可空 = 走对话模块默认值 3 */
private Integer toolCallLimit;

public Long getVisionConfigId() {
    return visionConfigId;
}

public void setVisionConfigId(Long visionConfigId) {
    this.visionConfigId = visionConfigId;
}

public Integer getToolCallLimit() {
    return toolCallLimit;
}

public void setToolCallLimit(Integer toolCallLimit) {
    this.toolCallLimit = toolCallLimit;
}
```

**注意**：该类是**手写 getter**，不用 Lombok（团队规范）。
字段名会自动转下划线，不需要额外注解。

---

### G3. DTO 加字段（0.5 小时）

`agent/dto/SaveDraftRequestDTO.java`：

```java
        Long modelConfigId,

        /** 视觉理解模型 id；null = 不使用视觉理解 */
        Long visionConfigId,

        /** 工具调用轮数上限；null = 用默认值 3。范围 1~20 与 DB 约束一致 */
        @Min(value = 1, message = "toolCallLimit 最小 1")
        @Max(value = 20, message = "toolCallLimit 最大 20")
        Integer toolCallLimit,
```

**注意**：这是 `record`，加字段会改变构造签名。加完后全仓搜 `new SaveDraftRequestDTO(`
确认所有调用点，**包括测试**。编译器会拦住，不会静默出错。

---

### G4. VO 加字段（**最容易漏的是 G4-b**）

#### G4-a. `AgentDraftVO`（草稿详情）

```java
        String modelConfigId,
        String modelProvider,
        String modelName,
        String visionConfigId,      // 对外用 String，与 modelConfigId 一致
        Integer toolCallLimit,      // 整数，与 maxTokens/historyTurns 一致
```

#### G4-b. `AgentRuntimeConfigVO`（**对话模块的唯一入口，必须加**）

```java
        List<Long> plugins,
        /** 视觉理解模型 id。null = 该 Agent 不支持读图 */
        String visionConfigId,
        /** 工具调用轮数上限。null = 用默认值 3 */
        Integer toolCallLimit) {}
```

**必须加在 record 最末尾**。理由见 `AgentInfo` 的原始注释：

> 刻意放末尾：record 按位置传参，本期插中间会因类型不兼容编译失败（能拦住）；
> 但将来若有同类型字段就能静默串位，放末尾是没有歧义的约定。

`visionConfigId` 是 `String`，而这个 VO 里已有多个 `String` 字段
（`systemPrompt` / `modelConfigId` / `modelProvider` / `modelName`）—— 
插在中间**编译器拦不住**，会静默串位。这是最危险的情况。

**为什么这一条最关键**：对话模块只认 `AgentRuntimeConfigVO`，
这个 VO 没有字段，用户选了视觉模型也白选。

#### G4-c. 构造点清单（**加字段后这些地方会编译失败，属于预期**）

我已查清所有构造点，你可以按这个清单逐个补：

| VO | 构造点 |
|---|---|
| `AgentDraftVO` | `AgentServiceImpl.java:185`、`:259` |
| `AgentRuntimeConfigVO` | `AgentServiceImpl.java:428`；`AgentInfoAdapterTest.java` 的 L69 / L122 / L155 / L163 / L176 / L193 / L252（7 处，全在测试） |

测试里的 7 处构造需要补两个参数。**`visionConfigId` 传 `null`、`toolCallLimit` 传 `null`** 即可 ——
那些用例验的是别的字段，不需要真的构造视觉模型。

**不要图省事把新字段插到 VO 中间**：`AgentRuntimeConfigVO` 已有多达 4 个 `String` 字段，
插中间编译器拦不住，会静默串位（表现是「视觉模型 id 变成了 modelName」这类离奇 bug）。


#### G4-d. `AgentDetailVO` / `AgentConfigurationVO`

如果详情接口也要展示这两个配置，一并加。以现有接口语义为准。

---

### G5. 保存草稿：校验 + 落库（0.5 天）

`agent/service/impl/AgentServiceImpl.java`，`saveDraft` 方法内（约 L245-250，
`draft.setHistoryTurns(...)` 之后）。

**照着现有的 `modelConfigId` 分支加**：

```java
        draft.setHistoryTurns(request.historyTurns());

        // 视觉理解模型：与 modelConfigId 同款处理，但多校验 model_type。
        draft.setVisionConfigId(request.visionConfigId());
        if (request.visionConfigId() != null) {
            requireActiveVisionModel(request.visionConfigId(), userId);
        }

        // 工具调用轮数：DTO 已用 @Min/@Max 挡住非法值，这里直接落库
        draft.setToolCallLimit(request.toolCallLimit());

        agentVersionMapper.updateById(draft);
```

新增校验方法（放在 `requireActiveModel` 旁边，约 L532）：

```java
    /**
     * 视觉理解模型的校验。
     *
     * 与 requireActiveModel 的区别：额外校验 model_type 必须是 vision。
     *
     * 为什么必须校验类型：modelType 目前在对话链路里完全不校验（只有 embedding
     * 相关逻辑在用）。前端 AgentEditPage 虽然按 modelType 过滤了下拉选项，
     * 但那是单方面过滤 —— 直接构造请求就能把 chat 模型塞进 vision_config_id，
     * 到时对话模块会拿一个纯文本模型去发图片，报出的错难以理解。
     *
     * 返回 void：调用方不需要模型的其它字段，发布时快照只存 id。
     */
    private void requireActiveVisionModel(Long visionConfigId, Long viewerId) {
        ModelConfigVO model = requireActiveModel(visionConfigId, viewerId);
        if (model == null || !"vision".equalsIgnoreCase(model.modelType())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "所选模型不是视觉理解类型，请重新选择");
        }
    }
```

**说明**：`requireActiveModel` 内部已做「存在 + 可见性 + status=active」校验并返回
`ModelConfigVO`，直接复用，不要重写。

---

### G6. 发布：复制到 PUBLISHED 版本 + 写快照（0.5 天）

`AgentServiceImpl.publish` 方法内（约 L487）。

**现有代码**（一行密集赋值）：

```java
published.setModelConfigId(draft.getModelConfigId()); published.setModelProvider(draft.getModelProvider()); published.setModelName(draft.getModelName());
```

**紧跟其后加两行**：

```java
published.setVisionConfigId(draft.getVisionConfigId());
published.setToolCallLimit(draft.getToolCallLimit());
```

**快照部分**（约 L492-500）：

```java
config.put("historyTurns", published.getHistoryTurns());
```

**在其后加**：

```java
config.put("visionConfigId", published.getVisionConfigId());
config.put("toolCallLimit", published.getToolCallLimit());
```

**为什么必须进快照**：`agent_config_snapshot` 存的是「发布那一刻的完整配置」。
不存的话，发布后用户去模型管理改了那个视觉模型，历史版本的行为会跟着变 ——
与现有 `modelConfigId` 的口径不一致。

**注意**：`published` 是逐字段从 `draft` 复制的，**别漏了这两行**，
否则发布会丢掉用户的选择。

**坑**：后面有 `sha256(config.toString())` 算 `configHash`。加字段会改变 hash，
这是**预期行为**。但**已发布的历史快照不要重算**，只在发布新版本时计算。

---

### G7. 详情接口返回（0.5 小时）

草稿详情构建处（约 L258）、运行配置构建处（`getRuntimeConfig` 内）。

**转换规则**：

```java
// visionConfigId 是 BIGINT，VO 里是 String
draft.getVisionConfigId() == null ? null : draft.getVisionConfigId().toString()
```

**别用 `String.valueOf(null)`** —— 那会得到字符串 `"null"`，前端会当成真实 id。

`toolCallLimit` 本身是 `Integer`，直接传。

---

### G8. 前端 Agent 编辑页（0.5 天）

`minicoze-web/src/pages/AgentEditPage.tsx`。

**现有代码**（约 L443-452，「模型参数」卡片里）：

```tsx
<Form.Item name="modelConfigId" label="模型配置">
  <Select
    allowClear
    placeholder="选择已启用的模型配置"
    options={models.filter((model) => model.modelType === 'chat').map((model) => ({
      value: model.id,
      label: `${model.name} · ${model.modelName}`
    }))}
  />
</Form.Item>
```

**在它下面加两个表单项**：

```tsx
<Form.Item
  name="visionConfigId"
  label="视觉模型"
  extra="该 Agent 读图时使用。不选则不支持图片理解"
>
  <Select
    allowClear
    placeholder="不选则不支持读图"
    options={models
      .filter((model) => model.modelType === 'vision')
      .map((model) => ({
        value: model.id,
        label: `${model.name} · ${model.modelName}`
      }))}
  />
</Form.Item>

<Form.Item
  name="toolCallLimit"
  label="工具调用轮数上限"
  extra="防止模型反复调同一个工具。不填默认 3 轮"
>
  <InputNumber min={1} max={20} step={1} placeholder="默认 3" style={{ width: '100%' }} />
</Form.Item>
```

**还要改的三处**：

1. `FormValues` 接口加 `visionConfigId?: string; toolCallLimit?: number;`
2. 提交时（约 L192 `modelConfigId: values.modelConfigId || null,`）照抄加两行
3. 表单回填：从草稿详情读这两个字段

**前端验收判据**：`tsc --noEmit` 通过 + 真实页面能选出来并保存后回填正确。
**不要用 `npm run build` 作为判据**（本机 esbuild 会假失败）。

---

## 五、验收标准

| # | 场景 | 期望 |
|---|---|---|
| 1 | 选一个 vision 模型保存 | 刷新后回填正确 |
| 2 | 不选视觉模型 | 保存成功，DB 里为 NULL |
| 3 | **用 curl 把 chat 模型 id POST 到 `visionConfigId`** | **40000，不落库** |
| 4 | 提交已停用的 vision 模型 | `MODEL_STATUS_ILLEGAL` |
| 5 | 填 `toolCallLimit=0` 或 `21` | 参数校验失败 |
| 6 | 不填 `toolCallLimit` | 保存成功，DB 为 NULL |
| 7 | 选了视觉模型后发布 | PUBLISHED 版本有值，快照 `config_json` 含两个新字段 |
| 8 | 发布后再改模型的 baseUrl | 历史快照里的 `visionConfigId` 不变 |
| 9 | **`GET` 运行配置（`AgentRuntimeConfigVO`）** | **返回的 `visionConfigId` / `toolCallLimit` 与所选一致** |

**第 3 条最容易漏** —— 前端下拉已经按类型过滤，但后端不校验就等于没拦。
必须用 curl 直接构造请求验证，不要只在页面上点。

**第 9 条是对话模块能不能读到配置的唯一验证点**，务必确认。

---

## 六、你需要知道的约束

1. **不要碰 `conversation/` 包**。对话模块会自己读这两列，你只负责存。
2. **不要改 `model_config` 表**。`model_type='vision'` 已由基础 D 在 `V2.9` 支持。
3. **不需要校验模型归属** —— `requireActiveModel` 内部已按 `viewerId` 做可见性校验。
4. **代码风格**：不用 Lombok、DTO 用 `record`、Entity 手写 getter、
   注释写「为什么」和「坑在哪」、不用 HTML 标签和 emoji。
5. **提交前先跑全量测试**。当前基线：**1053 run / 0 fail / 0 error / 35 skip**。

---

## 七、完成后请告诉我

我会接你改的 `AgentRuntimeConfigVO` 做对话模块的读取。
你只要保证：

- **列表/详情接口能正确返回 `visionConfigId` 和 `toolCallLimit`**
- **发布快照里含这两个字段**

剩下的都是对话模块的事。

---

## 八、附：为什么工具调用轮数要一起做

对话模块的 `ChatStreamRunner` 现在是：

```java
AgentRunRequestDTO runReq = new AgentRunRequestDTO(context.build(), null, null);
                                                                       ↑ toolCallLimit 永远 null
```

底层逻辑（Python 侧）**已经完整实现**了轮数限制：超过上限时禁用工具、
强制模型用已有信息收尾。但 Java 传的是 `null`，所以**所有 Agent 永远只能用默认 3 轮**。

这个字段同样落在 `agent_version` 表，和视觉模型绑定走同一套
草稿 → 发布 → 快照的流程。分两次做要改两遍同样的六个文件，容易漏。
所以合并成一次改动。

有问题随时找我。

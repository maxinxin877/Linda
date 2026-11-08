# 外部 SDK/API 链路保留期清理

> 状态：**已实施并验证**（2026-11-08）
> 涉及模块：`conversation/`（核心 E · 链路追踪）

## 一、需求

外部 SDK/API 调用的追踪历史记录只保留 30 天，到期由定时任务清理。

## 二、现状盘点

`agent_trace.trace_source` 区分来源，实测分布：

| 来源 | 条数 | 说明 |
|---|---|---|
| `WEB_UI` | 112 | 浏览器对话 |
| `SDK_API` | 23 | 外部 SDK/API 调用 |

**只清 `SDK_API`，不动 `WEB_UI`** —— 后者是用户在浏览器里的操作轨迹，与 Agent 调试强相关。

SDK 链路的数据特征：

- `conversation_id` 恒为 NULL（23 条中 23 条无会话）
- 不产生 `message`（0 条）
- 但会产生产下钻记录：`plugin_invocation`(2) / `retrieve_trace`(4) / `workflow_run`(2)

## 三、方案

### 3.1 为什么单独一个任务

不复用 `ConversationPurgeJob`：

| | ConversationPurgeJob | ApiTracePurgeJob |
|---|---|---|
| 删除维度 | 按 conversation_id 删会话 | 按 trace_id 删链路 |
| 删不删 agent_trace | **不删**（观测数据永久保留） | **必须删**（清理对象就是它） |
| 删不删 message | 删 | 不删（SDK 链路没有消息） |

两者条件写混就会误删用户对话，所以物理隔离成两个任务、两个 Mapper。

### 3.2 删除顺序

```
写审计 → plugin_invocation → retrieve_trace → workflow_run → api_call_log → agent_trace
```

当前无外键约束，但先删子表能保证任何时刻都不出现悬空引用。

`deleteTrace` 带 `AND trace_source = 'SDK_API'` 条件：万一并发下这行来源被改过，
匹配 0 行而不是误删 `WEB_UI` 链路。

### 3.3 不做两段式缓冲

会话清理用了「先打标、满 7 天再删」，这里不用：

- 链路是调用日志，不是用户数据，误删代价远低于误删会话
- SDK 调用方自己也有记录，不像对话那样只此一份

保留 `purge-enabled` 开关，上线初期可以先关掉观察。

### 3.4 RUNNING 兜底（实施中发现的必要补充）

初版条件写的是 `status <> 'RUNNING'`，理由是运行中的链路可能随时被工具回调反查身份，
删掉会让回调报「traceId 不存在」。

**但实测发现库里有 3 条已经 RUNNING 了 40 天的链路**（进程崩溃没走到收尾）。
按初版条件，它们永远不满足 `status <> 'RUNNING'`，**既是垃圾又永远删不掉**。

修正为两条截止时间：

```sql
WHERE trace_source = 'SDK_API'
  AND started_at < cutoff            -- 保留期截止（30 天）
  AND (status <> 'RUNNING' OR started_at < runningCutoff)  -- RUNNING 兜底（15 天）
```

`runningCutoff` = 保留期的一半，至少 1 天：
- 近期在跑的链路不会被误删
- 卡死的链路最终能被回收

## 四、改动清单

| 文件 | 说明 |
|---|---|
| `V1.4.7__api_trace_purge_audit.sql` | 新建 `api_trace_purge_log` + 部分索引 `idx_trace_sdk_purge_due` |
| `ApiTracePurgeMapper.java` | 到期查询 + 4 张子表删除 + 主表删除 + 审计写入 |
| `ApiTracePurgeJob.java` | 每天 04:00 执行 |
| `application.yml` | `minicoze.trace.*` 三个配置项 |
| `ApiTracePurgeJobTest.java` | 6 个单测 |

### 配置项

```yaml
minicoze:
  trace:
    api-retention-days: ${TRACE_API_RETENTION_DAYS:30}
    purge-cron: ${TRACE_PURGE_CRON:0 0 4 * * ?}
    purge-enabled: ${TRACE_PURGE_ENABLED:true}
```

三个清理任务错峰执行，避免同时删表争锁：

| 时间 | 任务 |
|---|---|
| 03:00 | knowledge `retrieve_trace` 清理 |
| 03:30 | conversation 回收站清理 |
| **04:00** | **trace SDK 链路清理** |

## 五、验证

### 5.1 迁移

```
1.4.7 | api trace purge audit | success = t
api_trace_purge_log  ✅
idx_trace_sdk_purge_due  ✅
```

### 5.2 清理语义（构造数据实测）

| 构造数据 | 预期 | 实测 |
|---|---|---|
| SDK，40 天前，SUCCEEDED | 删 | ✅ 删 |
| SDK，5 天前，SUCCEEDED | 留 | ✅ 留 |
| SDK，40 天前，RUNNING | 删（兜底） | ✅ 删 |
| WEB_UI，40 天前 | 留 | ✅ 留 |
| 被删链路的 plugin_invocation 子记录 | 一并删 | ✅ 0 残留 |

### 5.3 RUNNING 兜底专项

```
stuckRunning  (RUNNING, 40天前) -> 命中候选 = true   OK
recentRunning (RUNNING, 1小时前) -> 命中候选 = false  OK
oldDone       (SUCCEEDED, 40天前) -> 命中候选 = true  OK
```

### 5.4 现网数据

```
应清理候选 = 6 条   （3 条已结束 + 3 条卡死的 RUNNING）
SDK 总数    = 32
WEB_UI 总数 = 115   （不动）
```

### 5.5 回归

全量后端测试 **788 run / 0 fail / 18 skip**（新增 6 个）。

## 六、与既有约定的关系

`AGENTS.md` 记着：「会话彻底删除刻意不级联（message / agent_trace 故意保留供长期观测）」。

本任务**不违背**这条：

- 会话清理仍然不删 `agent_trace` ✅
- 本任务删的是**SDK 链路自身**，它在被会话清理时也不会被触碰

两者作用对象不重叠：会话清理按 `conversation_id` 删会话（SDK 链路没有会话），
本任务按 `trace_id` 删外部链路。实测确认 SDK 链路的 `message` 关联为 0。

## 七、遗留

- 现网 6 条候选链路尚未删除，等定时任务首次触发（04:00）或手动触发
- `api_call_log` 同时是外部客户的账单凭证，当前与链路同期限清理。
  若将来需要更长的账单保留期，需把该表的清理从本任务拆出去

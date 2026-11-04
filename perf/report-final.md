# MiniCoze 工作流查询接口 · 并发压测报告

> 目标接口：`GET http://localhost:8080/api/workflows`（核心 C）
> 压测时间：2026-11-04 16:10–16:15
> 压测机：Windows / Python 3.13.15 / httpx 0.27.2
> 被压环境：本地 IDEA 启动，`AUTH_ENABLED=false`，PostgreSQL(pgvector) 本机

## 一、结论摘要

| 结论 | 说明 |
|---|---|
| **压测全部通过，0 失败、0 超时、0 个 500** | 累计 **14,600** 次请求，全部 HTTP 200 + 业务码 0 |
| **没有出现连接池打爆** | 见第四节：读接口的 SQL 只要 4.2ms，5 个连接够用，池不会堆积 |
| 100 并发 / 1000 请求（要求配置） | 总耗时 **3.50s**，吞吐 **286 req/s**，平均 RT **296ms**，P95 **844ms**，成功率 **100%** |
| 服务端容量上限（本次压到 800 并发） | **1327 req/s**，P95 666ms，仍 0 失败 |
| 单请求基线（串行 20 次） | 平均 **4.2ms**，响应体 5914 B（24 条工作流） |

## 二、压测方法（重要，决定数据可不可信）

1. **不用"一次性 gather 1000 个协程"**：那会把并发数悄悄放大到 1000。本次是固定并发 worker，每个 worker 串行取任务，凑满总请求数。
2. **客户端连接池上限设成 ≥ 并发数（200/800）**，确保任何"连接池超时"只可能来自服务端 Hikari，而不是压测机自己。
3. **单进程 Python 会先成为瓶颈**（GIL + 单事件循环）。这一点被实测证实：

   | 客户端形态 | 总并发 | 请求数 | 吞吐 | 平均 RT | P95 |
   |---|---|---|---|---|---|
   | 1 进程 × 100 并发 | 100 | 1000 | 77 req/s | 1220 ms | 3710 ms |
   | **2 进程 × 50 并发** | **100** | **1000** | **286 req/s** | **296 ms** | **844 ms** |

   同样的总并发、同样的请求数，**拆成多进程后 RT 降到 1/4、吞吐翻 3.7 倍**。
   所以：**单进程那 1.2 秒是压测机自己的排队，不是你的服务。** 本报告全部采用多进程数据。

## 三、主测结果：100 并发 / 1000 请求

| 指标 | 数值 |
|---|---|
| 总请求 / 成功 / 失败 | 1000 / **1000** / **0** |
| 总耗时（压测墙钟） | **3.50 s** |
| 吞吐 | **286.0 req/s** |
| 平均 RT | **295.8 ms** |
| RT 分位 | p50 204 / p90 649 / **p95 844** / p99 1279 ms |
| RT 极值 | min 31 / max **1908** ms |
| 响应码分布 | `{"200": 1000}` |
| 异常类型分布 | `{}`（无 Timeout、无 500、无连接错误） |

## 四、阶梯加压（找拐点）

| 并发 | 进程×并发 | 请求数 | 总耗时 | 吞吐 | 平均 RT | P95 | P99 | 失败 | 500 |
|---|---|---|---|---|---|---|---|---|---|
| 100 | 2×50 | 1000 | 3.50 s | 286 | 296 ms | 844 ms | 1279 ms | 0 | 0 |
| 200 | 4×50 | 2400 | 4.52 s | 531 | 333 ms | 934 ms | 1462 ms | 0 | 0 |
| 400 | 8×50 | 4800 | 6.27 s | 766 | 456 ms | 1309 ms | 1985 ms | 0 | 0 |
| 800 | 16×50 | 6400 | 4.82 s | **1327** | 476 ms | 666 ms | 996 ms | 0 | **0** |

吞吐随并发单调上升，RT 只温和上涨，**没有出现拐点，也没有出现排队崩溃**。

## 五、为什么"连接池没被打爆"

三个数据放在一起就能解释：

1. 单次查询基线 **4.2 ms**（24 行、5914 B、全表扫但表很小）；
2. Hikari 配置 `maximum-pool-size: 5 / connection-timeout: 3000ms`；
3. 800 并发时实测 1327 req/s → 连接占用率 ≈ 1327 × 4.2ms ≈ **5.6 个连接**，刚好贴着 5 个连接的天花板。

也就是说：**瓶颈确实快到了，但 Hikari 的 3 秒等待从未触发**，因为每条 SQL 几毫秒就还连接，等待队列根本排不到 3 秒。

反过来推：要让 `maximum-pool-size: 5` 真的打爆，需要 **单条 SQL > 约 15ms 且并发持续 > 300**，或者**写接口**（工作流运行一次要插 1 条 run + 每节点 2 次写）。**读接口压不出连接池故障，这是本次压测最应该写进结论的一句话。**

如果真打爆，日志里会是这条（Hikari 标准报错，被 `GlobalExceptionHandler` 包成 HTTP 500 / `code:50000`）：

```
java.sql.SQLTransientConnectionException:
  HikariPool-1 - Connection is not available, request timed out after 3000ms.
```

## 六、本次发现的问题

| 级别 | 问题 | 位置 |
|---|---|---|
| P1 | **列表接口不分页**，`selectList` 一次把全部工作流（含 `definition` JSONB 大字段）读出来再丢弃，24 条时 5.9KB 没事，1 万条时会到 MB 级、RT 线性恶化 | `WorkflowServiceImpl.listWorkflows` |
| P1 | `workflow` 表只有 `idx_workflow_status`，而查询是 `WHERE deleted_at IS NULL ORDER BY updated_at DESC` —— **无可用索引，全表扫 + 排序** | `V1.2__create_workflow_tables.sql` |
| P2 | Hikari 只有 5 个连接、`minimum-idle: 1`，写链路（运行工作流）并发一来就会排队 | `application.yml` |
| P3 | `/api/workflows/`（带尾斜杠）返回 **404**，Spring 6 不再匹配尾斜杠。前端拼路径时注意 | — |
| — | **压测脚本自身的 bug（已修复）**：`httpx` 会把 `base_url` 规范成带尾斜杠的路径，第一版脚本 1000 次请求全打到 `/api/workflows/` 拿到 404，而判定逻辑只在 200 时校验业务码，把 404 记成了"成功"。修复后重跑才有本报告数据。教训：**压测脚本必须先校验真实 URL 与状态码分布**，否则你会拿到一份 100% 成功率、全是 404 的假报告。 | `perf/workflow_query_load.py` |

## 七、建议（按 ROI）

1. **列表接口加分页**：`page/pageSize`（默认 20），并显式只 `select` 列表需要的列，别把 `definition` 拖出来。
2. **补索引**：`CREATE INDEX idx_workflow_list ON workflow(updated_at DESC) WHERE deleted_at IS NULL;`
3. **Hikari 调到 `maximum-pool-size: 10~20`、`minimum-idle: 5`**，并加 `leak-detection-threshold: 10000`，否则将来连接泄漏你只能靠 500 报错猜。
4. 如果孙老师要的是"数据库打爆"的结论，**改压写接口**（`POST /api/workflows/run`）或构造慢 SQL，读接口这条路压不出故障。

## 八、复现方式

```bash
# 单进程（客户端能力 ≤ 约 90 req/s，只适合小并发）
python perf/workflow_query_load.py --concurrency 20 --total 200

# 多进程 100 并发 / 1000 请求（本报告主测配置）
# 分别启动 2 个进程，每个 --concurrency 50 --total 500
python perf/workflow_query_load.py --concurrency 50 --total 500 --out-dir perf/multiA
python perf/workflow_query_load.py --concurrency 50 --total 500 --out-dir perf/multiB

# 汇总
python perf/aggregate.py perf/multiA perf/multiB
```

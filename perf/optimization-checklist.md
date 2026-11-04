# MiniCoze 写链路压测结果 + 性能优化清单（核心 C / F）

> 压测对象：`POST http://localhost:8080/api/workflows/run`
> 规模：**30 并发 / 100 请求**（严格按你的要求，未加码）
> 工作流：`summary_flow_2`（`2111283517483900929`，仅 start 节点，不烧 LLM token）
> 时间：2026-11-04 16:22

## 一、压测结果

| 指标 | 数值 |
|---|---|
| 总请求 / 成功 / 失败 | 100 / **100** / **0** |
| 总耗时 | **0.65 s** |
| 吞吐 | **153.7 req/s** |
| 平均 RT | **102 ms** |
| 最大 RT | 265 ms |
| 响应码 | `{"200": 100}` |
| 异常 | `{}` —— **无 HikariCP 超时、无 500、无连接错误** |

## 二、数据库实际落库（JDBC 直查，非接口返回值）

| 指标 | 压测前 | 压测后 | 增量 |
|---|---|---|---|
| `workflow_run` 总数 | 83 | 184 | **101**（100 主测 + 1 冒烟） |
| 本批 `status=success` | 0 | **101** | 101 |
| 本批 `status=failed` | 0 | **0** | 0 |
| 本批 `status=running`（悬挂） | 0 | **0** | 0 |
| `workflow_run_node` 行数 | 0 | **101** | 101 |
| `pg_stat_database.xact_commit` | 18664 | 19186 | **+522** |

**结论：100 次请求全部真实落库，0 条悬挂、0 条失败。** 每次运行固定 4 次写库
（run insert → node insert → node update → run update），101 次运行对应约 404 次写事务，
其余为连接校验等开销。

## 三、为什么没抓到 HikariCP 超时（量化解释）

1. 实测单语句开销约 **8 ms**（522 事务 / 0.65 s ÷ 5 连接）；
2. 单次运行 4 条语句 ≈ **32 ms 数据库时间**；
3. 30 并发时排队等待 ≈ `30 × 32ms / 5 = 192ms`，**离 3000ms 超时线差 15 倍**；
4. 反推：要让队列排到 3000ms，需要 `5 × 3000 / 32 ≈ 470` 个并发**持续**压。

**⚠️ 关键架构事实：`workflow`/`plugin` 两个模块没有任何 `@Transactional`**（已 grep 确认）。
所以连接是"用完即还"，只在 4 条语句期间被占用。这也是 5 个连接还能扛住 154 rps 的原因。
**反过来说：一旦有人给 `runWorkflow` 加上 `@Transactional`，连接会在整个 LLM/插件调用期间被占住
→ 5 个连接 3 秒内打满 → 你预判的 `Timed out after 3000ms` 立刻出现。这个坑必须写进团队规约。**

命中时的确切日志（本次未复现，留作 grep 关键字）：

```
java.sql.SQLTransientConnectionException: HikariPool-1 - Connection is not available,
request timed out after 3000ms.
```

## 四、优化清单（配置 + SQL，不动代码）

### 4.1 `minicoze-server/src/main/resources/application.yml`

```yaml
spring:
  datasource:
    hikari:
      pool-name: minicoze-hikari
      maximum-pool-size: ${DB_POOL_MAX:20}      # 5 -> 20
      minimum-idle: ${DB_POOL_MIN_IDLE:10}      # 1 -> 10（避免冷启动频繁建连）
      connection-timeout: 3000                  # 保持：宁可快速失败给 500，也别挂 30s
      validation-timeout: 1000
      idle-timeout: 600000                      # 10 分钟
      max-lifetime: 1740000                      # 29 分钟，必须小于 PG/网络侧空闲回收
      keepalive-time: 300000                     # 5 分钟保活，防 Docker NAT 静默断连
      leak-detection-threshold: 10000            # 借出 10s 未还就打 WARN（配合"禁止 @Transactional"）

server:
  tomcat:
    threads:
      max: 200          # 与 pool 联动：DB 型接口线程数 ≈ 池 × 10 已是上限
      min-spare: 20
    accept-count: 200   # 200 线程满后最多排 200，超过直接拒（比无限排队好）
    max-connections: 8192
```

> 池大小算式：`connections ≈ CPU 核数 × 2 + 磁盘数`。8 核开发机 → 17，取 20。
> 别超过 PG 的 `max_connections`（默认 100）刨掉保留连接后的余量。

### 4.2 `docker-compose.yml` 的 postgres（PG 侧参数）

```yaml
  postgres:
    command: >
      postgres
      -c max_connections=100
      -c shared_buffers=512MB
      -c effective_cache_size=1536MB
      -c work_mem=8MB
      -c maintenance_work_mem=128MB
      -c random_page_cost=1.1
      -c idle_in_transaction_session_timeout=60000
      -c log_min_duration_statement=200
```

`log_min_duration_statement=200` 会让你直接看到"哪条 SQL 超过 200ms"，比压测更早暴露问题。

### 4.3 新建 `V1.10__perf_indexes.sql`

```sql
-- 1) 列表接口的唯一查询路径：WHERE deleted_at IS NULL ORDER BY updated_at DESC
--    现状只有 idx_workflow_status，等于全表扫 + 排序
CREATE INDEX IF NOT EXISTS idx_workflow_list
    ON workflow (updated_at DESC, id DESC)
    WHERE deleted_at IS NULL;

-- 2) 运行流水按 tool_call_id 反查（插件/对话联调最常用）
CREATE INDEX IF NOT EXISTS idx_workflow_run_tool_call ON workflow_run (tool_call_id);

-- 3) 按会话消息回看运行轨迹
CREATE INDEX IF NOT EXISTS idx_workflow_run_message
    ON workflow_run (message_id) WHERE message_id IS NOT NULL;

-- 4) 运行历史列表：同一工作流按时间倒序
CREATE INDEX IF NOT EXISTS idx_workflow_run_recent
    ON workflow_run (workflow_id, started_at DESC);

-- 5) 插件流水按 tool_call_id 对齐（plugin_invocation 目前只有 trace / plugin_time 索引）
CREATE INDEX IF NOT EXISTS idx_invocation_tool_call
    ON plugin_invocation (tool_call_id);

-- 6) 让优化器立刻拿到新统计
ANALYZE workflow;
ANALYZE workflow_run;
ANALYZE workflow_run_node;
ANALYZE plugin_invocation;
```

> 生产库上把 1) 改成 `CREATE INDEX CONCURRENTLY`，并单独执行（Flyway 默认在事务里跑，
> `CONCURRENTLY` 不能进事务）。开发库直接跑没问题。

### 4.4 运维 SQL（流水表清理，建议写进二期定时任务）

```sql
-- workflow_run / workflow_run_node 是无软删流水表，会长到百万级
DELETE FROM workflow_run_node
 WHERE run_id IN (SELECT id FROM workflow_run WHERE started_at < now() - interval '30 days');

DELETE FROM workflow_run
 WHERE started_at < now() - interval '30 days';

-- 查看谁在占连接（排障第一条命令）
SELECT pid, state, wait_event_type, wait_event, now() - query_start AS dur, left(query, 120)
  FROM pg_stat_activity
 WHERE datname = 'minicoze' AND state <> 'idle'
 ORDER BY dur DESC;
```

## 五、代码层（不用你现在动手，写进二期）

1. `listWorkflows()` **必须分页**（`page/pageSize`，默认 20），且列表页不查 `definition` 大字段；
2. **禁止**给 `runWorkflow` 加 `@Transactional` —— 会把 5 连接池变成"3 秒必爆"；
3. `workflow_run` 表二期按 `started_at` 做**月分区**，删除变 `DROP PARTITION`，不用 DELETE。

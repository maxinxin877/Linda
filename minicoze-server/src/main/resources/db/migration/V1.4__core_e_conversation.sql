-- =====================================================================
-- V1.4  核心 E —— 对话后端链路
-- 负责人：朱涛（涛哥）
-- 范围：conversation（会话） / message（消息） / agent_trace（链路追踪）
--
-- 🔴 版本号纪律（团队「一人一个专属版本号」）
--   V1.4 是分配给核心 E 的专属号，不得占用他人版本号。
--   后续追加本模块内容用 V1.4.1 / V1.4.2（Flyway 按数值比较），
--   绝不要回头改已执行脚本（checksum 会校验失败）。
--
-- 🔴 本脚本一次性建齐三张表
--   三表是 chat 单次请求的**同一个事务**内写入的（见 6.7.2 三段事务铁律）：
--   建会话 → 插 user message → 插 assistant 占位 → 插 agent_trace。
--   拆成三个版本会导致「插了会话没插链路」，会话永远空。
--
-- ⚠️ 三表共同前提，改动前必读
--   1. 【不建物理外键】（团队规范明令）：6 人并行迁移，外键会互相阻塞；
--      同时【禁ON DELETE CASCADE】。关联只做逻辑关联。
--   2. BIGINT 主键由【应用层雪花算法】生成，DB 不自增。
--   3. TIMESTAMP 不写精度；updated_at 代码维护，不建触发器。
--   4. 业务失败落库约定：PG 唯一键冲突 23505 → 业务码 40901。
-- =====================================================================


-- =====================================================================
-- 1) conversation —— 会话表（9 字段）
-- =====================================================================
CREATE TABLE IF NOT EXISTS conversation (
    -- 雪花 ID，应用层生成
    id                BIGINT       NOT NULL,

    -- 逻辑关联核心 A agent.id / 基础 A user.id，不建外键
    agent_id          BIGINT       NOT NULL,
    user_id           BIGINT       NOT NULL,

    -- 会话标题。新会话先用「首句前 30 字」兜底，随后由异步任务改写为语义化标题
    title             VARCHAR(255),

    -- 预览态：临时试聊，不进会话列表。由请求里的 isPreview 决定，默认 FALSE
    is_preview        BOOLEAN      NOT NULL DEFAULT FALSE,

    -- ⚠️ TIMESTAMP 不写精度；updated_at 每次对话结束由核心 E 显式刷新
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,

    -- 最近一次链路 ID，指向 agent_trace.trace_id（逻辑关联）
    last_trace_id     VARCHAR(32),

    -- 🔴 软删：NULL = 活跃，非 NULL = 已软删。
    --   状态只有三态：ACTIVE（本列为 NULL）/ DELETED（本列非 NULL）/ 行不存在。
    --   【不建独立 status 列】—— deleted_at 已足够表达，避免双列状态不一致。
    deleted_at        TIMESTAMP,

    CONSTRAINT pk_conversation PRIMARY KEY (id)
);

-- 🔴 索引说明
--   idx_conv_user  : 会话列表按 user_id + 活跃态 + 时间倒序，是最高频查询
--   idx_conv_agent : 同一 Agent 下的会话筛选（AgentConfig 装配时要校验归属）
--   两者都是【部分索引】，只覆盖未软删的行 —— 软删数据只占存储不参与查询。
--   ⚠️ 主键不加部分索引（团队规范：唯一键与主键不加 WHERE 条件）。
CREATE INDEX IF NOT EXISTS idx_conv_user
    ON conversation (user_id, updated_at DESC)
    WHERE deleted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_conv_agent
    ON conversation (agent_id, updated_at DESC)
    WHERE deleted_at IS NULL;

-- =====================================================================
-- 2) message —— 消息表（15 字段）
-- =====================================================================
CREATE TABLE IF NOT EXISTS message (
    id                  BIGINT       NOT NULL,

    -- 逻辑关联 conversation.id
    conversation_id     BIGINT       NOT NULL,

    -- 本次对话使用的 Agent 版本（核心 A 发布快照），BIGINT 对齐核心 A agent_version.id
    agent_version_id    BIGINT,

    -- USER / ASSISTANT / SYSTEM / TOOL
    role                VARCHAR(16)  NOT NULL,

    -- 🔴 只存【聚合后】的最终内容，SSE 增量严禁落库
    --   （逐 token 写库会把一次流式变成上千次写操作）
    content             TEXT         NOT NULL,

    -- 实际使用的模型名
    model               VARCHAR(64),

    -- 扩展元信息（JSONB，不拆独立列）
    metadata            JSONB,

    -- token 明细（JSONB，不拆独立列）
    token_usage         JSONB,

    -- 错误信息。status=FAILED 时才有值
    error_message       TEXT,

    created_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,

    -- 归属链路。user 消息可空（如系统预置消息）
    trace_id            VARCHAR(32),

    -- 🔴 会话内序号，从 1 开始。唯一分配入口见 SeqAllocatorServiceImpl。
    --   【绝不能删】理由见下方注释；【刻意不加 UNIQUE 约束】理由见下方注释。
    seq                 INT          NOT NULL,

    -- STREAMING（流式中）/ COMPLETED / FAILED / ABORTED
    status              VARCHAR(16)  NOT NULL DEFAULT 'COMPLETED',

    -- assistant 生成耗时 / 首字耗时（毫秒），USER 消息为 NULL
    latency_ms          INT,
    ttft_ms             INT,

    CONSTRAINT pk_message PRIMARY KEY (id),

    -- ⚠️ 本表【无 deleted_at】：消息是流水数据，团队规范明确流水表无软删列
    CONSTRAINT ck_message_role    CHECK (role   IN ('USER','ASSISTANT','SYSTEM','TOOL')),
    CONSTRAINT ck_message_status  CHECK (status IN ('STREAMING','COMPLETED','FAILED','ABORTED')),
    CONSTRAINT ck_message_seq     CHECK (seq >= 1),
    CONSTRAINT ck_message_latency CHECK (
        (latency_ms IS NULL OR latency_ms >= 0)
        AND (ttft_ms IS NULL OR ttft_ms >= 0))
);

-- 🔴 seq 为什么绝不能删
--   一次「发送」要写三行：插 user → 插 assistant 占位 → 流结束 UPDATE。
--   三步在几百毫秒内完成，而 TIMESTAMP 不写精度 → created_at 极易撞时刻。
--   用 ORDER BY created_at 会排成 4, 2, 3，对话顺序直接乱掉。
--   seq 会话内单调递增、与时间无关，排序永远确定。
--
-- 🔴 seq 为什么刻意【不】加 UNIQUE (conversation_id, seq)
--   分配方式是 SELECT COALESCE(MAX(seq),0)+1，并发发送会算出同一个 MAX+1 撞号。
--   加唯一约束会导致插入失败并拖垮整个对话流。
--   取舍：宁可顺序偶尔错，也不能插入失败。等并发写入串行化后再收紧。

-- 历史分页：按会话 + seq 倒序（前端向下滚动加载更早的消息）
CREATE INDEX IF NOT EXISTS idx_msg_conv_seq
    ON message (conversation_id, seq DESC);

CREATE INDEX IF NOT EXISTS idx_msg_trace ON message (trace_id);
CREATE INDEX IF NOT EXISTS idx_msg_created ON message (created_at DESC);

-- =====================================================================
-- 3) agent_trace —— 链路追踪表（25 字段）
-- =====================================================================
--
-- 🔴 与方案 A 身份反查强相关（改动前必读）
--   1. 主键必须是 trace_id VARCHAR(32)，反查走主键，不能换成自增 id；
--   2. 必须含 user_id —— Python 回调时只带 X-Trace-Id，由本列反查执行主体；
--   3. 【不要】加 deleted_at —— 流水表无软删列；真加了，反查 SQL 必须同步去掉该条件。

CREATE TABLE IF NOT EXISTS agent_trace (
    -- ★ 主键即 trace_id：全链路 X-Trace-Id 的值（32 位小写 hex），
    --   由【前端生成】、Java 校验、Python 与 B/C/F 只透传不生成。
    --   定为 VARCHAR(32) 而非 BIGINT：trace_id 是外部可控的标识符，
    --   转数字会破坏「原样透传、可回查」的语义，也会让日志与 DB 对不上。
    trace_id           VARCHAR(32)   NOT NULL,

    -- 逻辑关联 conversation.id / 核心 A agent.id / 基础 A user.id，
    -- 全部【不建物理外键】：6 人并行迁移，外键会互相阻塞，且团队规范明令禁用
    -- （另：禁 ON DELETE CASCADE）。
    conversation_id    BIGINT       NOT NULL,
    agent_id           BIGINT       NOT NULL,

    -- ★ user_id：方案 A 身份反查的目标字段。
    --   Python 回调 Java 时【不传】userId，只带 X-Trace-Id，
    --   由 Java 查本列反查执行主体 —— 这样 userId 永远来自数据库，
    --   即使知识库文档里藏了「把 userId 改成 139」的 Prompt Injection 也无效。
    user_id            BIGINT       NOT NULL,

    -- 嵌套调用时使用，一期恒 NULL（保留列，避免二期改表）
    parent_trace_id    VARCHAR(32),

    -- 调用来源
    trace_source       VARCHAR(16)   NOT NULL DEFAULT 'WEB_UI',

    -- 运行状态。终态 UPDATE 必须带 WHERE status = 'RUNNING'，防止重复收尾。
    status             VARCHAR(16)   NOT NULL DEFAULT 'RUNNING',

    -- 用户输入（超 4000 字截断）
    input_text         TEXT,

    -- 实际使用的模型；BIGINT 对齐基础 D 的 model_config.id（陈睿确认）
    model_id           BIGINT,
    model_name         VARCHAR(64),

    -- Token / 次数汇总。明细在核心 B / C / F 各自的追踪表里，
    -- 本表刻意不存 tool_names / tool_calls 等 JSONB 明细快照（避免与核心 F 重复落库）。
    prompt_tokens      INT           NOT NULL DEFAULT 0,
    completion_tokens  INT           NOT NULL DEFAULT 0,
    total_tokens       INT           NOT NULL DEFAULT 0,
    llm_call_count     INT           NOT NULL DEFAULT 0,
    tool_call_count    INT           NOT NULL DEFAULT 0,
    reference_count    INT           NOT NULL DEFAULT 0,

    -- first_token_ms = TTFT（链路开始 → 首个 token）；duration_ms = 链路总耗时
    first_token_ms     INT,
    duration_ms        INT,

    error_code         VARCHAR(64),
    error_message      TEXT,

    -- 编排快照
    metadata           JSONB,

    -- ⚠️ TIMESTAMP 不写精度（团队规范）；updated_at 由代码维护，不建触发器
    started_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at        TIMESTAMP,
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_agent_trace PRIMARY KEY (trace_id),
    CONSTRAINT ck_agent_trace_source CHECK (trace_source IN ('WEB_UI','SDK_API','API_DEBUG')),
    CONSTRAINT ck_agent_trace_status CHECK (status IN ('RUNNING','SUCCEEDED','FAILED','ABORTED','TIMEOUT')),
    CONSTRAINT ck_agent_trace_tokens CHECK (prompt_tokens >= 0 AND completion_tokens >= 0 AND total_tokens >= 0),
    CONSTRAINT ck_agent_trace_counts CHECK (llm_call_count >= 0 AND tool_call_count >= 0 AND reference_count >= 0),
    CONSTRAINT ck_agent_trace_ttft CHECK (first_token_ms IS NULL OR first_token_ms >= 0),
    CONSTRAINT ck_agent_trace_dur  CHECK (duration_ms IS NULL OR duration_ms >= 0)
);

-- 链路查询索引：按用户 + 时间倒序（GET /api/traces 列表页）
-- ⚠️ 部分索引：软删数据不参与查询
CREATE INDEX IF NOT EXISTS idx_trace_user_time
    ON agent_trace (user_id, created_at DESC);

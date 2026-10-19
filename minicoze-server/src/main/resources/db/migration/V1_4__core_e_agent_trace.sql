-- =====================================================================
-- V1.4  核心 E —— 对话后端链路
-- 负责人：朱涛（涛哥）
-- 范围：agent_trace（链路追踪表）
--
-- 🔴 为什么本次只建 1 张表
--   conversation / message 两张表属于「对话落库」范畴（消息流式推送归核心 E，
--   落库与历史归基础 C），要等 C 的消息模型定稿后一并建，避免建了又改。
--   而 agent_trace 是本轮「全链路 trace_id + 方案 A 身份反查」的硬前置：
--   resolveByTraceId() 直接按主键查这张表反查 user_id，没有它 P0-4 无法联调。
--
-- 🔴 版本号纪律（团队「一人一个专属版本号」）
--   V1.4 是分配给核心 E 的专属号，不得占用他人版本号。
--   后续追加本模块内容用 V1.4.1 / V1.4.2（Flyway 按数值比较），
--   绝不要回头改已执行脚本（checksum 会校验失败）。
--
-- ⚠️ 反查（方案 A）依赖的前提，改动前必读
--   1. 主键必须是 trace_id VARCHAR(32) —— 反查要走主键，不能换成自增 id；
--   2. 必须含 user_id —— 这是反查的唯一目标字段；
--   3. 【不要】加 deleted_at —— 本表是流水表，团队规范明确流水表无软删列。
--      若将来加了，反查 SQL 必须同步去掉 deleted_at 条件，否则会拖垮内部回调。
-- =====================================================================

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

-- 🔴 刻意【不建】的索引与表，说明理由：
--   * 不建 idx_agent_trace_user_id —— 用户维度列表查询由核心 E 的
--     GET /api/traces 负责，届时按实际查询模式（如 user_id + created_at DESC）
--     单独提索引，避免现在建一个用不上的索引拖慢写入。
--   * 不建 idx_agent_trace_conversation_id —— 同上。
--   * 不建 agent_trace_step（JSONB metadata 够用）、message_tool_call（C/F 各自建表）。
--   * 业务失败落库约定：PG 唯一键冲突 23505 → 业务码 40901（重复提交）。

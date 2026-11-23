-- =============================================================================
-- V2.10.1  测评管理 —— 评测集 / 评估器 / 实验 / 报告
-- 版本归属：二期（V2.10 前缀，核心 D 测评模块专用）
--
-- 为什么分 6 张表而不是把得分塞进 JSONB：
--   实验报告要按「最差条目优先」排序、要按评估器汇总平均分，
--   JSONB 里取数组聚合在 PG 里能写但读起来非常绕，且没法走索引。
--
-- 🔴 快照是这组表的硬要求（对应接口文档 5.5 / 5.11）：
--   - 评测集删除后，历史实验的条目必须还能看到原文 → experiment_item 存 input 副本
--   - 评估器改名/改配置后，历史报告要能解释当时的分数 → score 行存 name/type/scoreRange 副本
--   所以下面几处"冗余字段"是有意的，不要当规范化问题清理掉。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. 评测集
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS api_eval_dataset (
    id          BIGINT       CONSTRAINT pk_eval_dataset PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    name        VARCHAR(64)  NOT NULL,
    description VARCHAR(500),
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at  TIMESTAMP
);

-- 列表按用户过滤 + 排除已删，走这条
CREATE INDEX IF NOT EXISTS idx_eval_dataset_user
    ON api_eval_dataset (user_id, deleted_at, created_at DESC);

COMMENT ON TABLE api_eval_dataset IS '评测集：一批测试数据，不绑定智能体（发起实验时才选）';
COMMENT ON COLUMN api_eval_dataset.id IS '雪花 ID，应用层生成（非自增）';
COMMENT ON COLUMN api_eval_dataset.user_id IS '归属用户；跨用户访问按不存在处理（返回 40400）';
COMMENT ON COLUMN api_eval_dataset.deleted_at IS '软删时间。手写软删不用 @TableLogic：测评集删除要级联条目但保留实验快照';

-- -----------------------------------------------------------------------------
-- 2. 评测集条目
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS api_eval_dataset_item (
    id              BIGINT  CONSTRAINT pk_eval_dataset_item PRIMARY KEY,
    dataset_id      BIGINT  NOT NULL,
    input           TEXT    NOT NULL,
    expected_output TEXT,
    remark          VARCHAR(500),
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at      TIMESTAMP

    -- 不建外键：与项目其余模块一致，级联由 service 控制（删评测集时连带软删条目）
);

CREATE INDEX IF NOT EXISTS idx_eval_item_dataset
    ON api_eval_dataset_item (dataset_id, deleted_at, id);

COMMENT ON TABLE api_eval_dataset_item IS '评测集条目：一条测试输入，可选预期输出';
COMMENT ON COLUMN api_eval_dataset_item.input IS '测试输入，执行时固定映射为 messages[0].content（单条 user 消息）';
COMMENT ON COLUMN api_eval_dataset_item.expected_output IS '预期输出，作评估器参考；为空时模型评估器替换为空串，代码评估器收到空串';

-- -----------------------------------------------------------------------------
-- 3. 评估器
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS api_eval_evaluator (
    id          BIGINT       CONSTRAINT pk_eval_evaluator PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    name        VARCHAR(64)  NOT NULL,
    type        VARCHAR(16)  NOT NULL,
    description VARCHAR(500),
    -- 按 type 结构不同：
    --   model: {modelId, prompt, scoreRange:{min,max}}
    --   code : {language, code, scoreRange:{min,max}}
    config      JSONB        NOT NULL,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at  TIMESTAMP,

    CONSTRAINT ck_eval_evaluator_type CHECK (type IN ('model', 'code'))
);

CREATE INDEX IF NOT EXISTS idx_eval_evaluator_user
    ON api_eval_evaluator (user_id, deleted_at, created_at DESC);

COMMENT ON TABLE api_eval_evaluator IS '评估器：给智能体回答打分的方式，模型评估或代码评估';
COMMENT ON COLUMN api_eval_evaluator.config IS 'JSONB，结构随 type 变化；含打分提示词或打分代码，列表接口不返回此列';

-- -----------------------------------------------------------------------------
-- 4. 实验
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS api_eval_experiment (
    id             BIGINT       CONSTRAINT pk_eval_experiment PRIMARY KEY,
    user_id        BIGINT       NOT NULL,
    dataset_id     BIGINT       NOT NULL,
    agent_id       BIGINT       NOT NULL,
    name           VARCHAR(128) NOT NULL,
    status         VARCHAR(16)  NOT NULL DEFAULT 'queued',

    -- 快照：源数据被删或改名后，报告仍能自解释
    dataset_name   VARCHAR(64),
    agent_name     VARCHAR(64),
    -- 发起时选中的评估器 ID，逗号分隔。存下来是必须的：
    -- 执行引擎是异步的，等它开跑时评估器可能已被删除，不能回表现查
    evaluator_ids  VARCHAR(1000) NOT NULL DEFAULT '',

    total_items    INTEGER      NOT NULL DEFAULT 0,
    scored_items   INTEGER      NOT NULL DEFAULT 0,
    failed_items   INTEGER      NOT NULL DEFAULT 0,
    -- 已按各评估器分数区间归一化到 0~1 的平均分；无有效分数时为空
    average_score  NUMERIC(6, 4),

    error_message  VARCHAR(500),
    started_at     TIMESTAMP,
    finished_at    TIMESTAMP,
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_eval_experiment_status
        CHECK (status IN ('queued', 'running', 'succeeded', 'failed', 'partial'))
);

CREATE INDEX IF NOT EXISTS idx_eval_experiment_user
    ON api_eval_experiment (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_eval_experiment_dataset
    ON api_eval_experiment (dataset_id);
CREATE INDEX IF NOT EXISTS idx_eval_experiment_agent
    ON api_eval_experiment (agent_id);
-- 前端 2 秒轮询未完成实验，只索引未终态的行
CREATE INDEX IF NOT EXISTS idx_eval_experiment_running
    ON api_eval_experiment (status) WHERE status IN ('queued', 'running');

COMMENT ON TABLE api_eval_experiment IS '实验：一个评测集 × 一个智能体 × 若干评估器，异步执行';
COMMENT ON COLUMN api_eval_experiment.agent_id IS '评测对象；发起时校验必须属于当前用户且已发布';
COMMENT ON COLUMN api_eval_experiment.average_score IS '所有评估器 × 所有条目的归一化平均分，0~1；四个计数口径见接口文档 5.14';
COMMENT ON COLUMN api_eval_experiment.status IS 'queued → running → succeeded / failed / partial；partial 表示部分条目执行失败';

-- -----------------------------------------------------------------------------
-- 5. 实验逐条结果
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS api_eval_experiment_item (
    id              BIGINT      CONSTRAINT pk_eval_experiment_item PRIMARY KEY,
    experiment_id   BIGINT      NOT NULL,
    -- 原条目 ID 只作溯源，源条目删除后不影响这里
    item_id         BIGINT,
    input           TEXT        NOT NULL,
    expected_output TEXT,
    actual_output   TEXT,
    status          VARCHAR(16) NOT NULL,

    duration_ms     INTEGER,
    tokens          INTEGER,
    error_code      VARCHAR(32),
    error_message   VARCHAR(500),
    created_at      TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_eval_exp_item_status CHECK (status IN ('scored', 'failed'))
);

CREATE INDEX IF NOT EXISTS idx_eval_exp_item_exp
    ON api_eval_experiment_item (experiment_id, id);

COMMENT ON TABLE api_eval_experiment_item IS '实验逐条结果：每个条目一行，含智能体实际回答与执行状态';
COMMENT ON COLUMN api_eval_experiment_item.item_id IS '来源条目 ID，仅用于追溯；条目被删后本行仍保留完整副本';
COMMENT ON COLUMN api_eval_experiment_item.status IS 'scored = 智能体调用成功；failed = 超时/上游失败，此时 error_code 有值';

-- -----------------------------------------------------------------------------
-- 6. 实验得分（逐条 × 逐评估器）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS api_eval_experiment_score (
    id                BIGINT      CONSTRAINT pk_eval_experiment_score PRIMARY KEY,
    experiment_id     BIGINT      NOT NULL,
    experiment_item_id BIGINT     NOT NULL,
    evaluator_id      BIGINT,
    status            VARCHAR(16) NOT NULL,

    -- 评估器快照：改名、改配置、删除都不影响历史报告的解释力
    evaluator_name    VARCHAR(64) NOT NULL,
    evaluator_type    VARCHAR(16) NOT NULL,
    score             NUMERIC(10, 4),
    score_min         NUMERIC(10, 4),
    score_max         NUMERIC(10, 4),
    reason            VARCHAR(1000),
    error_message     VARCHAR(500),
    created_at        TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_eval_exp_score_status CHECK (status IN ('scored', 'failed'))
);

CREATE INDEX IF NOT EXISTS idx_eval_score_exp
    ON api_eval_experiment_score (experiment_id);
CREATE INDEX IF NOT EXISTS idx_eval_score_item
    ON api_eval_experiment_score (experiment_item_id);

COMMENT ON TABLE api_eval_experiment_score IS '实验得分：条目 × 评估器 的笛卡尔积，一条一行';
COMMENT ON COLUMN api_eval_experiment_score.status IS 'scored = 该评估器对该条正常出分；failed = 该评估器这条执行出错，不影响其他评估器';
COMMENT ON COLUMN api_eval_experiment_score.evaluator_name IS '快照字段：评估器之后改名或删除，报告仍显示当时的名字';
COMMENT ON COLUMN api_eval_experiment_score.score IS '原始分（未归一化）。归一化到 0~1 用于汇总平均分';

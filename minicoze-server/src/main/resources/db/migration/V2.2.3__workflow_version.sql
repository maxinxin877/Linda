-- 工作流发布快照。
--
-- 为什么需要：workflow.definition 是「草稿」，编辑画布时会不停被覆盖。
-- Agent 调工作流时如果直接读草稿，用户改一个提示词、少挂一个插件，
-- 线上行为立刻就变了，而且没有回退手段。发布快照把每次「确认可用」的
-- 画布固化下来，Agent 始终跑最后一版发布内容，编辑器里怎么改都不影响线上。
--
-- 为什么不直接在 workflow 上加 definition_published：一次发布要能留多版，
-- 回溯「上周那版为什么对」需要历史；单列只能存最新一版。
--
-- 为什么不给 workflow_version 建 deleted_at：版本是不可变记录，
-- 要撤只能删掉工作流本身；版本表跟着 workflow 走，软删由外键语义兜底。

CREATE TABLE IF NOT EXISTS workflow_version (
    id BIGINT PRIMARY KEY,
    workflow_id BIGINT NOT NULL REFERENCES workflow (id),
    version_no INTEGER NOT NULL,
    definition JSONB NOT NULL,
    input_schema JSONB,
    publish_note VARCHAR(500),
    published_by BIGINT,
    published_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 同一工作流的版本号必须唯一：并发点两次「发布」时靠这条唯一索引兜底，
-- 冲突由业务层翻译成 DUPLICATE_SUBMIT，而不是让两个请求都成功却同号。
CREATE UNIQUE INDEX IF NOT EXISTS uk_workflow_version_no
    ON workflow_version (workflow_id, version_no);

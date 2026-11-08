-- V1.2.7__fix_workflow_created_by.sql
-- 模块：核心 C 工作流
-- 说明：补上 workflow.created_by 列。V1.2.6 是 0 字节空文件，实际什么都没执行。

-- 为什么需要这条迁移
-- V1.2.6__add_workflow_created_by.sql 是个 0 字节文件，Flyway 把它记录成 success=t，
-- 于是认为这一列已经加过，永远不会重跑。而代码侧（WorkflowEntity.createdBy、
-- WorkflowServiceImpl 的列表过滤 .eq(getCreatedBy, currentUserId)）早就在用它，
-- 结果任何用户打开工作流列表都直接 500：column "created_by" does not exist。
--
-- 不能改 V1.2.6：已执行脚本改内容会让 checksum 变，启动时 Flyway 直接 Validate failed。
-- 只能升版本号补一条。

ALTER TABLE workflow
    ADD COLUMN IF NOT EXISTS created_by BIGINT NOT NULL DEFAULT 0;

-- 存量数据保持 0，语义是「系统内置 / 归属未知」，与模型管理、文件模块的口径一致。
-- 列本身带 DEFAULT 0，所以上面这条 ALTER 会自动把存量行填成 0，不需要额外 UPDATE。
COMMENT ON COLUMN workflow.created_by IS
    '创建人用户 id。0 = 系统内置或归属未知（V1.2.6 遗漏迁移前产生的历史数据）';

-- 列表查询按 created_by 过滤，加索引避免随数据增长退化成全表扫。
-- 部分索引只覆盖未删除行，与 idx_workflow_list 的口径保持一致。
CREATE INDEX IF NOT EXISTS idx_workflow_created_by
    ON workflow (created_by, updated_at DESC)
    WHERE deleted_at IS NULL;

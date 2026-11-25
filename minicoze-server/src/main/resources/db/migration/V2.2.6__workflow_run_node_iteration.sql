-- 循环节点会把同一个循环体节点执行多轮，而 workflow_run_node 只有 node_id。
-- 不加这一列，查询侧只能看到同一个 node_id 出现多次，无法判断"这是第几轮"，
-- 报错信息也没法指出是第几次迭代挂的。可空：非循环节点不写这一列。
ALTER TABLE workflow_run_node ADD COLUMN IF NOT EXISTS iteration INTEGER;

COMMENT ON COLUMN workflow_run_node.iteration IS '循环体内的第几次迭代（1 开始）；非循环节点为 NULL';

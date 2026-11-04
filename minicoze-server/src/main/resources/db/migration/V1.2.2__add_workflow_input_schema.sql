-- 给workflow增加input_schema，JSONB，允许null；不传时业务层兜底{}
ALTER TABLE workflow ADD COLUMN input_schema JSONB;
COMMENT ON COLUMN workflow.input_schema IS '工作流入参 JSON Schema';

-- 1.10 知识库：库级默认检索参数 + 图标
--
-- default_top_k / default_score_threshold：库级默认检索参数，可空。
--   NULL = 继承全局默认（topK 5 / minScore 0.35），存量库无需回填，行为完全不变。
--   生效优先级：请求显式参数 > Agent 绑定行 > 库级 > 全局默认。
--
-- icon_type / icon_value：知识库图标。
--   icon_type ∈ {emoji, image}；icon_value 存 emoji 字符或图片 URL（不存 base64，避免撑爆列表接口）。
--   默认 'emoji' + '📘'，存量库走默认值即可。

ALTER TABLE knowledge_base
    ADD COLUMN IF NOT EXISTS default_top_k integer,
    ADD COLUMN IF NOT EXISTS default_score_threshold numeric,
    ADD COLUMN IF NOT EXISTS icon_type varchar(16) NOT NULL DEFAULT 'emoji',
    ADD COLUMN IF NOT EXISTS icon_value varchar(512) NOT NULL DEFAULT '📘';

-- 库级检索参数的取值范围（与运行时校验一致）
ALTER TABLE knowledge_base
    DROP CONSTRAINT IF EXISTS ck_kb_default_top_k;
ALTER TABLE knowledge_base
    ADD CONSTRAINT ck_kb_default_top_k
    CHECK (default_top_k IS NULL OR (default_top_k >= 1 AND default_top_k <= 20));

ALTER TABLE knowledge_base
    DROP CONSTRAINT IF EXISTS ck_kb_default_score_threshold;
ALTER TABLE knowledge_base
    ADD CONSTRAINT ck_kb_default_score_threshold
    CHECK (default_score_threshold IS NULL OR (default_score_threshold >= 0 AND default_score_threshold <= 1));

-- 图标类型只能是 emoji / image
ALTER TABLE knowledge_base
    DROP CONSTRAINT IF EXISTS ck_kb_icon_type;
ALTER TABLE knowledge_base
    ADD CONSTRAINT ck_kb_icon_type
    CHECK (icon_type IN ('emoji', 'image'));

-- 图标值长度上限（emoji 短、URL 有界）
ALTER TABLE knowledge_base
    DROP CONSTRAINT IF EXISTS ck_kb_icon_value;
ALTER TABLE knowledge_base
    ADD CONSTRAINT ck_kb_icon_value
    CHECK (char_length(icon_value) <= 512);

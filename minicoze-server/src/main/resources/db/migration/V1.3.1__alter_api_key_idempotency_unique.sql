-- 幂等键的作用域从「全局唯一」改成「每个用户唯一」
-- 原因：不同用户各自生成幂等键，全局唯一会互相干扰，且会导致回查串到别人的 Key
ALTER TABLE api_key DROP CONSTRAINT IF EXISTS uk_api_key_idempotency_key;

-- 部分索引：只索引真正带幂等键的行（大量 NULL 不入索引，体积更小）
CREATE UNIQUE INDEX IF NOT EXISTS uk_api_key_user_idem
    ON api_key (user_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

COMMENT ON COLUMN api_key.idempotency_key IS '创建接口的幂等键，(user_id, idempotency_key) 唯一；24h 内去重，命中回吐首次记录且 secret 为 null';

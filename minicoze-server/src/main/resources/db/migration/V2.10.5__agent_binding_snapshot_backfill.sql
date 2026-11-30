-- =============================================================================
-- V2.10.5__agent_binding_snapshot_backfill.sql
-- 模块：核心 A（发布一致性）　依据：V2.0.3 引入的绑定快照
--
-- 版本号说明：本脚本必须晚于 V2.2.3（workflow_version 建表）执行，
-- 否则全新库上查询 workflow_version 会失败。故用 V2.10.x 而不放在 V2.0.x。
-- =============================================================================
--
-- 为什么需要这个脚本：
--
-- V2.0.3 建了 agent_version_binding_snapshot，但**只建表不回填**。而
-- AgentServiceImpl.getRuntimeConfig 对非预览链路的要求是
-- 「binding_snapshot_complete 必须为 true，否则抛错」：
--
--     throw new BusinessException(INTERNAL_ERROR, "该发布版本缺少完整绑定快照，请重新发布 Agent");
--
-- 于是升级后所有「历史上已发布」的 Agent 在正式对话里立刻不可用，
-- 且该错误 httpStatus=500，前端只看到通用失败，用户完全不知道要重新发布。
--
-- 本脚本按发布时的同一套语义（AgentServiceImpl.captureBindingSnapshot）补一份
-- 快照，把手动「重新发布每个 Agent」这件事变成一次数据修复。
--
-- 已知近似：历史时刻的绑定集合并未留存，只能用**当前有效绑定**回填。
-- 对「自发布后没改过绑定」的 Agent 完全等价；改过的会拿到当前值而非当时值。
-- 这比「整个 Agent 不可用」更可接受，且与用户手动重新发布的结果一致
-- （重新发布同样是把当前绑定固化成新快照）。
--
-- 幂等：所有插入都带 NOT EXISTS 去重，UPDATE 只动 binding_snapshot_complete 为空的行。

-- 1) PLUGIN
INSERT INTO agent_version_binding_snapshot
    (id, agent_id, agent_version_id, resource_type, resource_id, resource_version,
     enabled, sort_order, top_k, score_threshold, config_json)
SELECT b.base + ROW_NUMBER() OVER (ORDER BY a.id, p.plugin_id),
       a.id, a.published_version_id, 'PLUGIN', p.plugin_id, NULL,
       COALESCE(p.enabled, TRUE), COALESCE(p.sort_order, 0), NULL, NULL, p.config_json
FROM agent a
JOIN agent_plugin_binding p ON p.agent_id = a.id AND p.deleted_at IS NULL
LEFT JOIN agent_config_snapshot s ON s.agent_version_id = a.published_version_id
CROSS JOIN (SELECT COALESCE(MAX(id), 1900000000000000000) AS base
            FROM agent_version_binding_snapshot) b
WHERE a.deleted_at IS NULL
  AND a.published_version_id IS NOT NULL
  AND COALESCE(s.binding_snapshot_complete, FALSE) = FALSE
  AND NOT EXISTS (SELECT 1 FROM agent_version_binding_snapshot x
                  WHERE x.agent_version_id = a.published_version_id
                    AND x.resource_type = 'PLUGIN'
                    AND x.resource_id = p.plugin_id);

-- 2) KNOWLEDGE_BASE
INSERT INTO agent_version_binding_snapshot
    (id, agent_id, agent_version_id, resource_type, resource_id, resource_version,
     enabled, sort_order, top_k, score_threshold, config_json)
SELECT b.base + ROW_NUMBER() OVER (ORDER BY a.id, k.knowledge_base_id),
       a.id, a.published_version_id, 'KNOWLEDGE_BASE', k.knowledge_base_id, NULL,
       COALESCE(k.enabled, TRUE), 0, k.top_k, k.score_threshold, NULL
FROM agent a
JOIN agent_kb_binding k ON k.agent_id = a.id AND k.deleted_at IS NULL
LEFT JOIN agent_config_snapshot s ON s.agent_version_id = a.published_version_id
CROSS JOIN (SELECT COALESCE(MAX(id), 1900000000000000000) AS base
            FROM agent_version_binding_snapshot) b
WHERE a.deleted_at IS NULL
  AND a.published_version_id IS NOT NULL
  AND COALESCE(s.binding_snapshot_complete, FALSE) = FALSE
  AND NOT EXISTS (SELECT 1 FROM agent_version_binding_snapshot x
                  WHERE x.agent_version_id = a.published_version_id
                    AND x.resource_type = 'KNOWLEDGE_BASE'
                    AND x.resource_id = k.knowledge_base_id);

-- 3) WORKFLOW（resource_version 取该工作流最新发布版本号，与发布时一致）
INSERT INTO agent_version_binding_snapshot
    (id, agent_id, agent_version_id, resource_type, resource_id, resource_version,
     enabled, sort_order, top_k, score_threshold, config_json)
SELECT b.base + ROW_NUMBER() OVER (ORDER BY a.id, w.workflow_id),
       a.id, a.published_version_id, 'WORKFLOW', w.workflow_id,
       (SELECT CAST(MAX(v.version_no) AS VARCHAR(64)) FROM workflow_version v
        WHERE v.workflow_id = w.workflow_id),
       COALESCE(w.enabled, TRUE), 0, NULL, NULL, w.config_json
FROM agent a
JOIN agent_workflow_binding w ON w.agent_id = a.id AND w.deleted_at IS NULL
LEFT JOIN agent_config_snapshot s ON s.agent_version_id = a.published_version_id
CROSS JOIN (SELECT COALESCE(MAX(id), 1900000000000000000) AS base
            FROM agent_version_binding_snapshot) b
WHERE a.deleted_at IS NULL
  AND a.published_version_id IS NOT NULL
  AND COALESCE(s.binding_snapshot_complete, FALSE) = FALSE
  AND NOT EXISTS (SELECT 1 FROM agent_version_binding_snapshot x
                  WHERE x.agent_version_id = a.published_version_id
                    AND x.resource_type = 'WORKFLOW'
                    AND x.resource_id = w.workflow_id);

-- 4) 标记快照完整
--    只补已存在 config snapshot 行的版本；没有 snapshot 行的属于「快照都缺」，
--    需要真正重新发布（本脚本不伪造 config 快照，避免写出与实际配置不符的记录）。
UPDATE agent_config_snapshot s
SET binding_snapshot_format = COALESCE(s.binding_snapshot_format, 1),
    binding_snapshot_complete = TRUE
WHERE COALESCE(s.binding_snapshot_complete, FALSE) = FALSE
  AND s.agent_version_id IN (
      SELECT a.published_version_id FROM agent a
      WHERE a.deleted_at IS NULL AND a.published_version_id IS NOT NULL);
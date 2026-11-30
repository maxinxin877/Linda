import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Modal,
  Button,
  Space,
  Typography,
  Select,
  InputNumber,
  Switch,
  Tag,
  Tooltip,
  Divider,
  Collapse,
} from 'antd';
import { DatabaseOutlined, DeleteOutlined, PlusOutlined, QuestionCircleOutlined, ReloadOutlined } from '@ant-design/icons';
import { message } from '@/utils/message';
import { ConfirmDelete } from '@/utils/confirm';
import EmptyState from '@/components/status/EmptyState';
import LoadingState from '@/components/status/LoadingState';
import ErrorState from '@/components/status/ErrorState';
import {
  listKnowledgeBases,
  type KnowledgeBaseItem,
} from '@/api/knowledge';
import {
  getKnowledgeBindings,
  saveKnowledgeBindings,
  type KnowledgeBindingItem,
  type ResourceBinding,
} from '@/api/agents';

const { Text } = Typography;

/** 单个绑定项的本地编辑态 */
interface EditableBinding extends KnowledgeBindingItem {
  /** 后端 bindId（已存在的绑定才有） */
  bindId?: string;
}

/** 召回条数上限与检索页的 topK 一致（后端 RetrieveTestDTO 允许 1~20） */
const TOPK_MAX = 20;

export interface KnowledgeBindingDrawerProps {
  agentId: string;
  open: boolean;
  onClose: () => void;
  /** 保存成功后回调，让外层刷新「已绑定 N 个」 */
  onSaved?: (count: number, revision?: string) => void;
}

/**
 * Agent 的知识库绑定面板。
 *
 * 后端契约（PUT /agents/{agentId}/knowledge-bases）是**全量覆盖**语义：
 * 传进来的 items 会覆盖旧列表，传空数组即清空全部绑定。
 * 所以这里必须维护完整列表后整体提交，不能只提交「新增的那几条」。
 *
 * 每项支持召回调参（后端 KnowledgeBindingItemDTO）：
 *   enabled         是否参与运行时召回
 *   topK            召回条数
 *   scoreThreshold  相似度阈值 0~1
 */
function KnowledgeBindingDrawer({
  agentId,
  open,
  onClose,
  onSaved,
}: KnowledgeBindingDrawerProps) {
  const [allKbs, setAllKbs] = useState<KnowledgeBaseItem[]>([]);
  const [bindings, setBindings] = useState<EditableBinding[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const [saving, setSaving] = useState(false);

  const load = useCallback(async () => {
    try {
      setLoading(true);
      setLoadFailed(false);
      // 一次拉全量：知识库列表单页上限 100，本地再筛
      const [kbPage, current] = await Promise.all([
        listKnowledgeBases({ page: 1, pageSize: 100 }),
        getKnowledgeBindings(agentId),
      ]);
      setAllKbs(kbPage?.list || []);
      const kbById = new Map((kbPage?.list || []).map((k) => [k.kbId, k]));
      setBindings(
        (current || []).map((b: ResourceBinding) => {
          // 未设值的绑定参数：留空即用库级生效值，不写死 5
          const kb = kbById.get(b.resourceId);
          return {
            bindId: b.bindId,
            knowledgeBaseId: b.resourceId,
            enabled: b.enabled !== false,
            // 保留后端真实值：null 表示继承知识库默认值，展示层再使用 effectiveTopK。
            topK: b.topK ?? undefined,
            scoreThreshold:
              b.scoreThreshold === null || b.scoreThreshold === undefined
                ? undefined
                : Number(b.scoreThreshold),
          };
        })
      );
    } catch (error) {
      console.error('获取知识库绑定失败', error);
      setLoadFailed(true);
    } finally {
      setLoading(false);
    }
  }, [agentId]);

  useEffect(() => {
    if (open) void load();
  }, [open, load]);

  const boundIds = useMemo(
    () => new Set(bindings.map((b) => b.knowledgeBaseId)),
    [bindings]
  );

  /** 还没绑定的库，供 Select 选择 */
  const availableOptions = useMemo(
    () =>
      allKbs
        .filter((kb) => !boundIds.has(kb.kbId))
        .map((kb) => ({
          value: kb.kbId,
          label: kb.name,
          title: kb.description || kb.name,
        })),
    [allKbs, boundIds]
  );

  const openKnowledgeManagement = () => {
    window.open('/app/knowledge', '_blank', 'noopener,noreferrer');
  };

  /**
   * 绑定项的展示信息。
   * ⚠️ 库里可能存在指向「已软删知识库」的陈旧绑定（历史数据）。
   *    运行时候选 SQL 有 kb.deleted_at IS NULL 过滤，不会误召回；
   *    但 UI 上不能把它当成普通空库展示，要让用户一眼看出「库已删除」。
   */
  const bindingMeta = useCallback(
    (kbId: string) => {
      const kb = allKbs.find((k) => k.kbId === kbId);
      if (kb) {
        return {
          name: kb.name,
          missing: false,
          empty: kb.documentCount === 0,
          docCount: kb.documentCount,
          // 库级生效值：用于提示「不填则用知识库默认」
          kbTopK: kb.effectiveTopK ?? 5,
          kbMinScore: kb.effectiveMinScore ?? 0.35,
          kbHasCustom:
            kb.defaultTopK !== null &&
            kb.defaultTopK !== undefined &&
            kb.defaultScoreThreshold !== null &&
            kb.defaultScoreThreshold !== undefined,
        };
      }
      return {
        name: `已删除的知识库 (${kbId})`,
        missing: true,
        empty: false,
        docCount: 0,
        kbTopK: 5,
        kbMinScore: 0.35,
        kbHasCustom: false,
      };
    },
    [allKbs]
  );

  const addBinding = (kbId: string) => {
    if (!kbId) return;
    setBindings((prev) =>
      prev.some((b) => b.knowledgeBaseId === kbId)
        ? prev
        : [
            ...prev,
            {
              knowledgeBaseId: kbId,
              enabled: true,
              topK: undefined,
              scoreThreshold: undefined,
            },
          ]
    );
  };

  const updateBinding = (kbId: string, patch: Partial<EditableBinding>) => {
    setBindings((prev) =>
      prev.map((b) => (b.knowledgeBaseId === kbId ? { ...b, ...patch } : b))
    );
  };

  const removeBinding = (kbId: string) => {
    ConfirmDelete(
      () => {
        setBindings((prev) => prev.filter((b) => b.knowledgeBaseId !== kbId));
        message.success('已移除绑定');
      },
      '确认移除该知识库？',
      '移除后该知识库不再参与这个 Agent 的检索召回，保存后生效。'
    );
  };

  const handleSave = async () => {
    // 全量提交：items 里每项都要有 knowledgeBaseId
    const items: KnowledgeBindingItem[] = bindings.map((b) => ({
      knowledgeBaseId: b.knowledgeBaseId,
      enabled: b.enabled !== false,
      ...(b.topK != null ? { topK: b.topK } : {}),
      // scoreThreshold 允许不传（后端是包装类型，可空）
      ...(b.scoreThreshold !== undefined
        ? { scoreThreshold: b.scoreThreshold }
        : {}),
    }));

    try {
      setSaving(true);
      const result = await saveKnowledgeBindings(agentId, items);
      message.success(result.changed === false ? '当前绑定未发生变化' : '绑定已保存到草稿，发布后生效');
      onSaved?.(items.length, result.revision);
      onClose();
    } catch (error) {
      // 业务错误码已由 request 拦截器统一提示
      console.error('保存知识库绑定失败', error);
    } finally {
      setSaving(false);
    }
  };

  const renderBinding = (b: EditableBinding) => {
    const meta = bindingMeta(b.knowledgeBaseId);
    return (
      <div className="knowledge-binding-panel-body">
        <div
          style={{
            display: 'flex',
            gap: 12,
            marginTop: 12,
            flexWrap: 'wrap',
          }}
        >
          <div>
            <Text type="secondary" style={{ fontSize: 12, display: 'block' }}>
              召回条数 <Tooltip title="每次检索最多返回的知识片段数量。留空时使用知识库默认值。"><QuestionCircleOutlined /></Tooltip>
            </Text>
            <InputNumber
              size="small"
              min={1}
              max={TOPK_MAX}
              disabled={meta.missing}
              value={b.topK}
              placeholder={`默认 ${meta.kbTopK}`}
              onChange={(v) =>
                updateBinding(b.knowledgeBaseId, {
                  topK: typeof v === 'number' ? v : undefined,
                })
              }
              style={{ width: 120, marginTop: 4 }}
            />
            <Button
              type="link"
              size="small"
              disabled={meta.missing || b.topK == null}
              onClick={() => updateBinding(b.knowledgeBaseId, { topK: undefined })}
              style={{ padding: 0, marginLeft: 8 }}
            >
              清空
            </Button>
          </div>
          <div>
            <Text type="secondary" style={{ fontSize: 12, display: 'block' }}>
              相似度阈值 <Tooltip title="用于筛选检索结果的相似度阈值。留空时使用知识库默认值。"><QuestionCircleOutlined /></Tooltip>
            </Text>
            <InputNumber
              size="small"
              min={0}
              max={1}
              step={0.05}
              placeholder={`默认 ${meta.kbMinScore}`}
              disabled={meta.missing}
              value={b.scoreThreshold}
              onChange={(v) =>
                updateBinding(b.knowledgeBaseId, {
                  scoreThreshold: typeof v === 'number' ? v : undefined,
                })
              }
              style={{ width: 120, marginTop: 4 }}
            />
          </div>
          <div style={{ flex: 1, minWidth: 160 }}>
            <Text
              type="secondary"
              style={{ fontSize: 12, display: 'block', marginTop: 8 }}
            >
              {meta.missing
                ? '该知识库已被删除，不会参与召回；移除这条绑定即可清理。'
                : `默认值：召回 ${meta.kbTopK} 条 / 阈值 ${meta.kbMinScore}${meta.kbHasCustom ? '（自定义）' : ''}`}
            </Text>
          </div>
        </div>
      </div>
    );
  };

  return (
    <Modal
      className="knowledge-binding-modal"
      title={<div className="knowledge-binding-modal-title"><span className="knowledge-binding-modal-icon"><DatabaseOutlined /></span><span><strong>知识库绑定</strong><small>已绑定 {bindings.length} 个知识库</small></span></div>}
      width={860}
      centered
      maskClosable={false}
      styles={{ body: { padding: 0 } }}
      open={open}
      onClose={onClose}
      destroyOnClose
      onCancel={onClose}
      footer={<div className="knowledge-binding-modal-footer"><Space><Button onClick={onClose}>取消</Button><Button type="primary" loading={saving} onClick={() => void handleSave()}>保存</Button></Space></div>}
    >
      <div className="knowledge-binding-modal-content">
      {loading ? (
        <LoadingState mode="card" />
      ) : loadFailed ? (
        <ErrorState type="network" onRetry={() => void load()} />
      ) : (
        <>
          <div className="knowledge-binding-add">
            <Text strong>添加知识库</Text>
            <div className="knowledge-binding-add-actions">
              {allKbs.length === 0 ? (
                <EmptyState
                  type="custom"
                  title="暂无可用知识库"
                  description="请先创建知识库，创建后刷新此列表即可绑定"
                  action={(
                    <Space>
                      <Button type="primary" icon={<PlusOutlined />} onClick={openKnowledgeManagement}>
                        创建知识库
                      </Button>
                      <Button icon={<ReloadOutlined />} onClick={() => void load()}>
                        刷新知识库列表
                      </Button>
                    </Space>
                  )}
                />
              ) : availableOptions.length === 0 ? (
                <div className="knowledge-binding-all-bound">
                  <Text type="secondary">所有可用知识库均已绑定</Text>
                  <Space size={4}>
                    <Button type="link" icon={<ReloadOutlined />} onClick={() => void load()}>刷新</Button>
                    <Button type="link" icon={<PlusOutlined />} onClick={openKnowledgeManagement}>新建知识库</Button>
                  </Space>
                </div>
              ) : (
                <Space.Compact className="knowledge-binding-add-row">
                  <Select showSearch placeholder="请选择要绑定的知识库" options={availableOptions} onChange={addBinding} value={null} optionFilterProp="label" />
                  <Button type="primary" disabled={availableOptions.length === 0}>添加</Button>
                  <Button aria-label="刷新知识库列表" icon={<ReloadOutlined />} onClick={() => void load()} />
                  <Button aria-label="新建知识库" icon={<PlusOutlined />} onClick={openKnowledgeManagement} />
                </Space.Compact>
              )}
            </div>
          </div>

          <Divider style={{ margin: '4px 0 16px' }} />

          {bindings.length === 0 ? (
            <EmptyState
              type="list"
              title="暂无绑定"
              description="还没有绑定任何知识库"
            />
          ) : (
            <Collapse className="knowledge-binding-collapse" defaultActiveKey={bindings[0] ? [bindings[0].knowledgeBaseId] : []} items={bindings.map((b) => { const meta = bindingMeta(b.knowledgeBaseId); return { key: b.knowledgeBaseId, label: <span className="knowledge-binding-collapse-label"><DatabaseOutlined /><Text ellipsis={{ tooltip: meta.name }}>{meta.name}</Text>{!meta.missing && <Tag>{meta.docCount} 文档</Tag>}</span>, extra: <span onClick={(event) => event.stopPropagation()}><Space size={8}><Tooltip title={meta.missing ? '知识库已删除，无法参与召回' : '停用后不参与召回'}><Switch size="small" disabled={meta.missing} checked={b.enabled !== false} onChange={(checked) => updateBinding(b.knowledgeBaseId, { enabled: checked })} /></Tooltip><Button type="link" danger size="small" icon={<DeleteOutlined />} onClick={() => removeBinding(b.knowledgeBaseId)}>移除</Button></Space></span>, children: renderBinding(b) }; })} />
          )}

        </>
      )}
      </div>
    </Modal>
  );
}

export default KnowledgeBindingDrawer;

import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Drawer,
  Button,
  Space,
  Typography,
  Select,
  InputNumber,
  Switch,
  Tag,
  Tooltip,
  Divider,
  theme,
} from 'antd';
import { DeleteOutlined } from '@ant-design/icons';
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
  onSaved?: (count: number) => void;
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
  const { token } = theme.useToken();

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
            topK: b.topK ?? kb?.effectiveTopK ?? 5,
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
              topK: 5,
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
      topK: b.topK ?? 5,
      // scoreThreshold 允许不传（后端是包装类型，可空）
      ...(b.scoreThreshold !== undefined
        ? { scoreThreshold: b.scoreThreshold }
        : {}),
    }));

    try {
      setSaving(true);
      await saveKnowledgeBindings(agentId, items);
      message.success('保存成功');
      onSaved?.(items.length);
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
      <div
        key={b.knowledgeBaseId}
        style={{
          border: `1px solid ${token.colorBorderSecondary}`,
          borderRadius: 12,
          padding: 16,
          marginBottom: 12,
        }}
      >
        <div
          style={{
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            gap: 12,
          }}
        >
          <Space size={8} style={{ minWidth: 0 }}>
            <Text strong ellipsis style={{ maxWidth: 260 }} title={meta.name}>
              {meta.name}
            </Text>
            {meta.missing ? (
              <Tag color="error">库已删除</Tag>
            ) : meta.empty ? (
              <Tag color="warning">无文档</Tag>
            ) : (
              <Tag>{meta.docCount} 文档</Tag>
            )}
            {b.enabled === false && <Tag color="error">已停用</Tag>}
          </Space>
          <Space size={4}>
            <Tooltip title={meta.missing ? '知识库已删除，无法参与召回' : '停用后不参与召回'}>
              <Switch
                size="small"
                disabled={meta.missing}
                checked={b.enabled !== false}
                onChange={(checked) =>
                  updateBinding(b.knowledgeBaseId, { enabled: checked })
                }
              />
            </Tooltip>
            <Button
              type="link"
              size="small"
              danger
              icon={<DeleteOutlined />}
              onClick={() => removeBinding(b.knowledgeBaseId)}
            >
              移除
            </Button>
          </Space>
        </div>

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
              召回条数
            </Text>
            <InputNumber
              size="small"
              min={1}
              max={TOPK_MAX}
              disabled={meta.missing}
              value={b.topK ?? meta.kbTopK}
              onChange={(v) =>
                updateBinding(b.knowledgeBaseId, {
                  topK: typeof v === 'number' ? v : meta.kbTopK,
                })
              }
              style={{ width: 120, marginTop: 4 }}
            />
          </div>
          <div>
            <Text type="secondary" style={{ fontSize: 12, display: 'block' }}>
              相似度阈值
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
            <Text type="secondary" style={{ fontSize: 12, display: 'block' }}>
              说明
            </Text>
            <Text
              type="secondary"
              style={{ fontSize: 12, display: 'block', marginTop: 8 }}
            >
              {meta.missing
                ? '该知识库已被删除，不会参与召回；移除这条绑定即可清理。'
                : `本知识库默认：召回 ${meta.kbTopK} 条 / 阈值 ${meta.kbMinScore}${
                    meta.kbHasCustom ? '（自定义）' : '（继承全局）'
                  }。这里的设置优先于库级默认，留空则用库级值`}
            </Text>
          </div>
        </div>
      </div>
    );
  };

  return (
    <Drawer
      title="知识库绑定"
      width={720}
      open={open}
      onClose={onClose}
      destroyOnClose
      extra={
        <Space>
          <Button onClick={onClose}>取消</Button>
          <Button
            type="primary"
            loading={saving}
            onClick={() => void handleSave()}
          >
            保存
          </Button>
        </Space>
      }
    >
      {loading ? (
        <LoadingState mode="card" />
      ) : loadFailed ? (
        <ErrorState type="network" onRetry={() => void load()} />
      ) : (
        <>
          <div style={{ marginBottom: 16 }}>
            <Text type="secondary" style={{ fontSize: 13, display: 'block' }}>
              选择要绑定到该 Agent 的知识库，并为每个库单独配置召回参数
            </Text>
            <Select
              showSearch
              placeholder="请选择要绑定的知识库"
              options={availableOptions}
              onChange={addBinding}
              value={null}
              style={{ width: '100%', marginTop: 8 }}
              notFoundContent="没有可绑定的知识库"
              optionFilterProp="label"
            />
          </div>

          <Divider style={{ margin: '4px 0 16px' }} />

          {bindings.length === 0 ? (
            <EmptyState
              type="list"
              title="暂无绑定"
              description="还没有绑定任何知识库"
            />
          ) : (
            <div>{bindings.map(renderBinding)}</div>
          )}

          {bindings.length > 0 && (
            <Text type="secondary" style={{ fontSize: 12 }}>
              已绑定 {bindings.length} 个知识库，保存后生效
            </Text>
          )}
        </>
      )}
    </Drawer>
  );
}

export default KnowledgeBindingDrawer;

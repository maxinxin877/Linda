// minicoze-web/src/pages/models/ModelsTab.tsx
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Button,
  Dropdown,
  Input,
  Segmented,
  Select,
  Space,
  Switch,
  Table,
  Tag,
  Tooltip,
  Typography
} from 'antd';
import { DownOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import type { MenuProps } from 'antd';
import EmptyState from '@/components/status/EmptyState';
import ErrorState from '@/components/status/ErrorState';
import ProviderLogo from '@/components/ProviderLogo';
import { confirmDelete } from '@/components/status/confirmDelete';
import { showSuccess } from '@/utils/message';
import { modelApi } from '@/api/model';
import { MODEL_TYPE_LABEL, MODEL_TYPE_TAG_COLOR } from '@/types/model';
import type {
  ModelConfig,
  ModelProbeResult,
  ModelProvider,
  ModelStatus,
  ModelType
} from '@/types/model';
import ModelFormDrawer from './ModelFormDrawer';
import ResetKeyModal from './ResetKeyModal';
import ProbeResultModal from './ProbeResultModal';
import '../../styles/models.css';

interface Props {
  providers: ModelProvider[];
}

const DEFAULT_PAGE_SIZE = 10;
/** 分组视图一次取满：否则同一个服务商会被分页切断，分组就名不副实 */
const CARD_VIEW_PAGE_SIZE = 100;

/** 统一时间展示：2026-10-15T10:00:00+08:00 → 2026-10-15 10:00:00 */
function formatTime(value?: string | null): string {
  if (!value) {
    return '-';
  }
  return value.replace('T', ' ').slice(0, 19);
}

const MODEL_TYPE_OPTIONS: { value: ModelType; label: string }[] = [
  { value: 'chat', label: MODEL_TYPE_LABEL.chat },
  { value: 'embedding', label: MODEL_TYPE_LABEL.embedding },
  { value: 'vision', label: MODEL_TYPE_LABEL.vision },
  { value: 'video', label: MODEL_TYPE_LABEL.video },
  { value: 'rerank', label: MODEL_TYPE_LABEL.rerank }
];

/**
 * 模型配置列表。
 *
 * <p>两种视图：**卡片（按服务商分组，默认）** 与 **表格**。分组视图能一眼看出
 * "这家服务商我接了哪些模型"，表格则适合横向比对 10 列字段；
 * 分组视图一次拉满 100 条（接口上限），超过时提示改用表格视图，避免出现
 * "同一服务商被分页切开"的假分组。
 */
export default function ModelsTab({ providers }: Props) {
  const [view, setView] = useState<'card' | 'table'>('card');
  const [keyword, setKeyword] = useState('');
  const [providerCode, setProviderCode] = useState<string | undefined>();
  const [status, setStatus] = useState<ModelStatus | undefined>();
  const [modelType, setModelType] = useState<ModelType | undefined>();
  const [onlyAvailable, setOnlyAvailable] = useState(false);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(DEFAULT_PAGE_SIZE);

  const [list, setList] = useState<ModelConfig[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [failed, setFailed] = useState(false);

  /** 折叠的分组（默认全部展开） */
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());

  const [formOpen, setFormOpen] = useState(false);
  const [formMode, setFormMode] = useState<'create' | 'edit'>('create');
  const [editing, setEditing] = useState<ModelConfig | null>(null);
  const [resetTarget, setResetTarget] = useState<ModelConfig | null>(null);
  const [probeTarget, setProbeTarget] = useState<ModelConfig | null>(null);
  const [probeResult, setProbeResult] = useState<ModelProbeResult | null>(null);
  const [testingId, setTestingId] = useState<string | null>(null);

  const isCardView = view === 'card';

  const load = useCallback(async () => {
    setLoading(true);
    setFailed(false);
    try {
      const data = await modelApi.listModels({
        keyword: keyword.trim() || undefined,
        providerCode,
        status,
        modelType,
        onlyAvailable: onlyAvailable || undefined,
        page: isCardView ? 1 : page,
        pageSize: isCardView ? CARD_VIEW_PAGE_SIZE : pageSize
      });
      setList(data.list ?? []);
      setTotal(data.total ?? 0);
    } catch {
      setFailed(true);
    } finally {
      setLoading(false);
    }
  }, [keyword, providerCode, status, modelType, onlyAvailable, page, pageSize, isCardView]);

  useEffect(() => {
    void load();
  }, [load]);

  /** 条件变化时回到第一页，避免"筛完停在第 3 页空白" */
  const resetToFirstPage = () => setPage(1);

  /** 按服务商分组：内置/自定义服务商的顺序跟随 providers，未知编码排在最后 */
  const groups = useMemo(() => {
    const byCode = new Map<string, ModelConfig[]>();
    list.forEach((item) => {
      const bucket = byCode.get(item.providerCode);
      if (bucket) {
        bucket.push(item);
      } else {
        byCode.set(item.providerCode, [item]);
      }
    });

    const result: { code: string; name: string; icon?: string | null; items: ModelConfig[] }[] = [];
    providers.forEach((provider) => {
      const items = byCode.get(provider.code);
      if (items?.length) {
        result.push({ code: provider.code, name: provider.name, icon: provider.icon, items });
        byCode.delete(provider.code);
      }
    });
    byCode.forEach((items, code) => {
      result.push({ code, name: items[0]?.providerName || code, items });
    });
    return result;
  }, [list, providers]);

  const openCreate = () => {
    setEditing(null);
    setFormMode('create');
    setFormOpen(true);
  };

  const openEdit = (record: ModelConfig) => {
    setEditing(record);
    setFormMode('edit');
    setFormOpen(true);
  };

  const toggleStatus = async (record: ModelConfig) => {
    const next: ModelStatus = record.status === 'active' ? 'disabled' : 'active';
    try {
      await modelApi.updateModelStatus(record.id, next);
      showSuccess(next === 'active' ? '启用成功' : '停用成功');
      void load();
    } catch {
      // 错误提示由 request 拦截器统一处理
    }
  };

  const remove = (record: ModelConfig) => {
    confirmDelete({
      title: '确认删除模型？',
      content: `「${record.name}」删除后不可恢复；删除后该名称可以重新使用（被 Agent 引用时无法删除）。`,
      onOk: async () => {
        await modelApi.deleteModel(record.id);
        void load();
      }
    });
  };

  const probe = async (record: ModelConfig) => {
    setTestingId(record.id);
    try {
      const result = await modelApi.probeModel(record.id);
      setProbeTarget(record);
      setProbeResult(result);
    } catch {
      // 频控 / 越权等由拦截器提示
    } finally {
      setTestingId(null);
    }
  };

  const toggleGroup = (code: string) => {
    setCollapsed((prev) => {
      const next = new Set(prev);
      if (next.has(code)) {
        next.delete(code);
      } else {
        next.add(code);
      }
      return next;
    });
  };

  const moreMenu = (record: ModelConfig): MenuProps => ({
    items: [
      { key: 'toggle', label: record.status === 'active' ? '停用' : '启用' },
      { key: 'resetKey', label: '重置 Key' },
      { key: 'delete', label: '删除', danger: true }
    ],
    onClick: ({ key }) => {
      if (key === 'toggle') {
        void toggleStatus(record);
      } else if (key === 'resetKey') {
        setResetTarget(record);
      } else if (key === 'delete') {
        remove(record);
      }
    }
  });

  const typeTag = (type: ModelType) => (
    <Tag color={MODEL_TYPE_TAG_COLOR[type]}>{MODEL_TYPE_LABEL[type] ?? type}</Tag>
  );

  /** 视频生成没有同步探活端点：按钮禁用并说明原因，而不是让用户点出一个"上游 404" */
  const probeButton = (record: ModelConfig) => {
    const unsupported = record.modelType === 'video' || record.modelType === 'rerank';
    const button = (
      <Button
        type="link"
        size="small"
        disabled={unsupported}
        loading={testingId === record.id}
        onClick={() => void probe(record)}
      >
        测试
      </Button>
    );
    return unsupported ? (
      <Tooltip title="视频生成走异步任务接口，暂不支持一键探活">{button}</Tooltip>
    ) : (
      button
    );
  };

  const columns: ColumnsType<ModelConfig> = [
    {
      title: '模型名称',
      dataIndex: 'name',
      width: 200,
      render: (name: string, record) => (
        <Space direction="vertical" size={0}>
          <Typography.Text strong>{name}</Typography.Text>
          {record.remark ? (
            <Tooltip title={record.remark}>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                {record.remark}
              </Typography.Text>
            </Tooltip>
          ) : null}
        </Space>
      )
    },
    {
      title: '服务商',
      dataIndex: 'providerName',
      width: 190,
      render: (providerName: string | null, record) => (
        <Space size={8}>
          <ProviderLogo
            code={record.providerCode}
            icon={providers.find((item) => item.code === record.providerCode)?.icon}
            size={18}
          />
          <Tooltip title={record.providerCode}>
            <span>{providerName || record.providerCode}</span>
          </Tooltip>
        </Space>
      )
    },
    {
      title: '模型标识',
      dataIndex: 'modelName',
      width: 180,
      render: (modelName: string) => <Typography.Text code>{modelName}</Typography.Text>
    },
    {
      title: '类型',
      dataIndex: 'modelType',
      width: 100,
      render: (type: ModelType) => typeTag(type)
    },
    {
      title: '维度',
      dataIndex: 'embeddingDim',
      width: 80,
      render: (dim?: number | null) => (dim ? String(dim) : '-')
    },
    {
      title: 'Base URL',
      dataIndex: 'baseUrl',
      width: 240,
      ellipsis: true,
      render: (baseUrl?: string | null) => {
        const text = baseUrl || '继承服务商';
        return (
          <Tooltip title={text}>
            <Typography.Text type={baseUrl ? undefined : 'secondary'}>{text}</Typography.Text>
          </Tooltip>
        );
      }
    },
    {
      title: 'API Key',
      dataIndex: 'apiKeyPrefix',
      width: 120,
      render: (prefix: string) => <Typography.Text code>{prefix}</Typography.Text>
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 90,
      render: (value: ModelStatus) =>
        value === 'active' ? <Tag color="success">启用</Tag> : <Tag>停用</Tag>
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 170,
      render: (value: string) => formatTime(value)
    },
    {
      title: '操作',
      key: 'actions',
      width: 170,
      fixed: 'right',
      render: (_: unknown, record) => (
        <Space size={4}>
          {probeButton(record)}
          <Button type="link" size="small" onClick={() => openEdit(record)}>
            编辑
          </Button>
          <Dropdown trigger={['click']} menu={moreMenu(record)}>
            <Button type="link" size="small">
              更多
            </Button>
          </Dropdown>
        </Space>
      )
    }
  ];

  if (failed && list.length === 0) {
    return <ErrorState type="network" onRetry={() => void load()} />;
  }

  const providerOptions = providers.map((item) => ({
    value: item.code,
    label: item.status === 'active' ? item.name : `${item.name}（已停用）`
  }));

  const emptyState = (
    <EmptyState
      type="list"
      description="还没有模型配置，先添加一个可调用的大模型"
      action={<Button onClick={openCreate}>新建模型</Button>}
    />
  );

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Space wrap size={12}>
        <Input.Search
          allowClear
          placeholder="搜索模型名称或标识"
          style={{ width: 240 }}
          value={keyword}
          onChange={(event) => setKeyword(event.target.value)}
          onSearch={() => {
            resetToFirstPage();
            void load();
          }}
        />
        <Select
          allowClear
          placeholder="服务商"
          style={{ width: 180 }}
          value={providerCode}
          options={providerOptions}
          onChange={(value) => {
            setProviderCode(value);
            resetToFirstPage();
          }}
        />
        <Select
          allowClear
          placeholder="状态"
          style={{ width: 120 }}
          value={status}
          options={[
            { value: 'active', label: '启用' },
            { value: 'disabled', label: '停用' }
          ]}
          onChange={(value) => {
            setStatus(value as ModelStatus | undefined);
            resetToFirstPage();
          }}
        />
        <Select
          allowClear
          placeholder="类型"
          style={{ width: 120 }}
          value={modelType}
          options={MODEL_TYPE_OPTIONS}
          onChange={(value) => {
            setModelType(value as ModelType | undefined);
            resetToFirstPage();
          }}
        />
        <Space size={8}>
          <Switch
            checked={onlyAvailable}
            onChange={(checked) => {
              setOnlyAvailable(checked);
              resetToFirstPage();
            }}
          />
          <Typography.Text>仅看可用</Typography.Text>
        </Space>
        <Segmented
          value={view}
          onChange={(value) => setView(value as 'card' | 'table')}
          options={[
            { value: 'card', label: '按服务商' },
            { value: 'table', label: '表格' }
          ]}
        />
        <Button type="primary" onClick={openCreate}>
          新建模型
        </Button>
      </Space>

      {isCardView ? (
        <div className="model-groups" aria-busy={loading}>
          {groups.length === 0 && !loading ? emptyState : null}
          {isCardView && total > list.length ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              分组视图最多展示 {CARD_VIEW_PAGE_SIZE} 条（当前匹配 {total} 条），
              其余请切到「表格」查看。
            </Typography.Text>
          ) : null}
          {groups.map((group) => {
            const open = !collapsed.has(group.code);
            return (
              <section className="model-group" key={group.code}>
                <button
                  type="button"
                  className="model-group__head"
                  onClick={() => toggleGroup(group.code)}
                  aria-expanded={open}
                >
                  {/* 三栏网格（1fr auto 1fr）：中间那栏才是几何中心，左右两栏等宽 */}
                  <span className="model-group__side" />
                  <span className="model-group__center">
                    <ProviderLogo code={group.code} icon={group.icon} size={20} />
                    <span className="model-group__name">{group.name}</span>
                  </span>
                  <span className="model-group__side">
                    <span className="model-group__count">{group.items.length} 个模型</span>
                    <DownOutlined
                      className="model-group__caret"
                      style={{ transform: open ? undefined : 'rotate(-90deg)' }}
                    />
                  </span>
                </button>
                {open ? (
                  <div className="model-cards">
                    {group.items.map((record) => (
                      <article className="model-card" key={record.id}>
                        <div className="model-card__top">
                          <div className="model-card__title">
                            <span
                              className={`model-card__dot model-card__dot--${record.status}`}
                              aria-hidden="true"
                            />
                            <Typography.Text strong ellipsis>
                              {record.name}
                            </Typography.Text>
                            {typeTag(record.modelType)}
                            {record.status === 'active' ? null : <Tag>已停用</Tag>}
                          </div>
                          <div className="model-card__actions">
                            {probeButton(record)}
                            <Button type="link" size="small" onClick={() => openEdit(record)}>
                              编辑
                            </Button>
                            <Dropdown trigger={['click']} menu={moreMenu(record)}>
                              <Button type="link" size="small">
                                更多
                              </Button>
                            </Dropdown>
                          </div>
                        </div>
                        <Typography.Text code className="model-card__model-name">
                          {record.modelName}
                        </Typography.Text>
                        <div className="model-card__meta">
                          <span>Key {record.apiKeyPrefix}</span>
                          <span className="model-card__sep">·</span>
                          <Tooltip title={record.baseUrl || '继承服务商默认地址'}>
                            <span className="model-card__url">
                              {record.baseUrl || '继承服务商'}
                            </span>
                          </Tooltip>
                          {record.embeddingDim ? (
                            <>
                              <span className="model-card__sep">·</span>
                              <span>{record.embeddingDim} 维</span>
                            </>
                          ) : null}
                        </div>
                      </article>
                    ))}
                  </div>
                ) : null}
              </section>
            );
          })}
        </div>
      ) : (
        <Table<ModelConfig>
          rowKey="id"
          columns={columns}
          dataSource={list}
          loading={loading}
          scroll={{ x: 1500 }}
          locale={{ emptyText: keyword ? <EmptyState type="search" /> : emptyState }}
          pagination={{
            current: page,
            pageSize,
            total,
            showSizeChanger: true,
            pageSizeOptions: ['10', '20', '50'],
            showTotal: (count) => `共 ${count} 条`,
            onChange: (nextPage, nextSize) => {
              setPage(nextPage);
              setPageSize(nextSize);
            }
          }}
        />
      )}

      <ModelFormDrawer
        open={formOpen}
        mode={formMode}
        record={editing}
        providers={providers}
        onClose={() => setFormOpen(false)}
        onSaved={() => {
          setFormOpen(false);
          void load();
        }}
      />

      <ResetKeyModal
        open={Boolean(resetTarget)}
        record={resetTarget}
        onClose={() => setResetTarget(null)}
        onSaved={() => {
          setResetTarget(null);
          void load();
        }}
      />

      <ProbeResultModal
        open={Boolean(probeResult)}
        target={probeTarget}
        result={probeResult}
        onClose={() => {
          setProbeResult(null);
          setProbeTarget(null);
        }}
      />
    </Space>
  );
}
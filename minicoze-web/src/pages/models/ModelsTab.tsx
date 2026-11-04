// minicoze-web/src/pages/models/ModelsTab.tsx
import { useCallback, useEffect, useState } from 'react';
import {
  Button,
  Dropdown,
  Input,
  Select,
  Space,
  Switch,
  Table,
  Tag,
  Tooltip,
  Typography
} from 'antd';
import type { MenuProps } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import EmptyState from '@/components/status/EmptyState';
import ErrorState from '@/components/status/ErrorState';
import { confirmDelete } from '@/components/status/confirmDelete';
import { showSuccess } from '@/utils/message';
import { modelApi } from '@/api/model';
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

interface Props {
  providers: ModelProvider[];
}

const DEFAULT_PAGE_SIZE = 10;

/** 统一时间展示：2026-10-15T10:00:00+08:00 → 2026-10-15 10:00:00 */
function formatTime(value?: string | null): string {
  if (!value) {
    return '-';
  }
  return value.replace('T', ' ').slice(0, 19);
}

export default function ModelsTab({ providers }: Props) {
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

  const [formOpen, setFormOpen] = useState(false);
  const [formMode, setFormMode] = useState<'create' | 'edit'>('create');
  const [editing, setEditing] = useState<ModelConfig | null>(null);
  const [resetTarget, setResetTarget] = useState<ModelConfig | null>(null);
  const [probeTarget, setProbeTarget] = useState<ModelConfig | null>(null);
  const [probeResult, setProbeResult] = useState<ModelProbeResult | null>(null);
  const [testingId, setTestingId] = useState<string | null>(null);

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
        page,
        pageSize
      });
      setList(data.list ?? []);
      setTotal(data.total ?? 0);
    } catch {
      setFailed(true);
    } finally {
      setLoading(false);
    }
  }, [keyword, providerCode, status, modelType, onlyAvailable, page, pageSize]);

  useEffect(() => {
    void load();
  }, [load]);

  /** 条件变化时回到第一页，避免"筛完停在第 3 页空白" */
  const resetToFirstPage = () => setPage(1);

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
      content: `「${record.name}」删除后不可恢复；软删后名称仍被占用，不能复用。`,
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
      width: 160,
      render: (providerName: string | null, record) => (
        <Tooltip title={record.providerCode}>
          <span>{providerName || record.providerCode}</span>
        </Tooltip>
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
      width: 90,
      render: (type: ModelType) =>
        type === 'embedding' ? <Tag>向量</Tag> : <Tag color="processing">对话</Tag>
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
          <Button
            type="link"
            size="small"
            loading={testingId === record.id}
            onClick={() => void probe(record)}
          >
            测试
          </Button>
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
          options={[
            { value: 'chat', label: '对话' },
            { value: 'embedding', label: '向量' }
          ]}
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
        <Button type="primary" onClick={openCreate}>
          新建模型
        </Button>
      </Space>

      <Table<ModelConfig>
        rowKey="id"
        columns={columns}
        dataSource={list}
        loading={loading}
        scroll={{ x: 1500 }}
        locale={{
          emptyText: keyword ? (
            <EmptyState type="search" />
          ) : (
            <EmptyState
              type="list"
              description="还没有模型配置，先添加一个可调用的大模型"
              action={<Button onClick={openCreate}>新建模型</Button>}
            />
          )
        }}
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

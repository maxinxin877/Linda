// minicoze-web/src/pages/models/ProvidersTab.tsx
import { useMemo, useState } from 'react';
import { Button, Input, Space, Table, Tag, Tooltip, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import EmptyState from '@/components/status/EmptyState';
import ErrorState from '@/components/status/ErrorState';
import { confirmDelete } from '@/components/status/confirmDelete';
import { modelApi } from '@/api/model';
import ProviderLogo from '@/components/ProviderLogo';
import type { ModelProvider } from '@/types/model';
import ProviderFormModal from './ProviderFormModal';

interface Props {
  providers: ModelProvider[];
  loading: boolean;
  failed: boolean;
  reloadProviders: () => void;
}

function formatTime(value?: string | null): string {
  if (!value) {
    return '-';
  }
  return value.replace('T', ' ').slice(0, 19);
}

/**
 * 服务商列表：内置 5 家只读（DeepSeek / Kimi / 通义千问 / 硅基流动 / 火山引擎），自定义服务商可维护。
 *
 * <p>出参不含任何密钥字段；内置服务商由系统维护（后端 44008）。
 */
export default function ProvidersTab({ providers, loading, failed, reloadProviders }: Props) {
  const [keyword, setKeyword] = useState('');
  const [modalOpen, setModalOpen] = useState(false);
  const [modalMode, setModalMode] = useState<'create' | 'edit'>('create');
  const [editing, setEditing] = useState<ModelProvider | null>(null);

  const filtered = useMemo(() => {
    const kw = keyword.trim().toLowerCase();
    if (!kw) {
      return providers;
    }
    return providers.filter(
      (item) =>
        item.name.toLowerCase().includes(kw) || item.code.toLowerCase().includes(kw)
    );
  }, [providers, keyword]);

  const openCreate = () => {
    setEditing(null);
    setModalMode('create');
    setModalOpen(true);
  };

  const openEdit = (record: ModelProvider) => {
    setEditing(record);
    setModalMode('edit');
    setModalOpen(true);
  };

  const remove = (record: ModelProvider) => {
    confirmDelete({
      title: '确认删除服务商？',
      content: `「${record.name}」删除后不可恢复；其下若还有模型，将无法删除。`,
      onOk: async () => {
        await modelApi.deleteProvider(record.id);
        reloadProviders();
      }
    });
  };

  const columns: ColumnsType<ModelProvider> = [
    {
      title: '服务商名称',
      dataIndex: 'name',
      width: 220,
      render: (name: string, record) => (
        <Space direction="vertical" size={0}>
          <Space size={8}>
            <ProviderLogo code={record.code} icon={record.icon} size={20} />
            <Typography.Text strong>{name}</Typography.Text>
          </Space>
          {record.description ? (
            <Tooltip title={record.description}>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                {record.description}
              </Typography.Text>
            </Tooltip>
          ) : null}
        </Space>
      )
    },
    {
      title: '编码',
      dataIndex: 'code',
      width: 140,
      render: (code: string) => <Typography.Text code>{code}</Typography.Text>
    },
    {
      title: '协议',
      dataIndex: 'protocol',
      width: 100,
      render: (protocol: string) => <Tag>{protocol}</Tag>
    },
    {
      title: 'Base URL',
      dataIndex: 'baseUrl',
      width: 280,
      ellipsis: true,
      render: (baseUrl: string) => (
        <Tooltip title={baseUrl}>
          <span>{baseUrl}</span>
        </Tooltip>
      )
    },
    {
      title: '来源',
      dataIndex: 'isBuiltin',
      width: 110,
      render: (isBuiltin: boolean) =>
        isBuiltin ? <Tag color="warning">系统内置</Tag> : <Tag color="processing">自定义</Tag>
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 90,
      render: (status: string) =>
        status === 'active' ? <Tag color="success">启用</Tag> : <Tag>停用</Tag>
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 170,
      render: (value: string) => formatTime(value)
    },
    {
      title: '操作',
      key: 'actions',
      width: 140,
      fixed: 'right',
      render: (_: unknown, record) =>
        record.isBuiltin ? (
          <Tooltip title="内置服务商由系统维护，不可修改或删除">
            <Button type="link" size="small" disabled>
              只读
            </Button>
          </Tooltip>
        ) : (
          <Space size={4}>
            <Button type="link" size="small" onClick={() => openEdit(record)}>
              编辑
            </Button>
            <Button type="link" size="small" danger onClick={() => remove(record)}>
              删除
            </Button>
          </Space>
        )
    }
  ];

  if (failed && providers.length === 0) {
    return <ErrorState type="network" onRetry={reloadProviders} />;
  }

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Space wrap size={12}>
        <Input.Search
          allowClear
          placeholder="搜索服务商名称或编码"
          style={{ width: 240 }}
          value={keyword}
          onChange={(event) => setKeyword(event.target.value)}
        />
        <Button type="primary" onClick={openCreate}>
          新建服务商
        </Button>
      </Space>

      <Table<ModelProvider>
        rowKey="id"
        columns={columns}
        dataSource={filtered}
        loading={loading}
        scroll={{ x: 1280 }}
        locale={{
          emptyText: keyword ? (
            <EmptyState type="search" />
          ) : (
            <EmptyState
              type="list"
              description="还没有服务商；系统已内置 DeepSeek / Kimi / 通义千问 / 硅基流动 / 火山引擎"
              action={<Button onClick={openCreate}>新建服务商</Button>}
            />
          )
        }}
        pagination={{
          pageSize: 10,
          showSizeChanger: true,
          pageSizeOptions: ['10', '20', '50'],
          showTotal: (count) => `共 ${count} 条`
        }}
      />

      <ProviderFormModal
        open={modalOpen}
        mode={modalMode}
        record={editing}
        onClose={() => setModalOpen(false)}
        onSaved={() => {
          setModalOpen(false);
          reloadProviders();
        }}
      />
    </Space>
  );
}

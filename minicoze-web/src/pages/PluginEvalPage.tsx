// minicoze-web/src/pages/PluginEvalPage.tsx
import { useEffect, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button, Select, Space, Table, Tag, Typography, theme } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { ArrowLeftOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { listPlugins } from '../api/plugin';
import type { PluginVO } from '../types/plugin';
import { deleteDataset, listPluginDatasets } from '../api/pluginEval';
import type { EvalDataset } from '../types/pluginEval';
import { EmptyState, ErrorState, LoadingState } from '../components/status';
import { confirmDelete } from '../components/status/confirmDelete';
import { errorTypeOf } from '../utils/errorType';
import { formatDateTime } from '../utils/formatDateTime';
import { message } from '../utils/message';
import EvalDatasetCreateModal from '../components/pluginEval/EvalDatasetCreateModal';

const { Title, Text } = Typography;

const ALL = 'all';

function PluginEvalPage() {
  const navigate = useNavigate();
  const { token } = theme.useToken();

  const [datasets, setDatasets] = useState<EvalDataset[]>([]);
  const [plugins, setPlugins] = useState<PluginVO[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const [createOpen, setCreateOpen] = useState(false);
  const [pluginFilter, setPluginFilter] = useState<string>(ALL);

  useEffect(() => {
    let ignore = false;
    setLoading(true);
    setError(null);
    // 两个请求并行：插件列表只为了把 pluginId 翻成人名看得懂的名字，
    // 它失败不该让整个评测页变成错误态，所以单独 catch 掉
    listPlugins({ silent: true })
      .then((data) => {
        if (!ignore) setPlugins(data.list ?? []);
      })
      .catch(() => {
        if (!ignore) setPlugins([]);
      });
    listPluginDatasets()
      .then((data) => {
        if (!ignore) setDatasets(data.list ?? []);
      })
      .catch((err: unknown) => {
        if (!ignore) setError(err);
      })
      .finally(() => {
        if (!ignore) setLoading(false);
      });
    return () => {
      ignore = true;
    };
  }, [reloadKey]);

  const pluginNameById = useMemo(() => {
    const map = new Map<string, string>();
    plugins.forEach((plugin) => map.set(plugin.id, plugin.name));
    return map;
  }, [plugins]);

  const filtered = useMemo(
    () => (pluginFilter === ALL ? datasets : datasets.filter((item) => item.pluginId === pluginFilter)),
    [datasets, pluginFilter]
  );

  const openDetail = (datasetId: string) =>
    navigate(`/app/plugin/eval/detail?datasetId=${encodeURIComponent(datasetId)}`);

  const handleCreated = (dataset: EvalDataset) => {
    setCreateOpen(false);
    message.success('评测集已创建');
    // 建完直接进详情：空数据集停在列表上没有任何可操作的东西
    openDetail(dataset.datasetId);
  };

  const remove = (dataset: EvalDataset) =>
    confirmDelete({
      title: '删除评测集？',
      content: `${dataset.name} 下的 ${dataset.caseCount} 条用例一并不可用。已跑过的批次结果后端仍保留（数据集是软删除），但列表里再也看不到入口。`,
      onOk: async () => {
        await deleteDataset(dataset.datasetId);
        setReloadKey((key) => key + 1);
      }
    });

  const columns: ColumnsType<EvalDataset> = [
    {
      title: '评测集',
      dataIndex: 'name',
      render: (_, record) => (
        <Space direction="vertical" size={0}>
          <Button type="link" style={{ padding: 0, height: 'auto' }} onClick={() => openDetail(record.datasetId)}>
            {record.name}
          </Button>
          {record.description && (
            <Text type="secondary" style={{ fontSize: 12 }}>
              {record.description}
            </Text>
          )}
        </Space>
      )
    },
    {
      title: '评测对象',
      dataIndex: 'toolCode',
      render: (_, record) => (
        <Space direction="vertical" size={0}>
          <Text>{pluginNameById.get(record.pluginId ?? '') ?? `插件 ${record.pluginId ?? '—'}`}</Text>
          {/* toolCode 是后端存的原样字符串，直接展示，不参与任何翻译 */}
          <Tag style={{ marginTop: 2 }}>{record.toolCode ?? '未指定工具'}</Tag>
        </Space>
      )
    },
    {
      title: '用例数',
      dataIndex: 'caseCount',
      width: 90,
      align: 'right',
      render: (count: number) => (count === 0 ? <Text type="warning">0</Text> : count)
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 170,
      render: (value: string) => formatDateTime(value)
    },
    {
      title: '操作',
      key: 'actions',
      width: 130,
      render: (_, record) => (
        <Space size={4}>
          <Button size="small" onClick={() => openDetail(record.datasetId)}>
            用例
          </Button>
          <Button size="small" danger onClick={() => remove(record)}>
            删除
          </Button>
        </Space>
      )
    }
  ];

  const header = (
    <div
      style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
        gap: token.marginSM,
        flexWrap: 'wrap',
        marginBottom: token.marginMD
      }}
    >
      <Space direction="vertical" size={2}>
        <Space size={token.marginXS} align="center" wrap>
          <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate('/app/plugin')}>
            返回插件市场
          </Button>
          <Title level={4} style={{ margin: 0 }}>
            插件评测
          </Title>
        </Space>
        <Text type="secondary">把「输入 + 期望」存成用例，一键跑完看通过率</Text>
      </Space>
      <Space wrap>
        <Select
          value={pluginFilter}
          onChange={setPluginFilter}
          style={{ width: 200 }}
          options={[
            { value: ALL, label: '全部插件' },
            ...plugins.map((plugin) => ({ value: plugin.id, label: plugin.name }))
          ]}
        />
        <Button type="primary" icon={<PlusOutlined />} onClick={() => setCreateOpen(true)}>
          新建评测集
        </Button>
        <Button icon={<ReloadOutlined />} onClick={() => setReloadKey((key) => key + 1)}>
          刷新
        </Button>
      </Space>
    </div>
  );

  let content: ReactNode;
  if (loading) {
    content = <LoadingState mode="page" rows={5} />;
  } else if (error) {
    content = (
      <ErrorState
        type={errorTypeOf(error)}
        description="评测集列表加载失败，请确认后端服务已启动后重试"
        onRetry={() => setReloadKey((key) => key + 1)}
      />
    );
  } else if (datasets.length === 0) {
    content = (
      <EmptyState
        type="list"
        title="还没有评测集"
        description="一个评测集对应「一个插件工具 + 一批用例」。先建一个集，再往里加用例"
        action={
          <Button type="primary" icon={<PlusOutlined />} onClick={() => setCreateOpen(true)}>
            新建评测集
          </Button>
        }
      />
    );
  } else if (filtered.length === 0) {
    content = (
      <EmptyState
        type="search"
        title="该插件下没有评测集"
        description={`共 ${datasets.length} 个评测集，都不属于当前筛选的插件`}
        action={<Button onClick={() => setPluginFilter(ALL)}>清除筛选</Button>}
      />
    );
  } else {
    content = (
      <Table
        rowKey="datasetId"
        size="middle"
        columns={columns}
        dataSource={filtered}
        pagination={{ pageSize: 10, showTotal: (total) => `共 ${total} 个评测集` }}
      />
    );
  }

  return (
    <div>
      {header}
      {content}
      <EvalDatasetCreateModal
        open={createOpen}
        onClose={() => setCreateOpen(false)}
        onCreated={handleCreated}
      />
    </div>
  );
}

export default PluginEvalPage;

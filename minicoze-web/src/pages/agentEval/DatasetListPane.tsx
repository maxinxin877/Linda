// minicoze-web/src/pages/agentEval/DatasetListPane.tsx
import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button, Input, Space, Table, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { deleteDataset, listDatasets } from '../../api/agentEval';
import type { DatasetVO } from '../../types/agentEval';
import { EmptyState, ErrorState, LoadingState } from '../../components/status';
import { confirmDelete } from '../../components/status/confirmDelete';
import { errorTypeOf } from '../../utils/errorType';
import { formatDateTime } from '../../utils/formatDateTime';
import DatasetCreateModal from '../../components/agentEval/DatasetCreateModal';

const { Text } = Typography;

export default function DatasetListPane() {
  const navigate = useNavigate();

  const [rows, setRows] = useState<DatasetVO[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const [keyword, setKeyword] = useState('');
  const [searchText, setSearchText] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [createOpen, setCreateOpen] = useState(false);
  const [editing, setEditing] = useState<DatasetVO | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const data = await listDatasets({ page, pageSize, keyword: keyword || undefined }, { silent: true });
      setRows(data.list ?? []);
      setTotal(data.total ?? 0);
      setError(null);
    } catch (requestError: unknown) {
      setError(requestError);
    } finally {
      setLoading(false);
    }
  }, [keyword, page, pageSize]);

  useEffect(() => {
    void load();
  }, [load]);

  const remove = (dataset: DatasetVO) =>
    confirmDelete({
      title: '删除评测集？',
      content: `删除后该评测集下的 ${dataset.itemCount} 条数据会被一并删除，且不可恢复。已完成的实验读的是当时的数据快照，报告不受影响。`,
      onOk: async () => {
        await deleteDataset(dataset.id);
        void load();
      }
    });

  const columns: ColumnsType<DatasetVO> = [
    {
      title: '名称',
      dataIndex: 'name',
      render: (_, record) => (
        <Space direction="vertical" size={0}>
          <Button type="link" style={{ padding: 0, height: 'auto' }} onClick={() => navigate(`/app/eval/datasets/${record.id}`)}>
            {record.name}
          </Button>
          {record.description && (
            <Text type="secondary" style={{ fontSize: 12 }}>{record.description}</Text>
          )}
        </Space>
      )
    },
    {
      title: '条目数',
      dataIndex: 'itemCount',
      width: 100,
      align: 'right',
      render: (count: number) => (count === 0 ? <Text type="warning">0</Text> : count)
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 160,
      render: (value: string) => formatDateTime(value)
    },
    {
      title: '操作',
      key: 'actions',
      width: 200,
      render: (_, record) => (
        <Space size={4}>
          <Button size="small" onClick={() => navigate(`/app/eval/datasets/${record.id}`)}>
            条目
          </Button>
          <Button size="small" onClick={() => { setEditing(record); setCreateOpen(true); }}>
            编辑
          </Button>
          <Button size="small" danger onClick={() => remove(record)}>
            删除
          </Button>
        </Space>
      )
    }
  ];

  const filters = (
    <Space wrap style={{ marginBottom: 16 }}>
      <Input
        allowClear
        prefix={<SearchOutlined />}
        placeholder="搜索评测集名称"
        style={{ width: 240 }}
        value={searchText}
        onChange={(event) => setSearchText(event.target.value)}
        onPressEnter={() => { setKeyword(searchText.trim()); setPage(1); }}
      />
      <Button onClick={() => { setKeyword(searchText.trim()); setPage(1); }}>搜索</Button>
      <Button icon={<ReloadOutlined />} onClick={() => void load()}>刷新</Button>
      <Button type="primary" icon={<PlusOutlined />} onClick={() => { setEditing(null); setCreateOpen(true); }}>
        新建评测集
      </Button>
    </Space>
  );

  if (loading) return <>{filters}<LoadingState mode="page" rows={5} /></>;

  if (error && rows.length === 0) {
    return (
      <>
        {filters}
        <ErrorState
          type={errorTypeOf(error)}
          description="评测集列表加载失败，请确认后端服务已启动后重试"
          onRetry={() => void load()}
        />
      </>
    );
  }

  return (
    <>
      {filters}
      <Table<DatasetVO>
        rowKey="id"
        size="middle"
        columns={columns}
        dataSource={rows}
        locale={{
          emptyText: (
            <EmptyState
              type={keyword ? 'search' : 'list'}
              title={keyword ? '没有找到匹配的评测集' : '还没有评测集'}
              description={keyword ? '试试其他关键词' : '评测集放的是测试数据：一条输入，可选一个预期输出'}
              action={
                keyword
                  ? <Button onClick={() => { setSearchText(''); setKeyword(''); }}>清除关键词</Button>
                  : <Button type="primary" icon={<PlusOutlined />} onClick={() => { setEditing(null); setCreateOpen(true); }}>新建评测集</Button>
              }
            />
          )
        }}
        pagination={{
          current: page,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (count) => `共 ${count} 个评测集`,
          onChange: (nextPage, nextSize) => { setPage(nextPage); setPageSize(nextSize); }
        }}
      />
      <DatasetCreateModal
        open={createOpen}
        editing={editing}
        onClose={() => setCreateOpen(false)}
        onSaved={(saved) => {
          setCreateOpen(false);
          // 新建完直接进详情：空评测集停在列表上没有任何可操作的东西
          if (editing) {
            void load();
          } else {
            navigate(`/app/eval/datasets/${saved.id}`);
          }
        }}
      />
    </>
  );
}

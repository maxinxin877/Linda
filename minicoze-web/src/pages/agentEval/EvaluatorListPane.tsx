// minicoze-web/src/pages/agentEval/EvaluatorListPane.tsx
import { useCallback, useEffect, useState } from 'react';
import { Button, Input, Select, Space, Table } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { deleteEvaluator, listEvaluators } from '../../api/agentEval';
import type { EvaluatorType, EvaluatorVO } from '../../types/agentEval';
import { EmptyState, ErrorState, LoadingState } from '../../components/status';
import { confirmDelete } from '../../components/status/confirmDelete';
import { errorTypeOf } from '../../utils/errorType';
import { formatDateTime } from '../../utils/formatDateTime';
import EvaluatorFormDrawer from '../../components/agentEval/EvaluatorFormDrawer';
import { EvaluatorTypeTag } from '../../components/agentEval/StatusTag';
import { ScoreRangeText } from '../../components/agentEval/ScoreCell';

export default function EvaluatorListPane() {
  const [rows, setRows] = useState<EvaluatorVO[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const [type, setType] = useState<EvaluatorType | undefined>();
  const [keyword, setKeyword] = useState('');
  const [searchText, setSearchText] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [editing, setEditing] = useState<EvaluatorVO | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const data = await listEvaluators(
        { page, pageSize, type, keyword: keyword || undefined },
        { silent: true }
      );
      setRows(data.list ?? []);
      setTotal(data.total ?? 0);
      setError(null);
    } catch (requestError: unknown) {
      setError(requestError);
    } finally {
      setLoading(false);
    }
  }, [keyword, page, pageSize, type]);

  useEffect(() => {
    void load();
  }, [load]);

  const remove = (evaluator: EvaluatorVO) =>
    confirmDelete({
      title: '删除评估器？',
      content: '已被实验引用过的评估器后端本期不拦删除。删掉之后，历史实验报告里的评估器名字只能靠快照显示，配置正文再也看不到了。',
      onOk: async () => {
        await deleteEvaluator(evaluator.id);
        void load();
      }
    });

  const columns: ColumnsType<EvaluatorVO> = [
    { title: '名称', dataIndex: 'name' },
    {
      title: '类型',
      dataIndex: 'type',
      width: 110,
      render: (value: EvaluatorType) => <EvaluatorTypeTag type={value} />
    },
    {
      title: '分数区间',
      dataIndex: 'scoreRange',
      width: 110,
      render: (range: EvaluatorVO['scoreRange']) => <ScoreRangeText range={range} />
    },
    { title: '说明', dataIndex: 'description', ellipsis: true },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 160,
      render: (value: string) => formatDateTime(value)
    },
    {
      title: '操作',
      key: 'actions',
      width: 150,
      render: (_, record) => (
        <Space size={4}>
          <Button size="small" onClick={() => { setEditing(record); setDrawerOpen(true); }}>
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
      <Select
        allowClear
        placeholder="全部类型"
        style={{ width: 140 }}
        value={type}
        onChange={(value) => { setType(value); setPage(1); }}
        options={[
          { value: 'model', label: '模型评估' },
          { value: 'code', label: '代码评估' }
        ]}
      />
      <Input
        allowClear
        prefix={<SearchOutlined />}
        placeholder="搜索评估器名称"
        style={{ width: 220 }}
        value={searchText}
        onChange={(event) => setSearchText(event.target.value)}
        onPressEnter={() => { setKeyword(searchText.trim()); setPage(1); }}
      />
      <Button onClick={() => { setKeyword(searchText.trim()); setPage(1); }}>搜索</Button>
      <Button icon={<ReloadOutlined />} onClick={() => void load()}>刷新</Button>
      <Button type="primary" icon={<PlusOutlined />} onClick={() => { setEditing(null); setDrawerOpen(true); }}>
        新建评估器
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
          description="评估器列表加载失败，请确认后端服务已启动后重试"
          onRetry={() => void load()}
        />
      </>
    );
  }

  return (
    <>
      {filters}
      <Table<EvaluatorVO>
        rowKey="id"
        size="middle"
        columns={columns}
        dataSource={rows}
        locale={{
          emptyText: (
            <EmptyState
              type="list"
              title="还没有评估器"
              description="评估器负责打分：模型评估让 LLM 按提示词打分，代码评估自己写打分函数"
              action={<Button type="primary" icon={<PlusOutlined />} onClick={() => { setEditing(null); setDrawerOpen(true); }}>新建评估器</Button>}
            />
          )
        }}
        pagination={{
          current: page,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (count) => `共 ${count} 个评估器`,
          onChange: (nextPage, nextSize) => { setPage(nextPage); setPageSize(nextSize); }
        }}
      />
      <EvaluatorFormDrawer
        open={drawerOpen}
        editing={editing}
        onClose={() => setDrawerOpen(false)}
        onSaved={() => {
          setDrawerOpen(false);
          void load();
        }}
      />
    </>
  );
}

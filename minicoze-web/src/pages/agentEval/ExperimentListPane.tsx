// minicoze-web/src/pages/agentEval/ExperimentListPane.tsx
import { useCallback, useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button, Select, Space, Table, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { ReloadOutlined } from '@ant-design/icons';
import { getPublishedAgents } from '../../api/agents';
import type { AgentItem } from '../../api/agents';
import { listDatasets, listEvaluators, listExperiments } from '../../api/agentEval';
import type { DatasetVO, ExperimentVO } from '../../types/agentEval';
import { EmptyState, ErrorState, LoadingState } from '../../components/status';
import { errorTypeOf } from '../../utils/errorType';
import { formatDateTime } from '../../utils/formatDateTime';
import ExperimentStatusTag from '../../components/agentEval/StatusTag';
import { isTerminal } from '../../components/agentEval/evalStatus';
import { AverageScoreCell } from '../../components/agentEval/ScoreCell';
import { formatDuration } from '../../components/agentEval/formatDuration';

const { Text } = Typography;

const POLL_INTERVAL_MS = 2000;

export default function ExperimentListPane({ onCreate }: { onCreate: () => void }) {
  const navigate = useNavigate();

  const [rows, setRows] = useState<ExperimentVO[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const [datasetId, setDatasetId] = useState<string | undefined>();
  const [agentId, setAgentId] = useState<string | undefined>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);

  const [datasets, setDatasets] = useState<DatasetVO[]>([]);
  const [agents, setAgents] = useState<AgentItem[]>([]);
  // 列表接口只返回 evaluatorIds，名字要自己映射，所以额外拉一次评估器列表
  const [evaluatorNameById, setEvaluatorNameById] = useState<Record<string, string>>({});

  const load = useCallback(async () => {
    try {
      const data = await listExperiments({ page, pageSize, datasetId, agentId }, { silent: true });
      setRows(data.list ?? []);
      setTotal(data.total ?? 0);
      setError(null);
    } catch (requestError: unknown) {
      setError(requestError);
    } finally {
      setLoading(false);
    }
  }, [agentId, datasetId, page, pageSize]);

  useEffect(() => {
    setLoading(true);
    void load();
  }, [load]);

  // 有非终态的行就继续轮；全进终态后这个 effect 不再挂定时器
  useEffect(() => {
    if (rows.every((row) => isTerminal(row.status))) return;
    const timer = window.setTimeout(() => void load(), POLL_INTERVAL_MS);
    return () => window.clearTimeout(timer);
  }, [load, rows]);

  useEffect(() => {
    let ignore = false;
    listDatasets({ page: 1, pageSize: 100 }, { silent: true })
      .then((data) => { if (!ignore) setDatasets(data.list ?? []); })
      .catch(() => { if (!ignore) setDatasets([]); });
    getPublishedAgents()
      .then((data) => { if (!ignore) setAgents(data.items ?? []); })
      .catch(() => { if (!ignore) setAgents([]); });
    listEvaluators({ page: 1, pageSize: 100 }, { silent: true })
      .then((data) => {
        if (ignore) return;
        const map: Record<string, string> = {};
        (data.list ?? []).forEach((item) => { map[item.id] = item.name; });
        setEvaluatorNameById(map);
      })
      .catch(() => { if (!ignore) setEvaluatorNameById({}); });
    return () => {
      ignore = true;
    };
  }, []);

  const evaluatorNames = useMemo(
    () => (ids: string[]) => (ids.length === 0
      ? '—'
      : ids.map((id) => evaluatorNameById[id] ?? `评估器 ${id.slice(-4)}`).join('、')),
    [evaluatorNameById]
  );

  const columns: ColumnsType<ExperimentVO> = [
    {
      title: '实验名称',
      dataIndex: 'name',
      render: (_, record) => (
        <Button type="link" style={{ padding: 0, height: 'auto' }} onClick={() => navigate(`/app/eval/experiments/${record.id}`)}>
          {record.name}
        </Button>
      )
    },
    { title: '评测对象', dataIndex: 'agentName', width: 140 },
    {
      title: '评测数据集',
      dataIndex: 'datasetName',
      width: 180,
      render: (_, record) => (
        <Button type="link" style={{ padding: 0, height: 'auto' }} onClick={() => navigate(`/app/eval/datasets/${record.datasetId}`)}>
          {record.datasetName}
        </Button>
      )
    },
    {
      title: '评估器',
      dataIndex: 'evaluatorIds',
      width: 200,
      render: (ids: string[]) => <Text style={{ fontSize: 12 }}>{evaluatorNames(ids)}</Text>
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (status: ExperimentVO['status']) => <ExperimentStatusTag status={status} />
    },
    {
      title: '平均分',
      dataIndex: 'averageScore',
      width: 130,
      render: (value: number | null) => <AverageScoreCell value={value} />
    },
    {
      title: '条目',
      key: 'items',
      width: 110,
      render: (_, record) => (
        <Space direction="vertical" size={0}>
          <Text>{record.scoredItems} / {record.totalItems} 出分</Text>
          {record.failedItems > 0 && (
            <Text type="danger" style={{ fontSize: 12 }}>{record.failedItems} 条失败</Text>
          )}
        </Space>
      )
    },
    {
      title: '开始时间',
      dataIndex: 'startedAt',
      width: 150,
      render: (value: string | null) => formatDateTime(value)
    },
    {
      title: '耗时',
      key: 'duration',
      width: 110,
      render: (_, record) => formatDuration(record.startedAt, record.finishedAt)
    },
    {
      title: '操作',
      key: 'actions',
      width: 100,
      render: (_, record) => (
        <Button size="small" onClick={() => navigate(`/app/eval/experiments/${record.id}`)}>
          查看结果
        </Button>
      )
    }
  ];

  const filters = (
    <Space wrap style={{ marginBottom: 16 }}>
      <Select
        allowClear
        placeholder="全部评测数据集"
        style={{ width: 200 }}
        value={datasetId}
        onChange={(value) => { setDatasetId(value); setPage(1); }}
        options={datasets.map((item) => ({ value: item.id, label: item.name }))}
      />
      <Select
        allowClear
        placeholder="全部智能体"
        style={{ width: 200 }}
        value={agentId}
        onChange={(value) => { setAgentId(value); setPage(1); }}
        options={agents.map((item) => ({ value: item.id, label: item.name }))}
      />
      <Button icon={<ReloadOutlined />} onClick={() => void load()}>
        刷新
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
          description="实验列表加载失败，请确认后端服务已启动后重试"
          onRetry={() => void load()}
        />
      </>
    );
  }

  return (
    <>
      {filters}
      <Table<ExperimentVO>
        rowKey="id"
        size="middle"
        columns={columns}
        dataSource={rows}
        scroll={{ x: 'max-content' }}
        locale={{
          emptyText: (
            <EmptyState
              type="list"
              title="还没有评测实验"
              description="实验 = 评测集 + 智能体 + 评估器，跑一次出一份报告"
              action={<Button type="primary" onClick={onCreate}>新建评测</Button>}
            />
          )
        }}
        pagination={{
          current: page,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (count) => `共 ${count} 个实验`,
          onChange: (nextPage, nextSize) => {
            setPage(nextPage);
            setPageSize(nextSize);
          }
        }}
      />
    </>
  );
}

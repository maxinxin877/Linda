import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { Alert, Select, Table, Tag, Tooltip, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';

import {
  listWorkflowRuns,
  type WorkflowRunListItem,
  type WorkflowRunStatusFilter,
} from '../api/workflow';
import EmptyState from '../components/status/EmptyState';
import { errorTextOf } from '../utils/errorType';
import { formatCount, formatDateTime, formatDuration } from '../utils/traceFormat';

const { Title, Text } = Typography;

const STATUS_OPTIONS: Array<{ label: string; value: WorkflowRunStatusFilter | '' }> = [
  { label: '全部状态', value: '' },
  { label: '运行中', value: 'running' },
  { label: '成功', value: 'success' },
  { label: '失败', value: 'failed' },
];

const STATUS_META: Record<string, { text: string; color: string }> = {
  running: { text: '运行中', color: 'processing' },
  success: { text: '成功', color: 'success' },
  failed: { text: '失败', color: 'error' },
};

const PAGE_SIZE_OPTIONS = ['10', '20', '50', '100'];
const DEFAULT_PAGESIZE = 20;

function isRunStatus(value: string): value is WorkflowRunStatusFilter {
  return value === 'running' || value === 'success' || value === 'failed';
}

function readPositiveInt(value: string | null, fallback: number, max?: number): number {
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed < 1) return fallback;
  const integer = Math.floor(parsed);
  return max ? Math.min(max, integer) : integer;
}

/** 工作流运行记录列表：数据来自 GET /workflow-runs，筛选与分页全部落在 URL 上，方便详情页返回时还原 */
export default function WorkflowRunListPage() {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();

  const workflowId = searchParams.get('workflowId') ?? '';
  const rawStatus = searchParams.get('status') ?? '';
  // 只认后端支持的三个状态，其余一律当「全部」，绝不把非法值传给接口
  const status: WorkflowRunStatusFilter | '' = isRunStatus(rawStatus) ? rawStatus : '';
  const page = readPositiveInt(searchParams.get('page'), 1);
  const pagesize = readPositiveInt(searchParams.get('pagesize'), DEFAULT_PAGESIZE, 100);

  const [rows, setRows] = useState<WorkflowRunListItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const requestSeqRef = useRef(0);

  useEffect(() => {
    const controller = new AbortController();
    const requestId = ++requestSeqRef.current;

    setLoading(true);
    setError(null);

    listWorkflowRuns({
      workflowId: workflowId || undefined,
      status: status || undefined,
      page,
      pagesize,
      signal: controller.signal,
    })
      .then((data) => {
        if (requestId !== requestSeqRef.current) return;
        setRows(data.list);
        setTotal(data.total);
      })
      .catch((requestError: unknown) => {
        if (controller.signal.aborted || requestId !== requestSeqRef.current) return;
        setRows([]);
        setTotal(0);
        setError(errorTextOf(requestError, '加载运行记录失败'));
      })
      .finally(() => {
        if (requestId === requestSeqRef.current) setLoading(false);
      });

    return () => controller.abort();
  }, [workflowId, status, page, pagesize]);

  const updateParams = useCallback(
    (patch: Record<string, string | number | null>) => {
      const next = new URLSearchParams(searchParams);
      Object.entries(patch).forEach(([key, value]) => {
        if (value === null || value === '') next.delete(key);
        else next.set(key, String(value));
      });
      setSearchParams(next, { replace: true });
    },
    [searchParams, setSearchParams]
  );

  /* 运行详情统一在画布内查看：点行直接带着 runId 打开对应画布 */
  const openRunInCanvas = (row: WorkflowRunListItem) => {
    if (!row.workflowId) return;
    navigate(
      `/app/workflow/${encodeURIComponent(row.workflowId)}?runId=${encodeURIComponent(row.runId)}`
    );
  };

  const columns: ColumnsType<WorkflowRunListItem> = [
    {
      title: '工作流名称',
      dataIndex: 'workflowName',
      ellipsis: true,
      render: (value: string) => value || '—',
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: (value: string) => {
        const meta = STATUS_META[value];
        return <Tag color={meta?.color ?? 'default'}>{meta?.text ?? (value || '—')}</Tag>;
      },
    },
    {
      title: '开始时间',
      dataIndex: 'startedAt',
      width: 180,
      render: (value: string) => formatDateTime(value),
    },
    {
      title: '耗时',
      dataIndex: 'durationMs',
      width: 110,
      render: (value: number | null) => formatDuration(value),
    },
    {
      title: 'Token 消耗',
      dataIndex: 'totalTokens',
      width: 120,
      align: 'right',
      render: (value: number | null) => formatCount(value),
    },
    {
      title: '结束时间',
      dataIndex: 'endedAt',
      width: 180,
      render: (value: string | null) => formatDateTime(value),
    },
    {
      title: '错误原因',
      dataIndex: 'errorMessage',
      width: 220,
      ellipsis: true,
      render: (value: string | null) =>
        value ? (
          <Tooltip title={value} placement="topLeft">
            <span style={{ color: 'var(--danger-text, #c0392b)' }}>{value}</span>
          </Tooltip>
        ) : (
          '—'
        ),
    },
  ];

  const allRunsLink = (() => {
    const next = new URLSearchParams(searchParams);
    next.delete('workflowId');
    next.delete('page');
    const query = next.toString();
    return `/app/workflow-runs${query ? `?${query}` : ''}`;
  })();

  return (
    <div>
      <div
        style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'flex-end',
          marginBottom: 20,
          flexWrap: 'wrap',
          gap: 16,
        }}
      >
        <div>
          <Title level={2} style={{ margin: 0 }}>
            运行记录
          </Title>
          <Text type="secondary">查看工作流的历史运行情况</Text>
          {workflowId && (
            <div style={{ marginTop: 4 }}>
              <Text type="secondary" style={{ fontSize: 12 }}>
                当前仅显示指定工作流的运行记录 · <Link to={allRunsLink}>查看全部</Link>
              </Text>
            </div>
          )}
        </div>

        <Select
          value={status}
          options={STATUS_OPTIONS}
          style={{ width: 140 }}
          onChange={(value: WorkflowRunStatusFilter | '') =>
            updateParams({ status: value, page: null })
          }
        />
      </div>

      {error && (
        <Alert
          type="error"
          showIcon
          message="加载运行记录失败"
          description={error}
          style={{ marginBottom: 16 }}
        />
      )}

      <Table<WorkflowRunListItem>
        rowKey="runId"
        columns={columns}
        dataSource={rows}
        loading={loading}
        scroll={{ x: 'max-content' }}
        onRow={(row) => ({
          onClick: () => openRunInCanvas(row),
          style: { cursor: 'pointer' },
        })}
        pagination={{
          current: page,
          pageSize: pagesize,
          total,
          showSizeChanger: true,
          pageSizeOptions: PAGE_SIZE_OPTIONS,
          showTotal: (count) => `共 ${count} 条`,
          onChange: (nextPage, nextPageSize) =>
            updateParams({
              page: nextPageSize !== pagesize ? 1 : nextPage,
              pagesize: nextPageSize,
            }),
        }}
        locale={{
          emptyText: error ? (
            <EmptyState type="list" title="运行记录加载失败" />
          ) : (
            <EmptyState
              type="list"
              title="还没有运行记录"
              description="从工作流画布运行一次后，这里会出现对应的执行记录"
            />
          ),
        }}
      />
    </div>
  );
}

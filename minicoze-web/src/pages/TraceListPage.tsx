import { useCallback, useEffect, useMemo, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Alert, Button, Input, Select, Table, Tag, Tooltip, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';

import { getTraces, type TraceItem } from '../api/traces';
import { getAgents, type AgentItem } from '../api/agents';
import TraceStatusTag from '../components/trace/TraceStatusTag';
import EmptyState from '../components/status/EmptyState';
import { errorTextOf } from '../utils/errorType';
import {
  formatCount,
  formatDateTime,
  formatDuration,
  oneLine,
  sourceText,
} from '../utils/traceFormat';
import '../styles/trace.css';

const { Title, Text } = Typography;

const STATUS_OPTIONS = [
  { label: '全部状态', value: '' },
  { label: '运行中', value: 'RUNNING' },
  { label: '成功', value: 'SUCCEEDED' },
  { label: '失败', value: 'FAILED' },
  { label: '已中断', value: 'ABORTED' },
  { label: '超时', value: 'TIMEOUT' },
];

const SOURCE_OPTIONS = [
  { label: '全部来源', value: '' },
  { label: '浏览器', value: 'WEB_UI' },
  { label: 'SDK / API', value: 'SDK_API' },
];

const PAGE_SIZE_OPTIONS = [
  { label: '10 条', value: 10 },
  { label: '20 条', value: 20 },
  { label: '50 条', value: 50 },
];

/** 百分位耗时：小样本直接返回最大值，宁可保守也不编一个好看的数 */
function percentile(values: number[], ratio: number): number | null {
  if (values.length === 0) return null;
  const sorted = [...values].sort((a, b) => a - b);
  const index = Math.min(sorted.length - 1, Math.max(0, Math.ceil(ratio * sorted.length) - 1));
  return sorted[index];
}

/**
 * 链路列表：按"扫异常"而不是"翻表格"来排。
 *
 * - 顶部是一条统计带，不是四张卡：页面要回答的问题是"这页有没有慢的和失败的"，
 *   四个同尺寸的卡反而让每个数字都不重要；
 * - 每行左侧有一道状态脊，失败行整行淡红，扫视时先看到异常再读内容；
 * - 耗时列是行内条形，按当页最慢值归一，异常行自己会戳出来，不用用户心算。
 */
export default function TraceListPage() {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const conversationId = searchParams.get('conversationId') ?? '';
  // status 支持从 URL 带进来：工作台的"失败 N"点进来应当直接筛好，
  // 否则落地到一个未筛选的列表，用户还得自己再选一次。
  const initialStatus = searchParams.get('status') ?? '';

  const [rows, setRows] = useState<TraceItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [status, setStatus] = useState(initialStatus);
  const [source, setSource] = useState('');
  const [agentId, setAgentId] = useState<string>('');
  const [keyword, setKeyword] = useState('');
  const [pageSize, setPageSize] = useState(20);
  const [offset, setOffset] = useState(0);

  const [agents, setAgents] = useState<AgentItem[]>([]);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await getTraces(
        {
          status: status || undefined,
          agentId: agentId || undefined,
          conversationId: conversationId || undefined,
          limit: pageSize,
          offset,
        },
        { silent: true }
      );
      setRows(data ?? []);
    } catch (e) {
      setRows([]);
      setError(errorTextOf(e, '加载链路列表失败'));
    } finally {
      setLoading(false);
    }
  }, [status, agentId, conversationId, pageSize, offset]);

  useEffect(() => {
    void load();
  }, [load]);

  useEffect(() => {
    // Agent 下拉拿不到就退化成不过滤，不阻塞列表
    void getAgents({ page: 1, pageSize: 100 })
      .then((res) => setAgents(res.items ?? []))
      .catch(() => setAgents([]));
  }, []);

  const filtered = useMemo(() => {
    const kw = keyword.trim().toLowerCase();
    return rows.filter((r) => {
      if (source && r.traceSource !== source) return false;
      if (!kw) return true;
      return (
        r.traceId.toLowerCase().includes(kw) ||
        (r.inputText ?? '').toLowerCase().includes(kw) ||
        (r.modelName ?? '').toLowerCase().includes(kw)
      );
    });
  }, [rows, source, keyword]);

  const stats = useMemo(() => {
    const durations = rows.map((r) => r.durationMs).filter((v): v is number => v != null);
    const succeeded = rows.filter((r) => r.status === 'SUCCEEDED').length;
    const failed = rows.filter((r) => r.status === 'FAILED' || r.status === 'TIMEOUT').length;
    return {
      succeeded,
      failed,
      rate: rows.length ? Math.round((succeeded / rows.length) * 100) : null,
      p50: percentile(durations, 0.5),
      p95: percentile(durations, 0.95),
      max: durations.length ? Math.max(...durations) : 0,
    };
  }, [rows]);

  const canNext = rows.length >= pageSize;

  const columns: ColumnsType<TraceItem> = [
    {
      title: '状态',
      dataIndex: 'status',
      width: 104,
      render: (v: string) => <TraceStatusTag status={v} />,
    },
    {
      title: '开始',
      dataIndex: 'startedAt',
      width: 158,
      render: (v: string, row) => (
        <div>
          <div className="trace-dur__value" style={{ width: 'auto', textAlign: 'left' }}>
            {formatDateTime(v)}
          </div>
          <Text type="secondary" style={{ fontSize: 11 }}>
            {sourceText(row.traceSource)}
          </Text>
        </div>
      ),
    },
    {
      /*
       * 输入列不设宽度，让它弹性吃满剩余空间——
       * 但 1920 屏实测它会长到 788px，而内容普遍只有十几个字，右侧一大片空。
       * 限制 maxWidth 之后，多出来的宽度留给"调用"列（原来 176px 挤三个数字）。
       */
      title: '用户输入',
      dataIndex: 'inputText',
      ellipsis: true,
      render: (v: string | null) => (
        <span className="trace-input-cell" title={v ?? ''}>
          {oneLine(v, 90)}
        </span>
      ),
    },
    {
      title: '调用',
      width: 200,
      render: (_: unknown, row) => (
        <span className="trace-count-cell">
          {/* 工具失败在列表层就要能看见：toolCallCount 全失败时也是 3，
              不标出来的话这一行和"全部成功"长得一模一样 */}
          <span
            className={(row.toolFailedCount ?? 0) > 0 ? 'trace-count-cell__bad' : undefined}
            title={
              (row.toolFailedCount ?? 0) > 0
                ? `其中 ${row.toolFailedCount} 次失败`
                : undefined
            }
          >
            工具 <b>{formatCount(row.toolCallCount)}</b>
          </span>
          <span>
            引用 <b>{formatCount(row.referenceCount)}</b>
          </span>
          <span>
            模型 <b>{formatCount(row.llmCallCount)}</b>
          </span>
        </span>
      ),
    },
    {
      title: '耗时',
      dataIndex: 'durationMs',
      width: 196,
      render: (v: number | null, row) => {
        const ratio = v != null && stats.max > 0 ? Math.max(3, (v / stats.max) * 100) : 0;
        const stateClass =
          row.status === 'FAILED' || row.status === 'TIMEOUT'
            ? ' trace-dur__fill--failed'
            : row.status === 'RUNNING'
              ? ' trace-dur__fill--running'
              : '';
        return (
          <Tooltip
            title={
              row.firstReasoningMs != null
                ? `首响应 ${formatDuration(row.firstReasoningMs)}${
                    v ? `（占 ${Math.round((row.firstReasoningMs / v) * 100)}%）` : ''
                  }｜首答案 ${formatDuration(row.firstTokenMs)}`
                : row.firstTokenMs != null
                  ? `首答案 ${formatDuration(row.firstTokenMs)}${
                      v ? `（占 ${Math.round((row.firstTokenMs / v) * 100)}%）` : ''
                    }（历史数据无首响应指标）`
                  : '未产出 token'
            }
          >
            <span className="trace-dur">
              <span className="trace-dur__track">
                <span className={`trace-dur__fill${stateClass}`} style={{ width: `${ratio}%` }} />
              </span>
              <span className="trace-dur__value">{formatDuration(v)}</span>
            </span>
          </Tooltip>
        );
      },
    },
    {
      title: 'token',
      dataIndex: 'totalTokens',
      width: 92,
      align: 'right',
      render: (v: number | null) => (
        <span className="trace-dur__value" style={{ width: 'auto' }}>
          {formatCount(v)}
        </span>
      ),
    },
    {
      title: '',
      width: 76,
      render: (_: unknown, row) => (
        <Button
          type="link"
          size="small"
          style={{ padding: 0 }}
          onClick={(e) => {
            e.stopPropagation();
            navigate(`/app/traces/${row.traceId}`);
          }}
        >
          查看
        </Button>
      ),
    },
  ];

  return (
    <div className="trace-page">
      <div className="trace-shell">
        <Title level={4} style={{ marginBottom: 4 }}>
          链路追踪
        </Title>
        <Text type="secondary" style={{ fontSize: 13 }}>
          每一轮对话的执行链路：模型、插件、知识库检索、工作流都在同一条时间轴上。只显示当前账号自己的链路。
        </Text>

        <div className="trace-strip">
          <div className="trace-strip__item">
            <span className="trace-strip__value">{rows.length}</span>
            <span className="trace-strip__label">条本页</span>
          </div>
          <div className="trace-strip__item">
            <span className="trace-strip__value">{stats.rate ?? '—'}%</span>
            <span className="trace-strip__label">成功率</span>
          </div>
          <div className="trace-strip__item">
            <span
              className={`trace-strip__value${stats.failed > 0 ? ' trace-strip__value--failed' : ''}`}
            >
              {stats.failed}
            </span>
            <span className="trace-strip__label">条失败</span>
          </div>
          <div className="trace-strip__item">
            <span className="trace-strip__value">{formatDuration(stats.p50)}</span>
            <span className="trace-strip__label">P50</span>
          </div>
          <div className="trace-strip__item">
            <span className="trace-strip__value">{formatDuration(stats.p95)}</span>
            <span className="trace-strip__label">P95</span>
          </div>
        </div>

        <div className="trace-toolbar">
          <Select
            options={STATUS_OPTIONS}
            value={status}
            style={{ width: 124 }}
            size="small"
            onChange={(v) => {
              setOffset(0);
              setStatus(v);
            }}
          />
          <Select
            options={SOURCE_OPTIONS}
            value={source}
            style={{ width: 128 }}
            size="small"
            onChange={setSource}
          />
          <Select
            options={[
              { label: '全部 Agent', value: '' },
              ...agents.map((a) => ({ label: a.name, value: a.id })),
            ]}
            value={agentId}
            style={{ width: 190 }}
            size="small"
            showSearch
            optionFilterProp="label"
            onChange={(v) => {
              setOffset(0);
              setAgentId(v);
            }}
          />
          <Select
            options={PAGE_SIZE_OPTIONS}
            value={pageSize}
            style={{ width: 96 }}
            size="small"
            onChange={(v) => {
              setOffset(0);
              setPageSize(v);
            }}
          />
          <Input.Search
            allowClear
            size="small"
            placeholder="本页内筛选 traceId / 输入内容"
            style={{ width: 244 }}
            value={keyword}
            onChange={(e) => setKeyword(e.target.value)}
          />
          {conversationId && (
            <Tag
              color="magenta"
              closable
              onClose={() => {
                setOffset(0);
                setSearchParams({});
              }}
              style={{ margin: 0 }}
            >
              仅看会话 {conversationId.slice(0, 8)}…
            </Tag>
          )}
          <Button size="small" onClick={() => void load()}>
            刷新
          </Button>
        </div>

        {error && <Alert type="error" showIcon message="加载失败" description={error} />}

        <div className="trace-table-wrap">
          <Table<TraceItem>
            className="trace-table"
            rowKey="traceId"
            size="small"
            loading={loading}
            columns={columns}
            dataSource={filtered}
            pagination={false}
            rowClassName={(row) => `trace-row--${row.status}`}
            locale={{
              emptyText: (
                <EmptyState
                  type="list"
                  title="还没有链路记录"
                  description="去对话页发起一次提问，这里就会出现那一轮的执行链路"
                />
              ),
            }}
            onRow={(row) => ({
              onClick: () => navigate(`/app/traces/${row.traceId}`),
              style: { cursor: 'pointer' },
            })}
          />

          <div className="trace-table__footer">
            <Text type="secondary" style={{ fontSize: 12 }}>
              第 {Math.floor(offset / pageSize) + 1} 页 · 本页 {filtered.length} 条
              {filtered.length !== rows.length && `（从 ${rows.length} 条中筛出）`}
            </Text>
            <span>
              <Button
                size="small"
                disabled={offset === 0 || loading}
                onClick={() => setOffset(Math.max(0, offset - pageSize))}
              >
                上一页
              </Button>
              <Button
                size="small"
                disabled={!canNext || loading}
                onClick={() => setOffset(offset + pageSize)}
                style={{ marginLeft: 8 }}
              >
                下一页
              </Button>
            </span>
          </div>
        </div>
      </div>
    </div>
  );
}
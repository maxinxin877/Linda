import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  ArrowLeftOutlined,
  BarChartOutlined,
  CheckCircleOutlined,
  ClockCircleOutlined,
  LineChartOutlined,
  ReloadOutlined
} from '@ant-design/icons';
import { Alert, Button, Input, Select, Table, Tag, Tooltip, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';

import { getTraces, getTraceStats, type TraceItem, type TraceStats } from '../api/traces';
import { getAgents, type AgentItem } from '../api/agents';
import TraceStatusTag from '../components/trace/TraceStatusTag';
import {
  MagneticButton,
  TraceDonutChart,
  TraceTrendChart,
  type DonutSegment,
  type TrendPoint
} from '../components/trace/TraceDashboardCharts';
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
import '../styles/trace-dashboard.css';

const { Text } = Typography;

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

const DAYS_OPTIONS = [
  { label: '近 7 天', value: 7 },
  { label: '近 14 天', value: 14 },
  { label: '近 30 天', value: 30 },
  { label: '近 90 天', value: 90 },
];

const PAGE_SIZE_OPTIONS = [
  { label: '10 条', value: 10 },
  { label: '20 条', value: 20 },
  { label: '50 条', value: 50 },
];

const toNumber = (value: string | number | null | undefined): number =>
  value == null ? 0 : Number(value);

/** 链路分析首页：统计、趋势来自 /traces/stats，记录与调用明细来自 /traces。 */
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
  const [days, setDays] = useState(7);
  const [pageSize, setPageSize] = useState(20);
  const [offset, setOffset] = useState(0);

  const [agents, setAgents] = useState<AgentItem[]>([]);
  const [stats, setStats] = useState<TraceStats | null>(null);
  const [statsLoading, setStatsLoading] = useState(false);
  const [statsError, setStatsError] = useState<string | null>(null);
  const statsRequestRef = useRef(0);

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

  const loadStats = useCallback(async () => {
    const requestId = ++statsRequestRef.current;
    setStatsLoading(true);
    setStatsError(null);
    try {
      const current = await getTraceStats(days, { silent: true });
      if (requestId !== statsRequestRef.current) return;
      setStats(current);
    } catch (e) {
      if (requestId !== statsRequestRef.current) return;
      setStats(null);
      setStatsError(errorTextOf(e, '加载链路统计失败'));
    } finally {
      if (requestId === statsRequestRef.current) setStatsLoading(false);
    }
  }, [days]);

  useEffect(() => {
    void loadStats();
  }, [loadStats]);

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

  const pageDurations = useMemo(
    () => rows.map((row) => row.durationMs).filter((value): value is number => value != null),
    [rows]
  );
  const maxDuration = pageDurations.length ? Math.max(...pageDurations) : 0;

  const trendPoints = useMemo<TrendPoint[]>(
    () =>
      (stats?.daily ?? []).map((point) => ({
        day: point.day,
        count: toNumber(point.count),
        failed: toNumber(point.failed)
      })),
    [stats]
  );

  const statusSegments = useMemo<DonutSegment[]>(() => {
    const succeeded = toNumber(stats?.succeededCount);
    const failed = toNumber(stats?.failedCount);
    return [
      { label: '成功', value: succeeded, color: 'var(--trace-success)' },
      { label: '失败', value: failed, color: 'var(--trace-failed)' }
    ];
  }, [stats]);

  const callStats = useMemo(() => {
    const sum = (pick: (row: TraceItem) => number | null) =>
      filtered.reduce((total, row) => total + (pick(row) ?? 0), 0);
    return [
      { label: '模型调用', value: sum((row) => row.llmCallCount), tone: 'primary' },
      { label: '工具调用', value: sum((row) => row.toolCallCount), tone: 'success' },
      { label: '引用调用', value: sum((row) => row.referenceCount), tone: 'reference' }
    ];
  }, [filtered]);

  const resetFilters = () => {
    setStatus('');
    setSource('');
    setAgentId('');
    setKeyword('');
    setPageSize(20);
    setOffset(0);
    setDays(7);
    setSearchParams({});
  };

  const canNext = rows.length >= pageSize;
  const callMax = Math.max(...callStats.map((item) => item.value), 1);
  const metricCards = [
    {
      key: 'total',
      label: '请求总量',
      value: stats ? toNumber(stats.totalCount).toLocaleString('zh-CN') : '—',
      icon: <LineChartOutlined />
    },
    {
      key: 'success',
      label: '成功率',
      value: stats?.successRate == null ? '—' : `${Math.round(stats.successRate)}%`,
      icon: <CheckCircleOutlined />
    },
    {
      key: 'duration',
      label: '平均耗时',
      value:
        stats?.avgDurationMs == null ? '—' : formatDuration(toNumber(stats.avgDurationMs)),
      icon: <ClockCircleOutlined />
    },
    {
      key: 'tokens',
      label: 'Token 总消耗',
      value: stats ? toNumber(stats.totalTokens).toLocaleString('zh-CN') : '—',
      icon: <BarChartOutlined />
    }
  ];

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
        const ratio = v != null && maxDuration > 0 ? Math.max(3, (v / maxDuration) * 100) : 0;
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
    <div className="trace-page trace-dashboard">
      <div className="trace-shell">
        <header className="trace-dashboard__header">
          <div>
            <Button
              type="text"
              size="small"
              className="trace-dashboard__back"
              icon={<ArrowLeftOutlined />}
              onClick={() => navigate('/app/chat')}
            >
              返回对话
            </Button>
            <div className="trace-dashboard__eyebrow">TRACE ANALYTICS</div>
            <h1>链路追踪</h1>
            <p>查看请求趋势、执行状态与调用明细，快速定位慢请求和失败链路。</p>
          </div>

          <div className="trace-dashboard__actions">
            <MagneticButton
              icon={<ReloadOutlined />}
              loading={loading || statsLoading}
              onClick={() => {
                void load();
                void loadStats();
              }}
            >
              刷新
            </MagneticButton>
          </div>
        </header>

        <div className="trace-dash-filters" aria-label="链路筛选">
          <Select
            options={DAYS_OPTIONS}
            value={days}
            style={{ width: 112 }}
            onChange={setDays}
          />
          <Select
            options={STATUS_OPTIONS}
            value={status}
            style={{ width: 124 }}
            onChange={(v) => {
              setOffset(0);
              setStatus(v);
            }}
          />
          <Select
            options={SOURCE_OPTIONS}
            value={source}
            style={{ width: 128 }}
            onChange={setSource}
          />
          <Select
            options={[
              { label: '全部 Agent', value: '' },
              ...agents.map((a) => ({ label: a.name, value: a.id })),
            ]}
            value={agentId}
            style={{ width: 190 }}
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
            onChange={(v) => {
              setOffset(0);
              setPageSize(v);
            }}
          />
          <Input.Search
            allowClear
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
          <span className="trace-dash-filters__spacer" />
          <Button onClick={resetFilters}>重置</Button>
          <MagneticButton
            className="trace-dash-filters__submit"
            onClick={() => {
              setOffset(0);
              void load();
              void loadStats();
            }}
          >
            查询
          </MagneticButton>
        </div>

        {statsError && (
          <Alert
            className="trace-dashboard__alert"
            type="warning"
            showIcon
            message="统计暂时不可用"
            description={statsError}
          />
        )}

        <section className="trace-dash-metrics" aria-label="核心指标">
          {metricCards.map((card) => (
            <article
              key={card.label}
              className={`trace-metric-card trace-metric-card--${card.key}`}
            >
              <div className="trace-metric-card__content">
                <span className="trace-metric-card__label">{card.label}</span>
                <strong>{card.value}</strong>
              </div>
              <span className="trace-metric-card__icon" aria-hidden="true">
                {card.icon}
              </span>
            </article>
          ))}
        </section>

        <section className="trace-dash-analytics">
          <article className="trace-dash-card trace-dash-card--wide">
            <div className="trace-dash-card__head">
              <div>
                <h2>请求趋势</h2>
                <p>近 {days} 天每日请求量</p>
              </div>
            </div>
            {statsLoading ? (
              <div className="trace-dash-card__empty">正在汇总趋势数据…</div>
            ) : trendPoints.length > 0 ? (
              <TraceTrendChart points={trendPoints} />
            ) : (
              <div className="trace-dash-card__empty">当前时间范围内暂无请求</div>
            )}
          </article>

          <article className="trace-dash-card">
            <div className="trace-dash-card__head">
              <div>
                <h2>请求状态分布</h2>
                <p>成功与失败占比</p>
              </div>
            </div>
            {statusSegments.some((segment) => segment.value > 0) ? (
              <TraceDonutChart
                segments={statusSegments}
                totalRequests={stats ? toNumber(stats.totalCount) : 0}
              />
            ) : (
              <div className="trace-dash-card__empty">当前时间范围内暂无状态数据</div>
            )}
          </article>
        </section>

        <section className="trace-dash-card trace-call-card">
          <div className="trace-dash-card__head">
            <div>
              <h2>调用情况分析</h2>
              <p>当前筛选结果中的实际调用次数</p>
            </div>
            <span className="trace-dash-card__badge">本页</span>
          </div>
          <div className="trace-call-list">
            {callStats.map((item) => (
              <div key={item.label} className="trace-call-item">
                <span className="trace-call-item__label">{item.label}</span>
                <span className="trace-call-item__track">
                  <span
                    className={`trace-call-item__fill trace-call-item__fill--${item.tone}`}
                    style={{ width: `${(item.value / callMax) * 100}%` }}
                  />
                </span>
                <strong>{item.value.toLocaleString('zh-CN')}</strong>
              </div>
            ))}
          </div>
        </section>

        {error && <Alert type="error" showIcon message="加载失败" description={error} />}

        <section className="trace-dash-card trace-dash-table-card">
          <div className="trace-dash-card__head">
            <div>
              <h2>链路记录</h2>
              <p>保留原有筛选、分页与详情查看能力</p>
            </div>
            <span className="trace-dash-card__badge">本页 {filtered.length} 条</span>
          </div>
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
        </section>
      </div>
    </div>
  );
}

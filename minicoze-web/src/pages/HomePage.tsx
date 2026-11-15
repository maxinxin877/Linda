import { useCallback, useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button, Segmented, Typography } from 'antd';
import {
  ArrowRightOutlined,
  PlusOutlined,
  RobotOutlined,
  MessageOutlined,
  DatabaseOutlined,
  ApartmentOutlined,
} from '@ant-design/icons';

import { getTraces, getTraceStats, type TraceItem } from '../api/traces';
import { getAgents, getKnowledgeBases } from '../api/agents';
import { getConversations } from '../api/conversations';
import { listWorkflows } from '../api/workflow';
import TraceStatusTag from '../components/trace/TraceStatusTag';
import { useAuthStore } from '../store/authStore';
import { errorTextOf } from '../utils/errorType';
import { formatCount, formatDuration } from '../utils/traceFormat';
import {
  greeting,
  normalizeStats,
  relativeTime,
  toActivityItems,
  type ActivityItem,
  type WorkbenchStats,
} from '../utils/workbench';
import '../styles/workbench.css';

const { Text } = Typography;

/** 工作台活动流展示数量 */
const ACTIVITY_LIMIT = 12;

/** 统计时间范围 */
const DAY_OPTIONS = [
  { label: '7 天', value: 7 },
  { label: '14 天', value: 14 },
  { label: '30 天', value: 30 },
];

interface ResourceCounts {
  agents: number | null;
  conversations: number | null;
  knowledgeBases: number | null;
  workflows: number | null;
}

const EMPTY_RESOURCES: ResourceCounts = {
  agents: null,
  conversations: null,
  knowledgeBases: null,
  workflows: null,
};

/**
 * 工作台首页
 *
 * 页面结构：
 * 1. 顶部欢迎区
 * 2. 运行统计与趋势
 * 3. 最近活动
 * 4. 资源概览与快捷入口
 *
 * 统计数据来自 /traces/stats；
 * 活动列表来自 /traces；
 * 资源数据分别来自各业务模块接口。
 */
export default function HomePage() {
  const navigate = useNavigate();
  const { user } = useAuthStore();

  const [stats, setStats] = useState<WorkbenchStats | null>(null);
  const [traces, setTraces] = useState<TraceItem[]>([]);
  const [failedTraces, setFailedTraces] = useState<TraceItem[]>([]);
  const [resources, setResources] = useState<ResourceCounts>(EMPTY_RESOURCES);

  const [days, setDays] = useState(7);
  const [onlyFailed, setOnlyFailed] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  /**
   * 加载工作台数据。
   *
   * 统计、活动、Agent、会话、知识库和工作流并发请求。
   * 单个资源接口失败不会影响其他资源展示。
   */
  const load = useCallback(async (windowDays: number) => {
    setLoading(true);
    setError(null);

    const [
      statsResult,
      traceResult,
      agentResult,
      convResult,
      kbResult,
      wfResult,
    ] = await Promise.allSettled([
      getTraceStats(windowDays, { silent: true }),
      getTraces(
        { limit: ACTIVITY_LIMIT, offset: 0 },
        { silent: true }
      ),
      getAgents({ page: 1, pageSize: 1 }),
      getConversations({ page: 1, size: 1 }),
      getKnowledgeBases(),
      listWorkflows(),
    ]);

    // 运行统计
    if (statsResult.status === 'fulfilled') {
      setStats(normalizeStats(statsResult.value));
    } else {
      setStats(null);
      setError(errorTextOf(statsResult.reason, '加载运行统计失败'));
    }

    // 最近活动
    if (traceResult.status === 'fulfilled') {
      setTraces(traceResult.value ?? []);
    } else {
      setTraces([]);
    }

    // 单独获取失败记录，避免只在最近 12 条活动中筛选失败
    const [failedResult, timeoutResult] = await Promise.allSettled([
      getTraces(
        { status: 'FAILED', limit: ACTIVITY_LIMIT, offset: 0 },
        { silent: true }
      ),
      getTraces(
        { status: 'TIMEOUT', limit: ACTIVITY_LIMIT, offset: 0 },
        { silent: true }
      ),
    ]);

    const failedRows =
      failedResult.status === 'fulfilled'
        ? failedResult.value ?? []
        : [];

    const timeoutRows =
      timeoutResult.status === 'fulfilled'
        ? timeoutResult.value ?? []
        : [];

    setFailedTraces(
      [...failedRows, ...timeoutRows].sort(
        (a, b) =>
          Date.parse(b.startedAt) - Date.parse(a.startedAt)
      )
    );

    // 资源统计
    setResources({
      agents:
        agentResult.status === 'fulfilled'
          ? agentResult.value?.total ?? null
          : null,

      conversations:
        convResult.status === 'fulfilled'
          ? convResult.value?.total ?? null
          : null,

      knowledgeBases:
        kbResult.status === 'fulfilled'
          ? kbResult.value?.list?.length ?? null
          : null,

      workflows:
        wfResult.status === 'fulfilled'
          ? wfResult.value?.total ?? wfResult.value?.list?.length ?? null
          : null,
    });

    setLoading(false);
  }, []);

  useEffect(() => {
    void load(days);
  }, [load, days]);

  // 最近活动
  const allActivities = useMemo(
    () => toActivityItems(traces, ACTIVITY_LIMIT),
    [traces]
  );

  /**
   * 失败活动只展示统计窗口内的数据。
   * 后端状态过滤不带时间窗口，因此在前端按统计窗口起点过滤。
   */
  const failedInWindow = useMemo(() => {
    const windowStart = stats?.daily?.[0]?.day;
    const items = toActivityItems(failedTraces, 99);

    if (!windowStart) {
      return items.slice(0, ACTIVITY_LIMIT);
    }

    return items
      .filter((item) => item.startedAt.slice(0, 10) >= windowStart)
      .slice(0, ACTIVITY_LIMIT);
  }, [failedTraces, stats]);

  const activities = onlyFailed
    ? failedInWindow
    : allActivities;

  // 最近活动列表中的失败数量
  const failedInList = useMemo(
    () =>
      allActivities.filter(
        (item) =>
          item.status === 'FAILED' ||
          item.status === 'TIMEOUT'
      ).length,
    [allActivities]
  );

  const displayName = user?.nickname || user?.username || '';

  const peak = stats ? peakOf(stats) : 0;

  return (
    <div className="wb-page">
      <div className="wb-shell">

        {/* =================================================
            顶部欢迎区
            ================================================= */}

        <header className="wb-head">
          <div className="wb-head__lead">
            <h1 className="wb-head__title">
              {greeting()}
              {displayName ? `，${displayName}` : ''}
            </h1>

            <Text type="secondary" className="wb-head__sub">
              查看 Agent 运行情况，追踪最近执行记录。
            </Text>
          </div>

          <div className="wb-head__actions">
            <Segmented
              size="small"
              options={DAY_OPTIONS}
              value={days}
              onChange={(value) => setDays(Number(value))}
            />

            <Button
              type="primary"
              icon={<PlusOutlined />}
              onClick={() => navigate('/app/chat')}
            >
              新建对话
            </Button>
          </div>
        </header>

        {/* =================================================
            运行统计与趋势
            ================================================= */}

        <section className="wb-overview">

          {/* 统计数据 */}

          <div className="wb-strip">
            <div className="wb-strip__label">
              <span>近 {stats?.days ?? days} 天运行次数</span>
              <b>{formatCount(stats?.total)}</b>
            </div>

            <div className="wb-strip__item">
              <span>成功率</span>
              <b>
                {stats?.successRate == null
                  ? '—'
                  : `${stats.successRate}%`}
              </b>
            </div>

            {(stats?.failed ?? 0) > 0 && (
              <button
                type="button"
                className={`wb-strip__item wb-strip__item--bad${
                  onlyFailed ? ' wb-strip__item--on' : ''
                }`}
                onClick={() => setOnlyFailed((prev) => !prev)}
                title="只看失败的运行"
                aria-pressed={onlyFailed}
              >
                <span>失败次数</span>
                <b>{formatCount(stats?.failed)}</b>
              </button>
            )}

            {(stats?.running ?? 0) > 0 && (
              <div className="wb-strip__item">
                <span>进行中</span>
                <b>{formatCount(stats?.running)}</b>
              </div>
            )}

            <div className="wb-strip__item">
              <span>P50 耗时</span>
              <b>{formatDuration(stats?.p50Ms)}</b>
            </div>

            <div className="wb-strip__item">
              <span>P95 耗时</span>
              <b>{formatDuration(stats?.p95Ms)}</b>
            </div>

            <div className="wb-strip__item">
              <span>平均 Token</span>
              <b>{formatCount(stats?.avgTokens)}</b>
            </div>

            {onlyFailed && (
              <Button
                type="link"
                size="small"
                className="wb-strip__inline-link"
                onClick={() =>
                  navigate('/app/traces?status=FAILED')
                }
              >
                在链路列表里看
              </Button>
            )}

            <Button
              type="link"
              size="small"
              className="wb-strip__more"
              onClick={() => navigate('/app/traces')}
            >
              全部链路 <ArrowRightOutlined />
            </Button>
          </div>

          {/* 每日运行趋势 */}

          {stats && stats.daily.length > 0 && (
            <div className="wb-trend">
              <div className="wb-trend__head">
                <span>每天运行次数</span>

                <span className="wb-trend__peak">
                  峰值 {peak} 次
                </span>
              </div>

              <div className="wb-trend__bars">
                {stats.daily.map((point, index) => {
                  const maxCount = peak || 1;

                  const height = Math.max(
                    2,
                    Math.round((point.count / maxCount) * 100)
                  );

                  const delay = Math.round(
                    index * Math.min(20, 380 / stats.daily.length)
                  );

                  return (
                    <div
                      key={point.day}
                      className="wb-trend__bar"
                      title={`${point.day}：${point.count} 次${
                        point.failed > 0
                          ? `，失败 ${point.failed}`
                          : ''
                      }`}
                    >
                      <span
                        className={`wb-trend__fill${
                          point.failed > 0
                            ? ' wb-trend__fill--hint'
                            : ''
                        }`}
                        style={{
                          height: `${height}%`,
                          animationDelay: `${delay}ms`,
                        }}
                      />

                      <span className="wb-trend__tick">
                        {point.day.slice(8)}
                      </span>
                    </div>
                  );
                })}
              </div>
            </div>
          )}
        </section>

        {/* =================================================
            主体区域
            ================================================= */}

        <div className="wb-body">

          {/* 左侧：最近活动 */}

          <section className="wb-activity">
            <div className="wb-section-head">
              <h2>
                {onlyFailed ? '失败的运行' : '最近活动'}
              </h2>

              {onlyFailed && (
                <button
                  type="button"
                  className="wb-section-head__reset"
                  onClick={() => setOnlyFailed(false)}
                >
                  显示全部
                </button>
              )}

              {error && (
                <span
                  className="wb-section-head__err"
                  title={error}
                >
                  {error}
                </span>
              )}
            </div>

            {loading && (
              <div className="wb-placeholder">
                正在加载工作台数据…
              </div>
            )}

            <div
              className="wb-activity__list"
              key={`${onlyFailed ? 'fail' : 'all'}-${days}`}
            >
              {/* 空状态 */}

              {!loading && activities.length === 0 && !error && (
                <div className="wb-empty">
                  <div className="wb-empty__title">
                    {onlyFailed
                      ? '这段时间没有失败的运行'
                      : '还没有运行记录'}
                  </div>

                  <div className="wb-empty__desc">
                    {onlyFailed
                      ? `近 ${stats?.days ?? days} 天的运行都成功了。`
                      : '去对话页发起一次提问，这里就会出现那一轮的执行链路。'}
                  </div>

                  <Button
                    type="primary"
                    onClick={() =>
                      navigate(
                        onlyFailed
                          ? '/app/traces'
                          : '/app/chat'
                      )
                    }
                  >
                    {onlyFailed
                      ? '去链路列表'
                      : '开始第一次对话'}
                  </Button>
                </div>
              )}

              {/* 活动表头 */}

              {activities.length > 0 && (
                <div
                  className="wb-row wb-row--head"
                  aria-hidden="true"
                >
                  <span className="wb-row__time">
                    时间
                  </span>

                  <span className="wb-row__main">
                    运行
                  </span>

                  <span className="wb-row__cell">
                    耗时
                  </span>

                  <span className="wb-row__cell">
                    模型
                  </span>

                  <span className="wb-row__cell">
                    工具
                  </span>

                  <span className="wb-row__cell">
                    引用
                  </span>

                  <span />
                </div>
              )}

              {/* 活动记录 */}

              {activities.map((item) => (
                <ActivityRow
                  key={item.traceId}
                  item={item}
                  onOpen={() =>
                    navigate(`/app/traces/${item.traceId}`)
                  }
                />
              ))}
            </div>

            {!loading &&
              !onlyFailed &&
              failedInList === 0 &&
              (stats?.failed ?? 0) > 0 && (
                <div className="wb-activity__note">
                  最近 {allActivities.length} 条记录中没有失败，
                  但近 {stats?.days} 天有{' '}
                  {formatCount(stats?.failed)} 次失败，
                  可以切换时间范围或查看完整链路。
                </div>
              )}
          </section>

          {/* 右侧：资源和快捷入口 */}

          <aside className="wb-side">

            <div className="wb-section-head">
              <h2>你的资源</h2>
            </div>

            <div className="wb-res">
              <ResourceRow
                icon={<RobotOutlined />}
                label="Agent"
                value={resources.agents}
                onClick={() => navigate('/app/agents')}
              />

              <ResourceRow
                icon={<MessageOutlined />}
                label="会话"
                value={resources.conversations}
                onClick={() => navigate('/app/chat')}
              />

              <ResourceRow
                icon={<DatabaseOutlined />}
                label="知识库"
                value={resources.knowledgeBases}
                onClick={() => navigate('/app/knowledge')}
              />

              <ResourceRow
                icon={<ApartmentOutlined />}
                label="工作流"
                value={resources.workflows}
                emptyHint="去创建"
                onClick={() => navigate('/app/workflow')}
              />
            </div>

            <div
              className="wb-section-head"
              style={{ marginTop: 22 }}
            >
              <h2>试着用起来</h2>
            </div>

            <div className="wb-links">
              <button
                type="button"
                className="wb-link"
                onClick={() => navigate('/app/keys')}
              >
                <span>用 SDK 调用</span>
                <span className="wb-link__hint">
                  创建 API Key
                </span>
              </button>

              <button
                type="button"
                className="wb-link"
                onClick={() => navigate('/app/try')}
              >
                <span>API 试用</span>
                <span className="wb-link__hint">
                  不写代码验证接口
                </span>
              </button>

              <button
                type="button"
                className="wb-link"
                onClick={() => navigate('/app/docs')}
              >
                <span>接口文档</span>
                <span className="wb-link__hint">
                  7 类 SSE 事件说明
                </span>
              </button>
            </div>
          </aside>
        </div>
      </div>
    </div>
  );
}

/** 获取趋势图峰值 */
function peakOf(stats: WorkbenchStats): number {
  return stats.daily.reduce(
    (max, point) => Math.max(max, point.count),
    0
  );
}

/** 最近活动记录 */
function ActivityRow({
  item,
  onOpen,
}: {
  item: ActivityItem;
  onOpen: () => void;
}) {
  const failed =
    item.status === 'FAILED' ||
    item.status === 'TIMEOUT';

  return (
    <button
      type="button"
      className={`wb-row${failed ? ' wb-row--failed' : ''}`}
      onClick={onOpen}
      title="查看运行详情"
    >
      <span className="wb-row__time">
        {relativeTime(item.startedAt)}
      </span>

      <span className="wb-row__main">
        <span className="wb-row__line">
          <TraceStatusTag status={item.status} />

          <span className="wb-row__title">
            {item.title}
          </span>
        </span>

        {failed && item.errorMessage && (
          <span
            className="wb-row__err"
            title={item.errorMessage}
          >
            {item.errorMessage}
          </span>
        )}
      </span>

      <span className="wb-row__cell">
        {item.durationMs != null
          ? formatDuration(item.durationMs)
          : '—'}
      </span>

      <span className="wb-row__cell">
        {(item.llmCallCount ?? 0) > 0
          ? formatCount(item.llmCallCount)
          : '—'}
      </span>

      <span className="wb-row__cell">
        {(item.toolCallCount ?? 0) > 0
          ? formatCount(item.toolCallCount)
          : '—'}
      </span>

      <span className="wb-row__cell">
        {(item.referenceCount ?? 0) > 0
          ? formatCount(item.referenceCount)
          : '—'}
      </span>

      <span className="wb-row__go" aria-hidden="true">
        <ArrowRightOutlined />
      </span>
    </button>
  );
}

/** 资源统计行 */
function ResourceRow({
  icon,
  label,
  value,
  emptyHint,
  onClick,
}: {
  icon: React.ReactNode;
  label: string;
  value: number | null;
  emptyHint?: string;
  onClick: () => void;
}) {
  const isZero = value === 0;

  return (
    <button
      type="button"
      className="wb-res__row"
      onClick={onClick}
    >
      <span className="wb-res__main">
        <span className="wb-res__icon">
          {icon}
        </span>

        <span className="wb-res__label">
          {label}
        </span>
      </span>

      <span
        className={`wb-res__value${
          isZero && emptyHint
            ? ' wb-res__value--hint'
            : ''
        }`}
      >
        {value == null
          ? '—'
          : isZero && emptyHint
            ? emptyHint
            : formatCount(value)}
      </span>
    </button>
  );
}

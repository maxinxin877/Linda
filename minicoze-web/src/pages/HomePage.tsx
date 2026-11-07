import { useCallback, useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button, Segmented, Typography } from 'antd';
import { ArrowRightOutlined, PlusOutlined } from '@ant-design/icons';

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

/** 活动流每次只取这么多条：工作台是"最近发生了什么"，不是全量列表 */
const ACTIVITY_LIMIT = 12;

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
 * 工作台。
 *
 * 设计立场：不做模块入口的六宫格（左侧菜单已经有了），也不做假数据仪表盘。
 * 用户打开工作台只有三个动机——继续刚才的事、发现哪里坏了、开新的。
 * 所以主体是"最近活动"这条真实链路流，统计带只负责回答"最近健不健康"。
 *
 * 数据来源分两类，口径不同必须分清：
 * - 统计带与趋势：GET /traces/stats，按 started_at 真正切时间窗口，口径稳定；
 * - 活动流：GET /traces 列表，只取最近 N 条，不参与统计。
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

  const load = useCallback(
    async (windowDays: number) => {
      setLoading(true);
      setError(null);

      // 五个请求互不依赖，并发拉。任一失败只影响自己那块，不整页报错。
      const [statsResult, traceResult, agentResult, convResult, kbResult, wfResult] =
        await Promise.allSettled([
          getTraceStats(windowDays, { silent: true }),
          getTraces({ limit: ACTIVITY_LIMIT, offset: 0 }, { silent: true }),
          getAgents({ page: 1, pageSize: 1 }),
          getConversations({ page: 1, size: 1 }),
          getKnowledgeBases(),
          listWorkflows(),
        ]);

      // 统计与活动流是主体：任一失败都算整页失败，其余降级为"—"
      if (statsResult.status === 'fulfilled') {
        setStats(normalizeStats(statsResult.value));
      } else {
        setStats(null);
        setError(errorTextOf(statsResult.reason, '加载运行统计失败'));
      }

      if (traceResult.status === 'fulfilled') {
        setTraces(traceResult.value ?? []);
      } else {
        setTraces([]);
      }

      // 失败记录用后端的 status 过滤去拉，而不是在本地 12 条里筛：
      // 失败往往发生在更早的位置，本地筛只会得到"一条都没有"。
      // FAILED 与 TIMEOUT 是两个状态，后端只接一个，所以发两次再合并。
      const [failedResult, timeoutResult] = await Promise.allSettled([
        getTraces({ status: 'FAILED', limit: ACTIVITY_LIMIT, offset: 0 }, { silent: true }),
        getTraces({ status: 'TIMEOUT', limit: ACTIVITY_LIMIT, offset: 0 }, { silent: true }),
      ]);
      const failedRows =
        failedResult.status === 'fulfilled' ? failedResult.value ?? [] : [];
      const timeoutRows =
        timeoutResult.status === 'fulfilled' ? timeoutResult.value ?? [] : [];
      setFailedTraces(
        [...failedRows, ...timeoutRows].sort(
          (a, b) => Date.parse(b.startedAt) - Date.parse(a.startedAt)
        )
      );

      setResources({
        agents: agentResult.status === 'fulfilled' ? agentResult.value?.total ?? null : null,
        conversations:
          convResult.status === 'fulfilled' ? convResult.value?.total ?? null : null,
        knowledgeBases:
          kbResult.status === 'fulfilled' ? kbResult.value?.list?.length ?? null : null,
        workflows:
          wfResult.status === 'fulfilled'
            ? wfResult.value?.total ?? wfResult.value?.list?.length ?? null
            : null,
      });

      setLoading(false);
    },
    []
  );

  useEffect(() => {
    void load(days);
  }, [load, days]);

  const allActivities = useMemo(() => toActivityItems(traces, ACTIVITY_LIMIT), [traces]);

  /**
   * 只保留统计窗口内的失败记录。
   *
   * 后端的状态过滤不带时间窗口（它只按 status + limit 查），
   * 所以这里用统计返回的第一天作为窗口起点再切一次——
   * 否则"近 7 天失败 5 次"下面会列出全部历史的失败，数量对不上。
   */
  const failedInWindow = useMemo(() => {
    const windowStart = stats?.daily?.[0]?.day;
    const items = toActivityItems(failedTraces, 99);
    if (!windowStart) return items.slice(0, ACTIVITY_LIMIT);
    return items
      .filter((item) => item.startedAt.slice(0, 10) >= windowStart)
      .slice(0, ACTIVITY_LIMIT);
  }, [failedTraces, stats]);

  // 统计说"失败 5"而列表里全是成功的，是因为失败发生在更早的位置。
  // 给一个"只看失败"的切换，点开后直接用后端状态过滤去拉，能真正落地到那几条。
  const activities = onlyFailed ? failedInWindow : allActivities;

  const failedInList = useMemo(
    () => allActivities.filter((a) => a.status === 'FAILED' || a.status === 'TIMEOUT').length,
    [allActivities]
  );

  const displayName = user?.nickname || user?.username || '';

  return (
    <div className="wb-page">
      <div className="wb-shell">
        <div className="wb-head">
          <div className="wb-head__lead">
            <h1 className="wb-head__title">
              {greeting()}
              {displayName ? `，${displayName}` : ''}
            </h1>
            {/* 说明句只在宽屏以下保留：宽屏上统计带已经把"你在看什么"说清楚了，
                再多一行小字只是占纵向空间 */}
            <Text type="secondary" className="wb-head__sub">
              点开任意一条运行，看时间花在哪一步。
            </Text>
          </div>
          <div className="wb-head__actions">
            <Segmented
              size="small"
              options={DAY_OPTIONS}
              value={days}
              onChange={(value) => setDays(Number(value))}
            />
            <Button type="primary" icon={<PlusOutlined />} onClick={() => navigate('/app/chat')}>
              新建对话
            </Button>
          </div>
        </div>

        {/*
          统计带与趋势并排：两者都是"最近健不健康"的一句话结论，
          上下堆叠会在中间多出一条 113px 的横带，把主体挤到首屏之外。
          统计带占左侧固定份额，趋势吃满剩余宽度——柱子越多越能铺开。
        */}
        <div className="wb-overview">
          <div className="wb-strip">
            <span className="wb-strip__label">
              近 {stats?.days ?? days} 天 <b>{formatCount(stats?.total)}</b> 次运行
            </span>
            <span className="wb-strip__item">
              成功 <b>{stats?.successRate == null ? '—' : `${stats.successRate}%`}</b>
            </span>
            {(stats?.failed ?? 0) > 0 && (
              <button
                type="button"
                className={`wb-strip__item wb-strip__item--bad${
                  onlyFailed ? ' wb-strip__item--on' : ''
                }`}
                onClick={() => setOnlyFailed((prev) => !prev)}
                title="只看失败的运行"
              >
                失败 <b>{formatCount(stats?.failed)}</b>
              </button>
            )}
            {(stats?.running ?? 0) > 0 && (
              <span className="wb-strip__item">
                进行中 <b>{formatCount(stats?.running)}</b>
              </span>
            )}
            <span className="wb-strip__item">
              P50 <b>{formatDuration(stats?.p50Ms)}</b>
            </span>
            <span className="wb-strip__item">
              P95 <b>{formatDuration(stats?.p95Ms)}</b>
            </span>
            <span className="wb-strip__item">
              均 token <b>{formatCount(stats?.avgTokens)}</b>
            </span>
            {onlyFailed && (
              <Button
                type="link"
                size="small"
                className="wb-strip__inline-link"
                onClick={() => navigate('/app/traces?status=FAILED')}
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

          {/* 趋势：数据来自后端按天分桶，不是前端猜的 */}
          {stats && stats.daily.length > 0 && (
            <div className="wb-trend">
              <div className="wb-trend__head">
                <span>每天运行次数</span>
                <span className="wb-trend__peak">峰值 {peakOf(stats)} 次</span>
              </div>
              <div className="wb-trend__bars">
                {stats.daily.map((point, index) => {
                  const peak = peakOf(stats) || 1;
                  const height = Math.max(2, Math.round((point.count / peak) * 100));
                  return (
                    <div
                      key={point.day}
                      className="wb-trend__bar"
                      title={`${point.day}：${point.count} 次${point.failed > 0 ? `，失败 ${point.failed}` : ''}`}
                    >
                      <span
                        className={`wb-trend__fill${point.failed > 0 ? ' wb-trend__fill--hint' : ''}`}
                        style={{
                          height: `${height}%`,
                          // 错开生长：按索引给延迟，整条趋势约 420ms 长完。
                          // 窗口切到 30 天时柱数变多，单根延迟相应压缩，总时长不失控。
                          animationDelay: `${Math.round(
                            (index * Math.min(20, 380 / stats.daily.length)) 
                          )}ms`,
                        }}
                      />
                      <span className="wb-trend__tick">{point.day.slice(8)}</span>
                    </div>
                  );
                })}
              </div>
            </div>
          )}
        </div>

        <div className="wb-body">
          <section className="wb-activity">
            <div className="wb-section-head">
              <h2>{onlyFailed ? '失败的运行' : '最近活动'}</h2>
              {onlyFailed && (
                <button
                  type="button"
                  className="wb-section-head__reset"
                  onClick={() => setOnlyFailed(false)}
                >
                  显示全部
                </button>
              )}
              {error && <span className="wb-section-head__err">{error}</span>}
            </div>

            {loading && <div className="wb-placeholder">正在加载…</div>}

            {/*
              key 里带上 onlyFailed 与 days：切换筛选或时间窗口时让容器重建，
              触发一次整体淡入，而不是列表内容瞬间跳变。
              用户点"只看失败"后能明确感到"换了一批数据"。
            */}
            <div className="wb-activity__list" key={`${onlyFailed ? 'fail' : 'all'}-${days}`}>
              {!loading && activities.length === 0 && !error && (
                <div className="wb-empty">
                  <div className="wb-empty__title">
                    {onlyFailed ? '这段时间没有失败的运行' : '还没有运行记录'}
                  </div>
                  <div className="wb-empty__desc">
                    {onlyFailed
                      ? `近 ${stats?.days ?? days} 天的运行都成功了。`
                      : '去对话页发起一次提问，这里就会出现那一轮的执行链路。'}
                  </div>
                  <Button
                    type="primary"
                    onClick={() => navigate(onlyFailed ? '/app/traces' : '/app/chat')}
                  >
                    {onlyFailed ? '去链路列表' : '开始第一次对话'}
                  </Button>
                </div>
              )}

              {/* 数字列没有标签就是四个裸数字；一行表头把列含义说清楚，
                  窄屏下这行隐藏（那里数字自带说明） */}
              {activities.length > 0 && (
                <div className="wb-row wb-row--head" aria-hidden="true">
                  <span className="wb-row__time">时间</span>
                  <span className="wb-row__main">运行</span>
                  <span className="wb-row__cell">耗时</span>
                  <span className="wb-row__cell">模型</span>
                  <span className="wb-row__cell">工具</span>
                  <span className="wb-row__cell">引用</span>
                  <span />
                </div>
              )}

              {activities.map((item) => (
                <ActivityRow
                  key={item.traceId}
                  item={item}
                  onOpen={() => navigate(`/app/traces/${item.traceId}`)}
                />
              ))}
            </div>

            {!loading && !onlyFailed && failedInList === 0 && (stats?.failed ?? 0) > 0 && (
              <div className="wb-activity__note">
                最近 {allActivities.length} 条里没有失败，但近 {stats?.days} 天有{' '}
                {formatCount(stats?.failed)} 次失败——它们在更早的位置。
              </div>
            )}
          </section>

          <aside className="wb-side">
            <div className="wb-section-head">
              <h2>你的资源</h2>
            </div>
            <div className="wb-res">
              <ResourceRow
                label="Agent"
                value={resources.agents}
                onClick={() => navigate('/app/agents')}
              />
              <ResourceRow
                label="会话"
                value={resources.conversations}
                onClick={() => navigate('/app/chat')}
              />
              <ResourceRow
                label="知识库"
                value={resources.knowledgeBases}
                onClick={() => navigate('/app/knowledge')}
              />
              <ResourceRow
                label="工作流"
                value={resources.workflows}
                emptyHint="去创建"
                onClick={() => navigate('/app/workflow')}
              />
            </div>

            <div className="wb-section-head" style={{ marginTop: 22 }}>
              <h2>试着用起来</h2>
            </div>
            <div className="wb-links">
              <button type="button" className="wb-link" onClick={() => navigate('/app/keys')}>
                <span>用 SDK 调用</span>
                <span className="wb-link__hint">创建 API Key</span>
              </button>
              <button type="button" className="wb-link" onClick={() => navigate('/app/try')}>
                <span>API 试用</span>
                <span className="wb-link__hint">不写代码验证接口</span>
              </button>
              <button type="button" className="wb-link" onClick={() => navigate('/app/docs')}>
                <span>接口文档</span>
                <span className="wb-link__hint">7 类 SSE 事件说明</span>
              </button>
            </div>
          </aside>
        </div>
      </div>
    </div>
  );
}

function peakOf(stats: WorkbenchStats): number {
  return stats.daily.reduce((max, point) => Math.max(max, point.count), 0);
}

/**
 * 一条活动。
 *
 * 宽屏下这里按列排：时间 | 摘要 | 耗时 | 模型 | 工具 | 引用。
 * 不把四个数字挤在标题下面，是因为活动区会随视口铺到 1600px 以上，
 * 两行式布局会让标题与右侧箭头之间空出巨大缝隙；
 * 分列之后每一列的宽度都有内容支撑，扫读时数字还能纵向对齐比较。
 * 窄屏（<=1080）退回两行式，靠 CSS 完成，不改 DOM 结构。
 */
function ActivityRow({ item, onOpen }: { item: ActivityItem; onOpen: () => void }) {
  const failed = item.status === 'FAILED' || item.status === 'TIMEOUT';

  return (
    <button
      type="button"
      className={`wb-row${failed ? ' wb-row--failed' : ''}`}
      onClick={onOpen}
    >
      <span className="wb-row__time">{relativeTime(item.startedAt)}</span>

      <span className="wb-row__main">
        <span className="wb-row__line">
          <TraceStatusTag status={item.status} />
          <span className="wb-row__title">{item.title}</span>
        </span>
        {failed && item.errorMessage && (
          <span className="wb-row__err">{item.errorMessage}</span>
        )}
      </span>

      {/*
        失败的运行常常没有耗时与模型调用（没跑到那一步），
        这些格子留空而不是写 0 —— 0 会被读成"很快"或"没调用模型"。
      */}
      <span className="wb-row__cell">
        {item.durationMs != null ? formatDuration(item.durationMs) : ''}
      </span>
      <span className="wb-row__cell">
        {(item.llmCallCount ?? 0) > 0 ? formatCount(item.llmCallCount) : ''}
      </span>
      <span className="wb-row__cell">
        {(item.toolCallCount ?? 0) > 0 ? formatCount(item.toolCallCount) : ''}
      </span>
      <span className="wb-row__cell">
        {(item.referenceCount ?? 0) > 0 ? formatCount(item.referenceCount) : ''}
      </span>

      <span className="wb-row__go" aria-hidden="true">
        <ArrowRightOutlined />
      </span>
    </button>
  );
}

/** 资源计数行；拿不到数字时显示"—"，不显示 0（0 与未知是两回事） */
function ResourceRow({
  label,
  value,
  emptyHint,
  onClick,
}: {
  label: string;
  value: number | null;
  emptyHint?: string;
  onClick: () => void;
}) {
  const isZero = value === 0;
  return (
    <button type="button" className="wb-res__row" onClick={onClick}>
      <span className="wb-res__label">{label}</span>
      <span className={`wb-res__value${isZero && emptyHint ? ' wb-res__value--hint' : ''}`}>
        {value == null ? '—' : isZero && emptyHint ? emptyHint : formatCount(value)}
      </span>
    </button>
  );
}
import { useCallback, useEffect, useMemo, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { Alert, Button, Typography } from 'antd';

import {
  getTrace,
  getTracePluginInvocations,
  getTraceRetrievals,
  getTraceWorkflowRuns,
  type TraceItem,
  type TracePluginInvocation,
  type TraceRetrieval,
  type TraceWorkflowRun,
} from '../api/traces';
import TraceStatusTag from '../components/trace/TraceStatusTag';
import TraceWaterfall from '../components/trace/TraceWaterfall';
import TraceInspector from '../components/trace/TraceInspector';
import PageLoading from '../components/PageLoading';
import { errorTextOf } from '../utils/errorType';
import { buildTraceTimeline } from '../utils/traceSpans';
import {
  finishReasonText,
  formatCount,
  formatDateTime,
  formatDuration,
  sourceText,
} from '../utils/traceFormat';
import '../styles/trace.css';

const { Text } = Typography;

/**
 * 行数不超过这个值时，画布按内容高度收住而不撑满一屏。
 *
 * 6 这个数字来自实测：每行 34px（对话行 48px），6 行约 218px 加轴高，
 * 再往上撑满 781px 就会开始出现大片纯空白。超过 6 行时，撑满
 * 反而合理——内容足够多，滚动也才有意义。
 */
const COMPACT_ROW_LIMIT = 6;

/**
 * 链路详情：一块时间轴画布 + 一个检视面板。
 *
 * 为什么不用标签页：切走标签就看不到"检索发生在插件之前还是之后"，
 * 而那正是链路追踪唯一要回答的问题。画布常驻、右侧换内容，
 * 才能保持"看形状 → 点一行 → 看细节"的循环不被打断。
 *
 * 四个请求并发拉取；汇总失败才整页报错，子资源为空是正常状态。
 */
export default function TraceDetailPage() {
  const { traceId = '' } = useParams();
  const navigate = useNavigate();

  const [trace, setTrace] = useState<TraceItem | null>(null);
  const [plugins, setPlugins] = useState<TracePluginInvocation[]>([]);
  const [retrievals, setRetrievals] = useState<TraceRetrieval[]>([]);
  const [runs, setRuns] = useState<TraceWorkflowRun[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selectedId, setSelectedId] = useState('conversation');

  const load = useCallback(async () => {
    if (!traceId) return;
    setLoading(true);
    setError(null);
    // silent：错误由页面内 Alert 呈现，不让四个并发请求各弹一次提示
    const silent = { silent: true };
    try {
      // 先查汇总：它同时承担归属校验，40400 时下面三条一定也失败，没必要发
      const t = await getTrace(traceId, silent);
      setTrace(t);
      const [p, r, w] = await Promise.all([
        getTracePluginInvocations(traceId, silent),
        getTraceRetrievals(traceId, silent),
        getTraceWorkflowRuns(traceId, silent),
      ]);
      setPlugins(p ?? []);
      setRetrievals(r ?? []);
      setRuns(w ?? []);
    } catch (e) {
      setTrace(null);
      setError(errorTextOf(e, '加载链路详情失败'));
    } finally {
      setLoading(false);
    }
  }, [traceId]);

  useEffect(() => {
    void load();
  }, [load]);

  const timeline = useMemo(
    () =>
      trace
        ? buildTraceTimeline({ trace, plugins, retrievals, runs })
        : { spans: [], totalMs: 1, ttftMs: null, callsDuringWait: 0 },
    [trace, plugins, retrievals, runs]
  );

  // 重新加载后选中行可能已经不存在（换了链路），退回对话行，避免右侧空着
  const selectedSpan = useMemo(
    () => timeline.spans.find((s) => s.id === selectedId) ?? timeline.spans[0] ?? null,
    [timeline.spans, selectedId]
  );

  if (loading) {
    return <PageLoading />;
  }

  if (error || !trace) {
    return (
      <div className="trace-page">
        <div className="trace-shell">
          <Alert
            type="error"
            showIcon
            message="链路打不开"
            description={
              error ?? '链路不存在，或者它不属于当前账号（后端对这两种情况统一返回 40400）。'
            }
            action={
              <Button onClick={() => void load()} size="small">
                重试
              </Button>
            }
          />
          <div style={{ marginTop: 12 }}>
            <Button type="link" style={{ padding: 0 }} onClick={() => navigate('/app/traces')}>
              返回链路列表
            </Button>
          </div>
        </div>
      </div>
    );
  }

  const childSpans = timeline.spans.filter((s) => s.depth === 1);

  /*
    首响应优先用 firstReasoningMs（含思维链），它是用户真正感知到的响应时间。

    为什么首响应要优先：推理模型会先吐几秒思维链再出正文。若把 firstTokenMs
    （正文首字）当主指标，用户会看到「首 token 6.69s」而实际 0.68s 屏幕就动了，
    体验被显示成比实际差约 10 倍。

    历史数据没有 firstReasoningMs，此时回落 firstTokenMs 并在 UI 上标注，
    而不是静默切换——两个口径混进同一个数字会让趋势对比失真。
  */
  const hasReasoning = trace.firstReasoningMs != null;
  const firstResponseMs = hasReasoning ? trace.firstReasoningMs : trace.firstTokenMs;
  const firstResponseShare =
    firstResponseMs != null && trace.durationMs != null && trace.durationMs > 0
      ? Math.round((firstResponseMs / trace.durationMs) * 100)
      : null;
  const answerShare =
    trace.firstTokenMs != null && trace.durationMs != null && trace.durationMs > 0
      ? Math.round((trace.firstTokenMs / trace.durationMs) * 100)
      : null;
  // 超过 5 秒染红：这是用户能明显感到"卡"的量级，不是随便挑的阈值
  const isSlow = trace.durationMs != null && trace.durationMs > 5000;

  const isCompact = timeline.spans.length <= COMPACT_ROW_LIMIT;

  // 被 max_tokens 截断：finish_reason=length。
  // 推理模型把思考也算进输出预算，长推理会把预算吃光，正文可能一个字都没有。
  // 这种情况 status 仍是 SUCCEEDED，光看状态标签完全看不出问题，必须单独提示。
  const truncated = trace.finishReason === 'length';
  // 思考占输出预算的比例：一眼看出「预算花在思考上还是正文上」
  const reasoningShare =
    trace.reasoningTokens != null &&
    trace.completionTokens != null &&
    trace.completionTokens > 0
      ? Math.round((trace.reasoningTokens / trace.completionTokens) * 100)
      : null;

  return (
    <div className={`trace-page${isCompact ? ' trace-page--compact' : ''}`}>
      <div className="trace-shell">
        <div className="trace-head">
          <button type="button" className="trace-head__back" onClick={() => navigate('/app/traces')}>
            返回列表
          </button>
          <TraceStatusTag status={trace.status} />
          <Text className="trace-head__id" copyable={{ text: trace.traceId }}>
            {trace.traceId}
          </Text>

          {truncated && (
            <Alert
              type="warning"
              showIcon
              className="trace-head__alert"
              message="本轮回答被 max_tokens 截断"
              description={
                reasoningShare != null && reasoningShare >= 50
                  ? `输出预算的 ${reasoningShare}% 花在了思考过程上，正文可能不完整甚至为空。`
                    + ' 建议简化问题，或在 Agent 配置里调大 maxTokens。'
                  : '输出已达上限，正文可能不完整。建议调大 Agent 的 maxTokens。'
              }
            />
          )}

          {/*
            两层：总耗时与首 token 是判断"这轮慢不慢"的主证据，
            调用次数是辅助信息。之前八个指标同一字号排一行，
            每个都不突出，读者得自己找重点。
          */}
          <div className="trace-head__metrics">
            <div className="trace-head__primary">
              <div className="trace-head__metric trace-head__metric--hero">
                <b className={isSlow ? 'is-slow' : ''}>{formatDuration(trace.durationMs)}</b>
                <span>总耗时</span>
              </div>
              <div className="trace-head__metric trace-head__metric--hero2">
                <b>{formatDuration(firstResponseMs)}</b>
                <span>
                  首响应{firstResponseShare != null ? `（占 ${firstResponseShare}%）` : ''}
                </span>
              </div>
              {/*
                首答案只在有思维链时单独展示：非推理模型两个值相等，
                并排显示两个一样的数字纯属噪音。
                title 里说明口径差异，免得被当成重复指标。
              */}
              {hasReasoning && trace.firstTokenMs != null && (
                <div className="trace-head__metric trace-head__metric--hero2"
                     title="正文第一个字的到达时间。与「首响应」的差值就是模型思考的时间">
                  <b>{formatDuration(trace.firstTokenMs)}</b>
                  <span>首答案{answerShare != null ? `（占 ${answerShare}%）` : ''}</span>
                </div>
              )}
            </div>
            <div className="trace-head__secondary">
              {/*
                prepare 耗时：请求线程内落库 + 持会话行锁的时间。
                它在首响应之前，是「用户点击到前端收到 start 帧」这段空白期。
                只在有值时显示 —— 历史数据没测过，满屏破折号是噪音。
              */}
              {trace.prepareCostMs != null && (
                <div className="trace-head__metric"
                     title="请求线程内落库并持有会话行锁的时间，发生在首响应之前">
                  <b>{formatDuration(trace.prepareCostMs)}</b>
                  <span>准备</span>
                </div>
              )}
              {/*
                压缩耗时：0 表示本轮未触发压缩。显式显示 0，
                与「历史数据没测过」的 null 区分开。
              */}
              {trace.compressCostMs != null && trace.compressCostMs > 0 && (
                <div className="trace-head__metric"
                     title="上下文压缩耗时：压缩要额外调一次模型，直接计入首响应之前">
                  <b>{formatDuration(trace.compressCostMs)}</b>
                  <span>压缩</span>
                </div>
              )}
              <div className="trace-head__metric">
                <b>{formatCount(trace.llmCallCount)}</b>
                <span>次模型</span>
              </div>
              {/*
                工具指标带失败态：toolCallCount 只说明"调用了几次"，
                全失败时它同样是 3，看起来和全部成功一模一样。
                这里把失败数并进同一个指标，有失败时染红并显式标注。
              */}
              <div
                className={`trace-head__metric${
                  (trace.toolFailedCount ?? 0) > 0 ? ' trace-head__metric--bad' : ''
                }`}
              >
                <b>{formatCount(trace.toolCallCount)}</b>
                <span>
                  次工具
                  {(trace.toolFailedCount ?? 0) > 0
                    ? `（${formatCount(trace.toolFailedCount)} 次失败）`
                    : ''}
                </span>
              </div>
              <div className="trace-head__metric">
                <b>{formatCount(trace.referenceCount)}</b>
                <span>条引用</span>
              </div>
              {trace.conversationId && (
                <Button
                  size="small"
                  onClick={() => navigate(`/app/chat/${trace.conversationId}`)}
                >
                  打开会话
                </Button>
              )}
            </div>
          </div>
        </div>

        <div className="trace-meta">
          <div className="trace-meta__item">
            <span className="trace-meta__label">开始</span>
            <span className="trace-meta__value">{formatDateTime(trace.startedAt)}</span>
          </div>
          <div className="trace-meta__item">
            <span className="trace-meta__label">结束</span>
            <span className="trace-meta__value">{formatDateTime(trace.finishedAt)}</span>
          </div>
          <div className="trace-meta__item">
            <span className="trace-meta__label">来源</span>
            <span className="trace-meta__value">{sourceText(trace.traceSource)}</span>
          </div>
          <div className="trace-meta__item">
            <span className="trace-meta__label">模型</span>
            <span className="trace-meta__value">{trace.modelName ?? '—'}</span>
          </div>
          <div className="trace-meta__item">
            <span className="trace-meta__label">token</span>
            <span className="trace-meta__value">
              {formatCount(trace.totalTokens)}（入 {formatCount(trace.promptTokens)} / 出{' '}
              {formatCount(trace.completionTokens)}）
              {/*
                推理模型把思考也计入输出预算。只显示「出 N」看不出钱花在哪，
                补一个思考占比才能区分「正文被打断」与「预算被思考吃光」。
                历史数据 reasoningTokens 为 0 或不存在时不显示，避免噪音。
              */}
              {(trace.reasoningTokens ?? 0) > 0 && (
                <span className="trace-meta__hint">
                  其中思考 {formatCount(trace.reasoningTokens)}
                  {reasoningShare != null ? `（${reasoningShare}%）` : ''}
                </span>
              )}
            </span>
          </div>
          {trace.finishReason && (
            <div className="trace-meta__item">
              <span className="trace-meta__label">结束原因</span>
              <span className="trace-meta__value">
                {finishReasonText(trace.finishReason)}
              </span>
            </div>
          )}
          <div className="trace-meta__item">
            <span className="trace-meta__label">会话</span>
            <span className="trace-meta__value">{trace.conversationId ?? '—'}</span>
          </div>
          <div className="trace-meta__item">
            <span className="trace-meta__label">Agent</span>
            <span className="trace-meta__value">{trace.agentId ?? '—'}</span>
          </div>
          <div className="trace-meta__item">
            <span className="trace-meta__label">父链路</span>
            <span className="trace-meta__value">{trace.parentTraceId ?? '顶层'}</span>
          </div>
        </div>

        {trace.errorMessage && (
          <Alert
            type="error"
            showIcon
            style={{ marginTop: 14 }}
            message={`执行失败${trace.errorCode ? `（错误码 ${trace.errorCode}）` : ''}`}
            description={trace.errorMessage}
          />
        )}

        {/*
          短链路（行少）时不把画布撑满一屏：3 行数据放在 781px 画布里会剩下
          600 多像素纯空白，比滚动更刺眼。改为"画布贴着内容、检视面板吃掉剩余"，
          两块空白就合并成一件事解决。长链路仍撑满并在内部滚动。
        */}
        <div className={`trace-layout${isCompact ? ' trace-layout--compact' : ''}`}>
          <div className="trace-layout__canvas">
            <TraceWaterfall
              spans={timeline.spans}
              totalMs={timeline.totalMs}
              ttftMs={timeline.ttftMs}
              selectedId={selectedSpan?.id ?? 'conversation'}
              onSelect={setSelectedId}
            />
            {childSpans.length === 0 && (
              <div className="trace-empty-hint">
                这一轮没有触发插件、知识库检索或工作流，时间都花在模型上。
              </div>
            )}
          </div>
          <TraceInspector span={selectedSpan} timeline={timeline} />
        </div>
      </div>
    </div>
  );
}
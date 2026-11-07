import type { TraceSpan } from '../../utils/traceSpans';
import { formatDuration } from '../../utils/traceFormat';

interface TraceWaterfallProps {
  spans: TraceSpan[];
  totalMs: number;
  ttftMs: number | null;
  selectedId: string;
  onSelect: (id: string) => void;
}

const KIND_LABEL: Record<TraceSpan['kind'], string> = {
  conversation: '对话',
  'llm-wait': '等待',
  'llm-gen': '生成',
  plugin: '插件',
  retrieval: '检索',
  workflow: '工作流',
  node: '节点',
};

/** 横轴刻度文案：不足 1 秒用毫秒，之后用秒，避免出现 0.0333333s 这种读数 */
function axisLabel(ms: number): string {
  if (ms <= 0) return '0';
  if (ms < 1000) return `${Math.round(ms)}ms`;
  const seconds = ms / 1000;
  return seconds < 10 ? `${seconds.toFixed(1)}s` : `${Math.round(seconds)}s`;
}

/**
 * 时间轴画布。
 *
 * 这里唯一的信息编码是"位置=开始时刻、长度=耗时"，所以：
 * - 不画阴影、不用圆角差异区分层级，层级只靠缩进与字号；
 * - 条形颜色只表示状态，不表示类型（类型靠左侧文字标签），一个通道只编码一种信息；
 * - 最小宽度 3px：0ms 的节点（工作流 start/end 常见）也要能看见，否则用户以为漏数据。
 *
 * 对话行单独处理：它分成"等待首 token"和"生成"两段，并在首 token 时刻打竖线。
 * 这两段与插件/检索在时间上是重叠的，所以不单独成行，否则会被误读成串行。
 */
export default function TraceWaterfall({
  spans,
  totalMs,
  ttftMs,
  selectedId,
  onSelect,
}: TraceWaterfallProps) {
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((ratio) => ratio * totalMs);
  // 首 token 在轴上的位置：对话行内用它切两段，绘图区里用它当竖向坐标
  const ttftPct = ttftMs != null ? (ttftMs / totalMs) * 100 : null;

  return (
    <div className="trace-canvas">
      <div className="trace-canvas__axis">
        <div className="trace-canvas__axis-spacer">相对开始</div>
        <div className="trace-canvas__axis-ticks">
          {ticks.map((tick, index) => {
            const ratio = index / (ticks.length - 1);
            return (
              <span
                key={tick}
                className="trace-canvas__tick"
                style={{
                  left: `${ratio * 100}%`,
                  // 首尾各自贴边，中间的居中，否则第一个标签会跑出画布
                  transform: `translate(${ratio === 0 ? 0 : ratio === 1 ? -100 : -50}%, -50%)`,
                }}
              >
                {axisLabel(tick)}
              </span>
            );
          })}
        </div>
        <div className="trace-canvas__axis-dur">耗时</div>
      </div>

      <div className="trace-canvas__rows">
        {spans.map((span) => {
          const selected = span.id === selectedId;
          const startPct = (span.startMs / totalMs) * 100;
          const widthPct = (span.durationMs / totalMs) * 100;
          const isConversation = span.kind === 'conversation';
          const waitPct = isConversation ? ttftPct : null;

          return (
            <button
              key={span.id}
              type="button"
              className={`trace-row trace-row--${span.kind}`}
              aria-current={selected ? 'true' : undefined}
              onClick={() => onSelect(span.id)}
            >
              <span className="trace-row__label" style={{ paddingLeft: 10 + span.depth * 18 }}>
                <span className="trace-row__kind">{KIND_LABEL[span.kind]}</span>
                <span className="trace-row__title">{span.title}</span>
                {span.sub && <span className="trace-row__sub">{span.sub}</span>}
              </span>

              <span className="trace-row__track">
                {isConversation && waitPct != null ? (
                  <>
                    <span
                      className="trace-bar trace-bar--wait"
                      style={{ left: 0, width: `${waitPct}%` }}
                    >
                      {waitPct > 16 && <span className="trace-bar__label">等待首 token</span>}
                    </span>
                    <span
                      className="trace-bar trace-bar--gen"
                      style={{ left: `${waitPct}%`, width: `${Math.max(100 - waitPct, 0.4)}%` }}
                    >
                      {100 - waitPct > 16 && <span className="trace-bar__label">生成</span>}
                    </span>
                  </>
                ) : (
                  <span
                    className={`trace-bar trace-bar--${span.status}`}
                    style={{ left: `${startPct}%`, width: `${Math.max(widthPct, 0.4)}%` }}
                  >
                    {widthPct > 13 && (
                      <span className="trace-bar__label">
                        {span.depth === 0 ? `${formatDuration(span.durationMs)}` : ''}
                      </span>
                    )}
                  </span>
                )}
                {isConversation && waitPct != null && (
                  <span className="trace-ttft-mark" style={{ left: `${waitPct}%` }} />
                )}
              </span>

              <span className="trace-row__duration">{formatDuration(span.durationMs)}</span>
            </button>
          );
        })}

        {/*
          画布被撑高时，用网格把剩余空间交代成绘图区，而不是一片空白。
          首 token 竖线顺势延伸到底：它本来就是一个时间坐标，行少的时候
          这根线让"等待 vs 生成"的分界仍然立得住。
        */}
        <div className="trace-canvas__plot-fill" aria-hidden="true">
          {ttftPct != null && (
            <>
              <span className="trace-ttft-axis" style={{ left: `${ttftPct}%` }} />
              <span className="trace-ttft-axis-label" style={{ left: `${ttftPct}%` }}>
                首 token
              </span>
            </>
          )}
          {/*
            把"这里为什么是空的"直接写出来。
            一行灰字比一大片纯白诚实：读者看到的是"本轮只有这么多事件"，
            而不是"这个图是不是没加载完"。
          */}
          <span className="trace-canvas__plot-note">
            本轮共 {spans.length} 个事件，其余时间没有可画的活动
          </span>
        </div>
      </div>
    </div>
  );
}
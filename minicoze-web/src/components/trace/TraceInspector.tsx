import { Space, Tag, Typography } from 'antd';
import type { ReactNode } from 'react';

import JsonBlock from './JsonBlock';
import TraceStatusTag from './TraceStatusTag';
import type { TraceSpan, TraceTimeline } from '../../utils/traceSpans';
import { formatCount, formatDateTime, formatDuration } from '../../utils/traceFormat';

const { Text } = Typography;

interface TraceInspectorProps {
  span: TraceSpan | null;
  timeline: TraceTimeline;
}

const KIND_TITLE: Record<TraceSpan['kind'], string> = {
  conversation: '这一轮对话',
  'llm-wait': '等待首 token',
  'llm-gen': '生成',
  plugin: '插件调用',
  retrieval: '知识库检索',
  workflow: '工作流运行',
  node: '工作流节点',
};

function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="trace-field">
      <span className="trace-field__label">{label}</span>
      <span className="trace-field__value">{children}</span>
    </div>
  );
}

function JsonSection({ title, value }: { title: string; value: unknown }) {
  return (
    <div className="trace-json">
      <div className="trace-json__head">{title}</div>
      <JsonBlock value={value} maxHeight={220} />
    </div>
  );
}

/**
 * 检视面板：画布选中的那一行到底发生了什么。
 *
 * 设计上刻意做成"只读的详情栏"而不是弹窗：
 * 排查链路时永远是"看图形 → 点一行 → 看细节 → 再看图形"的循环，
 * 弹窗会打断这个循环，并且把画布盖住。
 */
export default function TraceInspector({ span, timeline }: TraceInspectorProps) {
  if (!span) {
    return (
      <aside className="trace-inspector">
        <div className="trace-inspector__body">
          <Text type="secondary">在左侧画布上点一行，这里显示它的入参、出参与耗时。</Text>
        </div>
      </aside>
    );
  }

  const detail = span.detail;
  const verdict = buildVerdict(span, timeline);

  return (
    <aside className="trace-inspector">
      <div className="trace-inspector__head">
        <div className="trace-inspector__kind">{KIND_TITLE[span.kind]}</div>
        <div className="trace-inspector__title">{span.title}</div>
        <Space size={6} wrap style={{ marginTop: 8 }}>
          <TraceStatusTag status={statusForTag(span)} />
          <Tag className="trace-tag-mono">{formatDuration(span.durationMs)}</Tag>
          <Tag className="trace-tag-mono">+{Math.round(span.startMs)}ms 起</Tag>
        </Space>
        {/*
          一句结论。下面有十几个字段，读者要先自己算才知道"慢在哪"。
          把最该先知道的那件事放到最上面，字段退居为证据。
        */}
        {verdict && <div className="trace-inspector__verdict">{verdict}</div>}
      </div>

      <div className="trace-inspector__body">
        {detail.type === 'conversation' && (
          <>
            <Field label="链路">{detail.trace.traceId}</Field>
            <Field label="开始">{formatDateTime(detail.trace.startedAt)}</Field>
            <Field label="结束">{formatDateTime(detail.trace.finishedAt)}</Field>
            <Field label="模型">{detail.trace.modelName ?? '—'}</Field>
            <Field label="模型调用">{formatCount(detail.trace.llmCallCount)} 次</Field>
            <Field label="工具调用">{formatCount(detail.trace.toolCallCount)} 次</Field>
            <Field label="知识库引用">{formatCount(detail.trace.referenceCount)} 条</Field>
            <Field label="token">
              {formatCount(detail.trace.totalTokens)}（入 {formatCount(detail.trace.promptTokens)}{' '}
              / 出 {formatCount(detail.trace.completionTokens)}）
            </Field>
            {timeline.ttftMs != null && (
              <Field label="首 token">{formatDuration(timeline.ttftMs)}</Field>
            )}
            <Field label="会话">{detail.trace.conversationId ?? '—'}</Field>
            <Field label="Agent">{detail.trace.agentId ?? '—'}</Field>
            {detail.trace.errorMessage && (
              <div className="trace-inspector__error">
                {detail.trace.errorCode ? `[${detail.trace.errorCode}] ` : ''}
                {detail.trace.errorMessage}
              </div>
            )}
            <div className="trace-json">
              <div className="trace-json__head">本轮输入</div>
              <JsonBlock value={detail.trace.inputText} emptyText="无输入文本" maxHeight={180} />
            </div>
          </>
        )}

        {detail.type === 'plugin' && (
          <>
            <Field label="插件">{detail.plugin.pluginName ?? `插件 ${detail.plugin.pluginId ?? '—'}`}</Field>
            <Field label="工具码">{detail.plugin.toolCode}</Field>
            <Field label="状态">{detail.plugin.status}</Field>
            <Field label="toolCall">{detail.plugin.toolCallId ?? '—'}</Field>
            <Field label="message">{detail.plugin.messageId ?? '—'}</Field>
            <Field label="开始">{formatDateTime(detail.plugin.startedAt)}</Field>
            {detail.plugin.error && (
              <div className="trace-inspector__error">{detail.plugin.error}</div>
            )}
            <JsonSection title="调用入参" value={detail.plugin.args} />
            <JsonSection title="调用结果" value={detail.plugin.output} />
          </>
        )}

        {detail.type === 'retrieval' && (
          <>
            <Field label="查询">{detail.retrieval.queryText ?? '—'}</Field>
            <Field label="命中">{formatCount(detail.retrieval.returnedCount)} 条</Field>
            <Field label="topK">{formatCount(detail.retrieval.topK)}</Field>
            <Field label="相似度下限">
              {detail.retrieval.minScore != null ? detail.retrieval.minScore.toFixed(2) : '—'}
            </Field>
            <Field label="最高相似度">
              {detail.retrieval.top1Score != null ? detail.retrieval.top1Score.toFixed(3) : '—'}
            </Field>
            <Field label="涉及库">
              {detail.retrieval.kbIds.length ? detail.retrieval.kbIds.join(', ') : '—'}
            </Field>
            <Field label="时间">{formatDateTime(detail.retrieval.createdAt)}</Field>
            <div className="trace-json">
              <div className="trace-json__head">
                命中切片（{detail.retrieval.hitChunkIds.length}）
              </div>
              {detail.retrieval.hitChunkIds.length === 0 ? (
                <Text type="secondary">这次没命中任何切片，检索结果为空是正常返回。</Text>
              ) : (
                <div className="trace-chip-list">
                  {detail.retrieval.hitChunkIds.map((id) => (
                    <span key={id} className="trace-chip">
                      {id}
                    </span>
                  ))}
                </div>
              )}
            </div>
          </>
        )}

        {detail.type === 'workflow' && (
          <>
            <Field label="工作流">{detail.run.workflowName ?? detail.run.workflowId ?? '—'}</Field>
            <Field label="状态">{detail.run.status ?? '—'}</Field>
            <Field label="节点数">{detail.run.nodes.length}</Field>
            <Field label="toolCall">{detail.run.toolCallId ?? '—'}</Field>
            <Field label="开始">{formatDateTime(detail.run.startedAt)}</Field>
            <Field label="结束">{formatDateTime(detail.run.endedAt)}</Field>
            {detail.run.errorMessage && (
              <div className="trace-inspector__error">{detail.run.errorMessage}</div>
            )}
            <JsonSection title="运行入参" value={detail.run.input} />
            <JsonSection title="运行结果" value={detail.run.output} />
          </>
        )}

        {detail.type === 'node' && (
          <>
            <Field label="节点">{detail.node.nodeId ?? '—'}</Field>
            <Field label="类型">{detail.node.nodeType ?? '—'}</Field>
            <Field label="状态">{detail.node.status ?? '—'}</Field>
            <Field label="开始">{formatDateTime(detail.node.startedAt)}</Field>
            <Field label="结束">{formatDateTime(detail.node.endedAt)}</Field>
            <Field label="所属">{detail.run.workflowName ?? detail.run.workflowId ?? '—'}</Field>
            {detail.node.errorMessage && (
              <div className="trace-inspector__error">{detail.node.errorMessage}</div>
            )}
            <JsonSection title="节点入参" value={detail.node.input} />
            <JsonSection title="节点出参" value={detail.node.output} />
          </>
        )}
      </div>
    </aside>
  );
}

/** 画布用简化状态，Tag 组件要后端那套全大写值，这里换回去 */
function statusForTag(span: TraceSpan): string | null {
  switch (span.status) {
    case 'success':
      return 'SUCCEEDED';
    case 'failed':
      return 'FAILED';
    case 'running':
      return 'RUNNING';
    default:
      return null;
  }
}

/**
 * 一句话结论：这一行的时间主要花在哪。
 *
 * 全部来自时间轴上的真实数值，不猜、不夸大。取不到足够信息时返回 null，
 * 面板就不显示这一行——宁可少一句话，也不要编一句看起来对的话。
 */
function buildVerdict(span: TraceSpan, timeline: TraceTimeline): string | null {
  const total = timeline.totalMs;
  if (total <= 0) return null;

  // 对话行：正文首字前的等待占比是最有解释力的数字
  // （实测这类链路 90% 在等模型开始出正文）。
  // 文案用「等正文」而不是「等首 token」：这个分段的起点是 firstTokenMs，
  // 即第一个**正文** token，思维链在此之前已经发出去了。
  if (span.kind === 'conversation' && timeline.ttftMs != null) {
    const share = Math.round((timeline.ttftMs / total) * 100);
    if (share >= 70) {
      return `总耗时里 ${share}% 在等正文，模型开始吐正文前几乎没有并行工作`;
    }
    return `等正文用了 ${formatDuration(timeline.ttftMs)}，其余 ${formatDuration(
      timeline.totalMs - timeline.ttftMs
    )} 在生成`;
  }

  // 检索：命中数与相似度是重点，未命中要说清楚不是错误
  if (span.detail.type === 'retrieval') {
    const r = span.detail.retrieval;
    const took = Math.round((span.durationMs / total) * 100);
    if ((r.returnedCount ?? 0) === 0) {
      return `未命中任何切片，耗时 ${formatDuration(span.durationMs)}（占本轮 ${took}%）`;
    }
    const top1 = r.top1Score != null ? `，最高相似度 ${r.top1Score.toFixed(2)}` : '';
    return `命中 ${r.returnedCount} 条${top1}，耗时 ${formatDuration(span.durationMs)}（占本轮 ${took}%）`;
  }

  // 插件 / 工作流 / 节点：占本轮的比例
  if (span.depth > 0) {
    const took = Math.round((span.durationMs / total) * 100);
    const share = took >= 1 ? `占本轮 ${took}%` : '占本轮比例不到 1%';
    return `耗时 ${formatDuration(span.durationMs)}，${share}`;
  }

  return null;
}
import type { ReactNode } from 'react';
import { DownOutlined } from '@ant-design/icons';
import { AnimatedStatusIcon, type WorkStatus } from './PreviewStatusIcon';
import type { PreviewReference, PreviewToolCall, PreviewMessageStatus } from './previewTypes';

export type ResultState = 'active' | 'success' | 'failed' | 'stopped';

function formatValue(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (typeof value === 'string') return value;
  try {
    return JSON.stringify(value, null, 2);
  } catch {
    return String(value);
  }
}

/**
 * 与对话页同构的折叠结果卡。
 *
 * 用原生 details/summary 而不是 antd Collapse：调试时同时开好几个卡很常见，
 * 原生控件不用受控状态，也不会有动画延迟。
 */
function ResultCard({
  icon,
  title,
  meta,
  state,
  children
}: {
  icon: WorkStatus;
  title: string;
  meta?: string;
  state: ResultState;
  children: ReactNode;
}) {
  return (
    <details className={`preview-result preview-result--${state}`}>
      <summary className="preview-result__summary">
        <AnimatedStatusIcon status={icon} animated={state === 'active'} />
        <span className="preview-result__title">{title}</span>
        {meta && <span className="preview-result__meta">{meta}</span>}
        <DownOutlined className="preview-result__chevron" />
      </summary>
      <div className="preview-result__body">{children}</div>
    </details>
  );
}

function ReferenceList({ references }: { references: PreviewReference[] }) {
  return (
    <div className="preview-reference-list">
      {references.map((reference, index) => (
        <div key={`${reference.chunkId}-${index}`} className="preview-reference-item">
          <strong>{reference.documentName ?? '未命名文档'}</strong>
          <span>Chunk：{reference.chunkId}</span>
          {reference.score !== null && <span>相关度：{reference.score}</span>}
        </div>
      ))}
    </div>
  );
}

function knowledgeState(
  messageStatus: PreviewMessageStatus | undefined,
  toolStatus: PreviewToolCall['status']
): ResultState {
  if (toolStatus === 'FAILED') return 'failed';
  if (toolStatus === 'SUCCESS') return 'success';
  if (messageStatus === 'error') return 'stopped';
  return 'active';
}

function knowledgeCount(tool: PreviewToolCall): number {
  const output =
    tool.output !== null && typeof tool.output === 'object'
      ? (tool.output as Record<string, unknown>)
      : null;
  const chunks = Array.isArray(output?.chunks) ? output.chunks.length : 0;
  return Math.max(tool.references?.length ?? 0, chunks);
}

/** 知识库检索卡：单独一版，因为它要展示命中的片段而不是原始 JSON */
export function KnowledgeResultCard({
  tool,
  messageStatus
}: {
  tool: PreviewToolCall;
  messageStatus?: PreviewMessageStatus;
}) {
  const state = knowledgeState(messageStatus, tool.status);
  const count = knowledgeCount(tool);
  const query = typeof tool.arguments.query === 'string' ? tool.arguments.query : null;

  return (
    <ResultCard
      icon="searching"
      title={state === 'active' ? '正在检索知识库' : '知识库检索'}
      meta={state === 'active' ? undefined : state === 'failed' ? '检索失败' : `${count} 条结果`}
      state={state}
    >
      {query && (
        <div className="preview-result__row">
          <span>检索内容</span>
          <strong>{query}</strong>
        </div>
      )}
      {tool.references && tool.references.length > 0 && (
        <ReferenceList references={tool.references} />
      )}
      {tool.output !== undefined && tool.output !== null && (
        <div className="preview-result__row">
          <span>检索返回</span>
          <pre>{formatValue(tool.output)}</pre>
        </div>
      )}
      {tool.error && <div className="preview-result__error">{tool.error}</div>}
    </ResultCard>
  );
}

/** 普通插件/工具调用卡：参数、结果、耗时都摊开，方便对着调试 */
export function ToolResultCard({
  tool,
  messageStatus
}: {
  tool: PreviewToolCall;
  messageStatus?: PreviewMessageStatus;
}) {
  const state: ResultState =
    tool.status === 'FAILED'
      ? 'failed'
      : tool.status === 'SUCCESS'
        ? 'success'
        : messageStatus === 'error'
          ? 'stopped'
          : 'active';

  const meta =
    state === 'active'
      ? undefined
      : state === 'success'
        ? '已完成'
        : state === 'failed'
          ? '失败'
          : '未完成';

  return (
    <ResultCard
      icon="using_tool"
      title={state === 'active' ? `正在调用 · ${tool.toolName}` : tool.toolName || '工具调用'}
      meta={meta}
      state={state}
    >
      {Object.keys(tool.arguments).length > 0 && (
        <div className="preview-result__row">
          <span>调用参数</span>
          <pre>{formatValue(tool.arguments)}</pre>
        </div>
      )}
      {tool.output !== undefined && tool.output !== null && (
        <div className="preview-result__row">
          <span>执行结果</span>
          <pre>{formatValue(tool.output)}</pre>
        </div>
      )}
      {tool.durationMs !== undefined && (
        <div className="preview-result__row">
          <span>耗时</span>
          <strong>{tool.durationMs}ms</strong>
        </div>
      )}
      {tool.error && <div className="preview-result__error">{tool.error}</div>}
    </ResultCard>
  );
}

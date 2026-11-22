import { useEffect, useRef, useState } from 'react';
import { CloseOutlined, SendOutlined } from '@ant-design/icons';
import { AnswerUsageLine } from './AnswerUsageLine';
import { MarkdownBlock } from './PreviewMarkdown';
import { KnowledgeResultCard, ToolResultCard } from './PreviewResultCards';
import { isKnowledgeTool, type PreviewMessage } from './previewTypes';

interface AgentPreviewPanelProps {
  /** 正在调试的 Agent 名称，显示在头部与气泡上，让「我在测哪个」始终可读 */
  agentName?: string;
  systemPrompt?: string;
  welcomeMessage?: string;
  messages: PreviewMessage[];
  input: string;
  running: boolean;
  /** 正在从后端恢复上次的预览会话，期间显示加载态而不是「可以开始测试」 */
  restoring?: boolean;
  error: string | null;
  saved: boolean;
  onInputChange: (value: string) => void;
  onSend: () => void;
  onReset: () => void;
  onClose: () => void;
}

/**
 * 预览与调试面板。
 *
 * 编辑器右侧的预览列复用对话内容组件，但保留独立的尺寸和滚动边界。
 */
export default function AgentPreviewPanel({
  agentName,
  systemPrompt,
  welcomeMessage,
  messages,
  input,
  running,
  restoring = false,
  error,
  saved,
  onInputChange,
  onSend,
  onReset,
  onClose
}: AgentPreviewPanelProps) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const scrollPinnedRef = useRef(true);
  const dragRef = useRef<{ startY: number; startHeight: number } | null>(null);
  const [composerHeight, setComposerHeight] = useState(130);

  useEffect(() => {
    const node = scrollRef.current;
    if (node && scrollPinnedRef.current) node.scrollTop = node.scrollHeight;
  }, [messages, running, error]);

  const updateComposerHeight = (height: number) => {
    const node = scrollRef.current?.parentElement;
    const available = node?.clientHeight ?? 0;
    const maxByPanel = available > 0 ? Math.max(80, available - 220) : 240;
    setComposerHeight(Math.min(240, maxByPanel, Math.max(80, Math.round(height))));
  };

  const endResize = (event?: PointerEvent) => {
    const target = event?.currentTarget as HTMLElement | undefined;
    if (event && target?.hasPointerCapture(event.pointerId)) target.releasePointerCapture(event.pointerId);
    dragRef.current = null;
    document.body.style.userSelect = '';
  };

  const canSend = saved && input.trim().length > 0 && !running;

  return (
    <section className="agent-preview" aria-label="预览与调试">
      <header className="agent-preview__head">
        <div className="agent-preview__title">
          <span>预览与调试</span>
          <span className="agent-preview__badge">草稿</span>
        </div>
        <div className="agent-preview__head-actions">
          <button
            type="button"
            className="agent-preview__ghost"
            onClick={onReset}
            disabled={messages.length === 0 || running}
          >
            清空
          </button>
          <button
            type="button"
            className="agent-preview__icon"
            onClick={onClose}
            aria-label="关闭预览与调试"
          >
            <CloseOutlined />
          </button>
        </div>
      </header>

      {systemPrompt?.trim() && (
        <details className="agent-preview__prompt">
          <summary>当前行为设定</summary>
          <div>{systemPrompt}</div>
        </details>
      )}

      <div
        className="agent-preview__scroll"
        ref={scrollRef}
        onScroll={(event) => {
          const node = event.currentTarget;
          scrollPinnedRef.current = node.scrollHeight - node.scrollTop - node.clientHeight < 24;
        }}
      >
        {restoring ? (
          // 明确告诉用户「在找历史」，而不是先闪一下空白再跳出来
          <div className="agent-preview__empty">
            <span className="agent-preview__typing" aria-label="正在恢复上次的对话">
              <i />
              <i />
              <i />
            </span>
            <p className="agent-preview__empty-hint">正在恢复上次的对话…</p>
          </div>
        ) : messages.length === 0 ? (
          <div className="agent-preview__empty">
            <p className="agent-preview__empty-title">
              {saved ? '可以开始测试了' : '先保存配置，再测试效果'}
            </p>
            <p className="agent-preview__empty-hint">
              {saved
                ? '每条消息都会以草稿配置真实调用一次模型，用的就是你现在的参数。'
                : '预览会按当前草稿调用模型，还没保存过就没有可以试的配置。'}
            </p>
            {saved && welcomeMessage?.trim() && (
              <div className="agent-preview__welcome">
                <span className="agent-preview__role">{agentName || 'Agent'}</span>
                <div className="agent-preview__bubble"><MarkdownBlock content={welcomeMessage} /></div>
              </div>
            )}
            {agentName && <span className="agent-preview__empty-agent">{agentName}</span>}
          </div>
        ) : (
          messages.map((message, index) => (
            <PreviewBubble
              key={index}
              message={message}
              agentName={agentName}
              streaming={running && index === messages.length - 1}
            />
          ))
        )}

        {error && (
          <div className="agent-preview__error" role="alert">
            {error}
          </div>
        )}
      </div>

      <div className={`agent-preview__composer${composerHeight < 100 ? ' is-compact' : ''}`} style={{ height: composerHeight }}>
        <button
          type="button"
          className="agent-preview__resize-handle"
          role="slider"
          aria-label="调整消息输入模块高度"
          aria-valuemin={80}
          aria-valuemax={240}
          aria-valuenow={composerHeight}
          onDoubleClick={() => setComposerHeight(130)}
          onKeyDown={(event) => {
            if (event.key === 'ArrowUp' || event.key === 'ArrowDown') {
              event.preventDefault();
              updateComposerHeight(composerHeight + (event.key === 'ArrowUp' ? 10 : -10));
            }
          }}
          onPointerDown={(event) => {
            dragRef.current = { startY: event.clientY, startHeight: composerHeight };
            event.currentTarget.setPointerCapture(event.pointerId);
            document.body.style.userSelect = 'none';
          }}
          onPointerMove={(event) => {
            if (dragRef.current) updateComposerHeight(dragRef.current.startHeight - (event.clientY - dragRef.current.startY));
          }}
          onPointerUp={(event) => endResize(event.nativeEvent)}
          onPointerCancel={(event) => endResize(event.nativeEvent)}
        ><span aria-hidden="true" /></button>
        <div className="agent-preview__composer-box">
          <textarea
            className="agent-preview__input"
            value={input}
            rows={2}
            placeholder={saved ? '输入消息测试草稿' : '保存配置后可发送消息'}
            disabled={running || !saved}
            onChange={(event) => onInputChange(event.target.value)}
            onKeyDown={(event) => {
              // Enter 发送、Shift+Enter 换行，与对话页一致
              if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
                event.preventDefault();
                if (canSend) onSend();
              }
            }}
          />
          <div className="agent-preview__composer-foot">
            {composerHeight >= 100 && <span className="agent-preview__hint">{running ? '生成中，请稍候' : 'Enter 发送 · Shift + Enter 换行'}</span>}
            <button
              type="button"
              className="agent-preview__send"
              onClick={onSend}
              disabled={!canSend}
              aria-label="发送"
            >
              <SendOutlined />
            </button>
          </div>
        </div>
      </div>
    </section>
  );
}

function PreviewBubble({
  message,
  agentName,
  streaming
}: {
  message: PreviewMessage;
  agentName?: string;
  streaming: boolean;
}) {
  const isUser = message.role === 'user';
  // 工具结果里已经挂上知识库引用片的，不再重复渲染成孤儿引用
  const attached = new Set(
    (message.toolCalls ?? []).flatMap((tool) =>
      (tool.references ?? []).map((reference) => reference.chunkId)
    )
  );
  const orphanReferences = (message.references ?? []).filter(
    (reference) => !attached.has(reference.chunkId)
  );

  return (
    <div className={`agent-preview__msg agent-preview__msg--${message.role}`}>
      <span className="agent-preview__role">{isUser ? '你' : agentName || 'Agent'}</span>
      <div className="agent-preview__bubble">
        {/*
          思考过程在气泡最上方：它是回答的来路，
          读者要先看到「怎么想的」再读结论。与对话页同一处理。
        */}
        {message.reasoning && (
          <details className="preview-reasoning" open={streaming && !message.content}>
            <summary>思考过程</summary>
            <div>{message.reasoning}</div>
          </details>
        )}

        {!isUser && message.toolCalls?.map((tool) =>
          isKnowledgeTool(tool.toolName) ? (
            <KnowledgeResultCard key={tool.toolCallId} tool={tool} messageStatus={message.status} />
          ) : (
            <ToolResultCard key={tool.toolCallId} tool={tool} messageStatus={message.status} />
          )
        )}

        {message.content ? (
          <MarkdownBlock content={message.content} />
        ) : streaming && !isUser ? (
          <span className="agent-preview__typing" aria-label="正在生成回答">
            <i />
            <i />
            <i />
          </span>
        ) : null}

        {/* 历史里失败的那条消息，把原因跟在气泡里，不然只看到一句空回复 */}
        {!isUser && message.errorMessage && (
          <div className="agent-preview__msg-error">{message.errorMessage}</div>
        )}

        {orphanReferences.length > 0 && (
          <div className="preview-orphan-refs">
            <span className="preview-orphan-refs__title">知识库检索 · {orphanReferences.length} 条结果</span>
            {orphanReferences.map((reference, index) => (
              <div key={`${reference.chunkId}-${index}`} className="preview-reference-item">
                <strong>{reference.documentName ?? '未命名文档'}</strong>
                {reference.score !== null && <span>相关度：{reference.score}</span>}
              </div>
            ))}
          </div>
        )}

        {!isUser && message.usage && !streaming && (
          <AnswerUsageLine usage={message.usage} />
        )}
      </div>
    </div>
  );
}

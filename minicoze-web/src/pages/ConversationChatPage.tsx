// minicoze-web/src/pages/ConversationChatPage.tsx
import {
  Fragment,
  memo,
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode
} from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  CloseOutlined,
  DeleteOutlined,
  DownOutlined,
  FileTextOutlined,
  HistoryOutlined,
  InboxOutlined,
  NodeIndexOutlined,
  PlusOutlined,
  RobotOutlined,
  ToolOutlined
} from '@ant-design/icons';
import { Orb } from '@yogesharc/thinking-orbs';
import { Alert, Button, Dropdown, Input, List, Spin, Tag, Tooltip } from 'antd';
import type { TextAreaRef } from 'antd/es/input/TextArea';
import { Lexer, type Token, type Tokens } from 'marked';
import { getAgents, type AgentItem } from '../api/agents';
import { streamChat } from '../api/chat';
import { fileRawUrl } from '../api/file';
import {
  archiveConversation,
  deleteConversationToRecycleBin,
  getConversationMessages,
  getConversations,
  type ConversationMessage,
  type ConversationSummary
} from '../api/conversations';
import AgentPickerModal from '../components/AgentPickerModal';
import ArchivedConversationsModal from '../components/ArchivedConversationsModal';
import RecycleBinDrawer from '../components/RecycleBinDrawer';
import ConversationHistory from '../components/ConversationHistory';
import { CodeBlock } from '../components/chat/CodeBlock';
import ConversationTurnNav, {
  getQuestionPreview
} from '../components/chat/ConversationTurnNav';
import {
  DEFAULT_MOCK_AGENT_ID,
  MOCK_AGENTS,
  streamMockChat,
  type ChatMessage,
  type ChatMessageUsage,
  type ChatReference,
  type ChatSession,
  type ChatToolCall
} from '../mocks/chatMock';
import { ConfirmDelete } from '../utils/confirm';
import ChatAttachmentPicker, { MAX_CHAT_ATTACHMENTS } from '../components/chat/ChatAttachmentPicker';
import type { ChatAttachmentRef } from '../types/api';
import { errorHintFor } from '../utils/errorHints';
import { errorTextOf } from '../utils/errorType';
import { message } from '../utils/message';
import { readReasoningExpanded } from '../utils/theme';
import { ChatStreamError, type SseHandlers } from '../utils/sse';
import { formatCount } from '../utils/traceFormat';
import '../styles/ChatPage.css';
import '../styles/chat-attachment.css';

const USE_MOCK_CHAT = import.meta.env.VITE_CHAT_MODE === 'mock';

const CONVERSATION_PAGE_SIZE = 20;
const MESSAGE_PAGE_SIZE = 50;
const EMPTY_MESSAGES: ChatMessage[] = [];

/*
   空状态的四条建议。

   只填进输入框、不自动发送：用户拿到的是一个可编辑的起点，
   可以直接改「总结哪份文档」「周报写给谁」。直接发送等于替用户
   拍板了这些细节，得到的回答往往不是他要的。
*/
const WELCOME_SUGGESTIONS = [
  '总结知识库里的文档',
  '帮我写一份周报',
  '解释这段代码的逻辑',
  '生成一个 SQL 查询'
] as const;

type ActiveWorkStatus = 'reasoning' | 'searching' | 'using_tool';
type ResultState = 'active' | 'success' | 'failed' | 'stopped';

// Lucide 未以包依赖形式存在于当前项目，这里仅保留需求指定的三个官方图标几何。
const WORK_STATUS_ICONS: Record<
  ActiveWorkStatus,
  { paths: string[]; circles?: Array<[number, number, number]> }
> = {
  reasoning: {
    paths: [
      'M12 13h4',
      'M12 18h6a2 2 0 0 1 2 2v1',
      'M12 8h8',
      'M12 9a4.17 4.17 0 0 1-3 4',
      'M16 8V5a2 2 0 0 1 2-2',
      'M6 18a4 4 0 0 1-2-7.465',
      'M6.004 5.125a4 4 0 0 0-2.526 5.77',
      'M6.294 6.294A3 3 0 1 1 12 5v13a4 4 0 1 1-7.967-.518'
    ],
    circles: [
      [16, 13, 0.5],
      [18, 3, 0.5],
      [20, 21, 0.5],
      [20, 8, 0.5]
    ]
  },
  searching: {
    paths: [
      'M12 5v16',
      'M20.001 19A2 2 0 0 0 22 17V5a2 2 0 0 0-1.999-2L16 3.002A5 5 0 0 0 12 5a5 5 0 0 0-4-2H4a2 2 0 0 0-2 2v12a2 2 0 0 0 1.999 2H8a5 5 0 0 1 4 2 5 5 0 0 1 4-2z'
    ]
  },
  using_tool: {
    paths: [
      'M6.3 20.3a2.4 2.4 0 0 0 3.4 0L12 18l-6-6-2.3 2.3a2.4 2.4 0 0 0 0 3.4Z',
      'm2 22 3-3',
      'M7.5 13.5 10 11',
      'M10.5 16.5 13 14',
      'm18 3-4 4h6l-4 4'
    ]
  }
};

function WorkStatusIcon({ status }: { status: ActiveWorkStatus }) {
  const icon = WORK_STATUS_ICONS[status];

  return (
    <svg
      className={`chat-status-icon chat-status-icon--${status}`}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <g className="chat-status-icon__base">
        {icon.paths.map((path) => (
          <path key={path} d={path} />
        ))}
        {icon.circles?.map(([cx, cy, r]) => <circle key={`${cx}-${cy}`} cx={cx} cy={cy} r={r} />)}
      </g>
    </svg>
  );
}

function AnimatedStatusIcon({
  status,
  animated
}: {
  status: ActiveWorkStatus;
  animated: boolean;
}) {
  const icon = WORK_STATUS_ICONS[status];

  return (
    <span className={`chat-status-icon-wrap${animated ? ' chat-status-icon-wrap--active' : ''}`}>
      <WorkStatusIcon status={status} />
      {animated && (
        <svg
          className="chat-status-icon__pulse"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.8"
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
        >
          {icon.paths.map((path) => (
            <path key={path} d={path} />
          ))}
        </svg>
      )}
    </span>
  );
}

function isKnowledgeTool(toolName: string): boolean {
  return toolName === 'knowledge_search' || toolName === '知识库检索';
}

function findLastKnowledgeToolIndex(toolCalls: NonNullable<ChatMessage['toolCalls']>): number {
  for (let index = toolCalls.length - 1; index >= 0; index -= 1) {
    if (isKnowledgeTool(toolCalls[index].toolName)) return index;
  }
  return -1;
}

function getKnowledgeResultCount(tool: NonNullable<ChatMessage['toolCalls']>[number]): number {
  const output =
    tool.output !== null && typeof tool.output === 'object'
      ? (tool.output as Record<string, unknown>)
      : null;
  const chunks = Array.isArray(output?.chunks) ? output.chunks.length : 0;
  return Math.max(tool.references?.length ?? 0, chunks);
}

function ResultCard({
  icon,
  title,
  meta,
  state,
  children
}: {
  icon: 'searching' | 'using_tool';
  title: string;
  meta?: string;
  state: ResultState;
  children: ReactNode;
}) {
  return (
    <details className={`chat-result-card chat-result-card--${state}`}>
      <summary className="chat-result-card__summary">
        <AnimatedStatusIcon status={icon} animated={state === 'active'} />
        <span className="chat-result-card__title">{title}</span>
        {meta && <span className="chat-result-card__meta">{meta}</span>}
        <DownOutlined className="chat-result-card__chevron" />
      </summary>
      <div className="chat-result-card__body">{children}</div>
    </details>
  );
}

function ReferenceList({ references }: { references: ChatReference[] }) {
  return (
    <div className="chat-reference-list">
      {references.map((reference, index) => (
        <div key={`${reference.chunkId}-${index}`} className="chat-reference-item">
          <strong>{reference.documentName ?? '未命名文档'}</strong>
          <span>Chunk：{reference.chunkId}</span>
          {reference.score !== null && <span>相关度：{reference.score}</span>}
        </div>
      ))}
    </div>
  );
}

function knowledgeResultState(
  status: ChatMessage['status'],
  toolStatus: NonNullable<ChatMessage['toolCalls']>[number]['status']
): ResultState {
  if (toolStatus === 'FAILED') return 'failed';
  if (toolStatus === 'SUCCESS') return 'success';
  if (status === 'error') return 'stopped';
  if (status === 'completed' || status === 'stopped') return 'stopped';
  return 'active';
}

function KnowledgeResultCard({
  tool,
  messageStatus
}: {
  tool: NonNullable<ChatMessage['toolCalls']>[number];
  messageStatus: ChatMessage['status'];
}) {
  const state = knowledgeResultState(messageStatus, tool.status);
  const count = getKnowledgeResultCount(tool);
  const query = typeof tool.arguments.query === 'string' ? tool.arguments.query : null;

  return (
    <ResultCard
      icon="searching"
      title={state === 'active' ? '正在检索知识库' : '知识库检索'}
      meta={state === 'active' ? undefined : state === 'failed' ? '检索失败' : `${count} 条结果`}
      state={state}
    >
      {query && (
        <div className="chat-result-card__row">
          <span>检索内容</span>
          <strong>{query}</strong>
        </div>
      )}
      {tool.references && tool.references.length > 0 && (
        <ReferenceList references={tool.references} />
      )}
      {tool.output !== undefined && tool.output !== null && (
        <div className="chat-result-card__row">
          <span>检索返回</span>
          <pre>{formatValue(tool.output)}</pre>
        </div>
      )}
      {tool.error && <div className="chat-result-card__error">{tool.error}</div>}
    </ResultCard>
  );
}

function ToolResultCard({
  tool,
  messageStatus
}: {
  tool: NonNullable<ChatMessage['toolCalls']>[number];
  messageStatus: ChatMessage['status'];
}) {
  const state =
    tool.status === 'FAILED'
      ? 'failed'
      : tool.status === 'SUCCESS'
        ? 'success'
        : messageStatus === 'streaming'
          ? 'active'
          : 'stopped';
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
      title={state === 'active' ? `正在调用插件 · ${tool.toolName}` : tool.toolName || '插件调用'}
      meta={meta}
      state={state}
    >
      {Object.keys(tool.arguments).length > 0 && (
        <div className="chat-result-card__row">
          <span>调用参数</span>
          <pre>{formatValue(tool.arguments)}</pre>
        </div>
      )}
      {tool.output !== undefined && tool.output !== null && (
        <div className="chat-result-card__row">
          <span>执行结果</span>
          <pre>{formatValue(tool.output)}</pre>
        </div>
      )}
      {tool.durationMs !== undefined && (
        <div className="chat-result-card__row">
          <span>耗时</span>
          <strong>{tool.durationMs}ms</strong>
        </div>
      )}
      {tool.error && <div className="chat-result-card__error">{tool.error}</div>}
    </ResultCard>
  );
}

function safeMarkdownHref(href: string | undefined): string | undefined {
  const value = href?.trim();
  if (!value) return undefined;
  if (/^(https?:|mailto:)/i.test(value) || value.startsWith('/') || value.startsWith('#')) {
    return value;
  }
  return undefined;
}

function markdownChildTokens(token: Token): Token[] {
  return 'tokens' in token && Array.isArray(token.tokens) ? token.tokens : [];
}

function renderInlineMarkdown(tokens: Token[]): ReactNode[] {
  return tokens.map((token, index) => {
    const key = `inline-${index}`;

    switch (token.type) {
      case 'text':
        return markdownChildTokens(token).length > 0 ? (
          <span key={key}>{renderInlineMarkdown(markdownChildTokens(token))}</span>
        ) : (
          (token as Tokens.Text).text
        );
      case 'escape':
        return (token as Tokens.Escape).text;
      case 'strong':
        return (
          <strong key={key}>
            {renderInlineMarkdown(markdownChildTokens(token as Tokens.Strong))}
          </strong>
        );
      case 'em':
        return <em key={key}>{renderInlineMarkdown(markdownChildTokens(token as Tokens.Em))}</em>;
      case 'del':
        return (
          <del key={key}>{renderInlineMarkdown(markdownChildTokens(token as Tokens.Del))}</del>
        );
      case 'codespan':
        return (
          <code key={key} className="chat-markdown__inline-code">
            {(token as Tokens.Codespan).text}
          </code>
        );
      case 'br':
        return <br key={key} />;
      case 'link': {
        const link = token as Tokens.Link;
        const href = safeMarkdownHref(link.href);
        return href ? (
          <a key={key} href={href} target="_blank" rel="noreferrer">
            {renderInlineMarkdown(markdownChildTokens(link))}
          </a>
        ) : (
          <span key={key}>{renderInlineMarkdown(markdownChildTokens(link))}</span>
        );
      }
      case 'image': {
        const image = token as Tokens.Image;
        const src = safeMarkdownHref(image.href);
        return src ? (
          <img key={key} src={src} alt={image.text} referrerPolicy="no-referrer" />
        ) : (
          image.text
        );
      }
      case 'html':
        return (token as Tokens.HTML).text;
      default:
        return markdownChildTokens(token).length > 0 ? (
          <span key={key}>{renderInlineMarkdown(markdownChildTokens(token))}</span>
        ) : (
          token.raw
        );
    }
  });
}

function renderMarkdownTable(token: Tokens.Table): ReactNode {
  return (
    <div className="chat-markdown__table-wrap">
      <table>
        <thead>
          <tr>
            {token.header.map((cell, index) => (
              <th key={index} className={cell.align ? `is-${cell.align}` : undefined}>
                {renderInlineMarkdown(cell.tokens)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {token.rows.map((row, rowIndex) => (
            <tr key={rowIndex}>
              {row.map((cell, cellIndex) => (
                <td key={cellIndex} className={cell.align ? `is-${cell.align}` : undefined}>
                  {renderInlineMarkdown(cell.tokens)}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function renderMarkdownBlocks(tokens: Token[]): ReactNode[] {
  return tokens.map((token, index) => {
    const key = `block-${index}`;

    switch (token.type) {
      case 'space':
      case 'def':
        return null;
      case 'code':
        return (
          <CodeBlock
            key={key}
            code={(token as Tokens.Code).text}
            lang={(token as Tokens.Code).lang}
          />
        );
      case 'heading': {
        const heading = token as Tokens.Heading;
        const Heading = `h${Math.min(6, Math.max(1, heading.depth))}` as
          | 'h1'
          | 'h2'
          | 'h3'
          | 'h4'
          | 'h5'
          | 'h6';
        return <Heading key={key}>{renderInlineMarkdown(heading.tokens)}</Heading>;
      }
      case 'paragraph':
        return (
          <p key={key}>
            {renderInlineMarkdown((token as Tokens.Paragraph).tokens)}
          </p>
        );
      case 'blockquote':
        return (
          <blockquote key={key}>
            {renderMarkdownBlocks((token as Tokens.Blockquote).tokens)}
          </blockquote>
        );
      case 'list': {
        const list = token as Tokens.List;
        const ListTag = list.ordered ? 'ol' : 'ul';
        return (
          <ListTag key={key} start={list.ordered && list.start !== '' ? list.start : undefined}>
            {list.items.map((item, itemIndex) => (
              <li key={itemIndex} className={item.task ? 'chat-markdown__task' : undefined}>
                {item.task && (
                  <input type="checkbox" checked={Boolean(item.checked)} readOnly disabled />
                )}
                {renderMarkdownBlocks(item.tokens)}
              </li>
            ))}
          </ListTag>
        );
      }
      case 'table':
        return <div key={key}>{renderMarkdownTable(token as Tokens.Table)}</div>;
      case 'hr':
        return <hr key={key} />;
      case 'html':
        return (
          <pre key={key} className="chat-markdown__code-block">
            <code>{(token as Tokens.HTML).text}</code>
          </pre>
        );
      case 'text':
        return markdownChildTokens(token).length > 0 ? (
          <p key={key}>{renderInlineMarkdown(markdownChildTokens(token))}</p>
        ) : (
          <p key={key}>{(token as Tokens.Text).text}</p>
        );
      default:
        return markdownChildTokens(token).length > 0 ? (
          <div key={key}>{renderMarkdownBlocks(markdownChildTokens(token))}</div>
        ) : (
          <p key={key}>{token.raw}</p>
        );
    }
  });
}

/*
  每个 content 字符串只 Lexer.lex 一次。

  流式输出时 content 每来一个 token 就变一次，Lexer.lex 是 O(全文长度)，
  整轮下来是 O(n²)。但只要 history 里的消息内容不变，就没必要重新切词——
  缓存后流式期间只有「正在追写的那一条」真正付出 lex 成本，历史消息零成本。

  用模块级 Map 而不是 useMemo：useMemo 挂在组件实例上，配合 memo 后历史
  消息根本不会重渲染，useMemo 也就不会被读到；模块级缓存对「切回历史会话」
  同样有效。容量设上限是因为长会话可能积累成千上万条不同 content 快照。
*/
const markdownTokenCache = new Map<string, Token[]>();
const MARKDOWN_CACHE_LIMIT = 300;

function lexMarkdownCached(content: string): Token[] {
  const cached = markdownTokenCache.get(content);
  if (cached) {
    // 命中即刷新 LRU：Map 保持插入序，删掉再塞回去等于移到队尾。
    markdownTokenCache.delete(content);
    markdownTokenCache.set(content, cached);
    return cached;
  }

  const tokens = Lexer.lex(content, { gfm: true, breaks: true });

  markdownTokenCache.set(content, tokens);
  if (markdownTokenCache.size > MARKDOWN_CACHE_LIMIT) {
    const oldest = markdownTokenCache.keys().next();
    if (!oldest.done) markdownTokenCache.delete(oldest.value);
  }
  return tokens;
}

/*
  memo：content 不变就不重渲染。

  流式输出时父组件每来一个 token 存一次 state，历史消息的 item 对象引用不变，
  但内联 renderItem 会让它们全部走一遍调和。加了 memo 后，历史消息的
  React 子树整体被跳过，只有正在追写的那一条重新渲染。
*/
const ChatMarkdown = memo(function ChatMarkdown({ content }: { content: string }) {
  try {
    const tokens = lexMarkdownCached(content);
    return <div className="chat-markdown">{renderMarkdownBlocks(tokens)}</div>;
  } catch {
    return <div className="chat-markdown">{content}</div>;
  }
});

/*
  memo + 默认浅比较即可：updateMessage 只对目标消息返回新对象，
  其余消息保持原引用，所以历史气泡会被整棵跳过。
*/
const AssistantOutput = memo(function AssistantOutput({ item }: { item: ChatMessage }) {
  const navigate = useNavigate();
  const streaming = item.status === 'streaming';
  // 失败码决定要不要给「去模型管理」这类入口；没有码就只显示文案
  const errorHint = item.status === 'error' ? errorHintFor(item.errorCode) : undefined;
  // 每次渲染读一次即可：这是「初始是否展开」的偏好，用户点了 summary 之后
  // 由浏览器的 details 原生状态接管，不需要这里再同步
  const reasoningExpandedDefault = readReasoningExpanded();
  const attachedReferenceIds = new Set(
    (item.toolCalls ?? []).flatMap((tool) =>
      (tool.references ?? []).map((reference) => reference.chunkId)
    )
  );
  const orphanReferences = (item.references ?? []).filter(
    (reference) => !attachedReferenceIds.has(reference.chunkId)
  );

  return (
    <div className={`chat-answer${streaming ? ' chat-answer--streaming' : ''}`}>
      {/* 思考过程在气泡最上方：它是回答的来路，读者先看到「怎么想的」再读结论。
          默认是否展开由设置页的偏好决定（readReasoningExpanded）。
          用 defaultOpen 而不是受控 open：用户仍可手动点开/收起，偏好只影响初始状态。 */}
      {item.reasoning && (
        <details className="chat-reasoning" open={reasoningExpandedDefault}>
          <summary>思考过程</summary>
          <div>{item.reasoning}</div>
        </details>
      )}

      {/*
        工具调用卡片紧跟在思考过程之后、正文之前。

        之前它排在正文下方，问题和答案之间于是隔着一堆过程卡片，
        用户要先读完正文才看得到「模型调了什么工具」——
        而这个信息恰恰是判断答案可信度的依据，应该在读答案前就能看到。

        顺序现在是：思考 → 工具（含引用）→ 正文，与真实推理顺序一致。
      */}
      {item.toolCalls?.map((tool) =>
        isKnowledgeTool(tool.toolName) ? (
          <KnowledgeResultCard
            key={tool.toolCallId}
            tool={tool}
            messageStatus={item.status}
          />
        ) : (
          <ToolResultCard key={tool.toolCallId} tool={tool} messageStatus={item.status} />
        )
      )}

      {/* 孤立引用（没有挂在任何工具卡片上的检索结果）与工具卡片同属过程信息，
          一起留在正文之上，不要夹在正文和状态标签之间。 */}
      {orphanReferences.length > 0 && (
        <ResultCard
          icon="searching"
          title="知识库检索"
          meta={`${orphanReferences.length} 条结果`}
          state="success"
        >
          <ReferenceList references={orphanReferences} />
        </ResultCard>
      )}

      <div className="chat-answer__content">
        <AnimatedStatusIcon status="reasoning" animated={streaming} />
        <div className="chat-answer__text">
          {item.content ? (
            <ChatMarkdown content={item.content} />
          ) : streaming ? (
            '正在生成回答...'
          ) : (
            ''
          )}
        </div>
      </div>

      {item.status === 'stopped' && <Tag className="chat-status">已停止生成</Tag>}
      {item.status === 'error' && item.errorMessage && (
        <Tag className="chat-status" color="error">
          {item.errorMessage}
        </Tag>
      )}
      {/*
        可操作错误给一个直达入口。
        模型欠费（50202）、Key 配错（50203）这两类，光说「额度不足」用户
        还是不知道去哪改 —— 直接把模型管理页递到手上。
        其余错误码刻意不给入口：跳过去也解决不了，反而像在甩锅。
      */}
      {item.status === 'error' &&
        errorHint?.kind === 'actionable' &&
        errorHint.actionTo && (
          <button
            type="button"
            className="chat-error-action"
            onClick={() => navigate(errorHint.actionTo as string)}
          >
            {errorHint.actionLabel}
          </button>
        )}
      {/* 输出被 max_tokens 截断。推理模型会把思考也算进预算，截断时正文可能
          一个字都没有——不给提示的话用户只看到一个空气泡，会以为页面坏了。 */}
      {item.status === 'completed' && item.stats?.truncated && (
        <Tag className="chat-status" color="warning">
          {item.stats.emptyBody
            ? '模型思考超出输出上限，未产出正文。请简化问题或更换模型'
            : '回答已达输出上限，内容可能不完整'}
        </Tag>
      )}
      {item.status === 'completed' &&
        item.stats?.emptyBody &&
        !item.stats?.truncated && (
          <Tag className="chat-status" color="warning">
            模型未返回任何内容，请重试或更换模型
          </Tag>
        )}
      {/*
        工具调用轮数触顶（finish_reason = tool_limit）。

        这是与 max_tokens 截断**完全不同**的另一种中断：模型把预算花在了
        多轮检索上，达到轮数上限后被强制收尾开始写正文，往往只写了一半。

        此前完全不提示，用户看到的就是「回答突然断了」，会以为页面坏了。
        文案要说清原因 + 给出可操作的出路，而不只是「不完整」。
      */}
      {item.status === 'completed' &&
        item.stats?.finishReason === 'tool_limit' &&
        !item.stats?.truncated && (
          <Tag className="chat-status" color="warning">
            工具调用已达上限，回答可能不完整。可换个更具体的问法，或让 Agent 分次作答
          </Tag>
        )}

      {!streaming && <AnswerUsageLine usage={item.usage} />}
    </div>
  );
});

/**
 * 回答气泡底部的链路统计行（模型 / token / 耗时）。
 *
 * 需求来源：用户要能在对话页直接看到「这一轮到底花了多少 token」，
 * 而不是每次都点「查看链路」跳出去查。
 *
 * 几个刻意的取舍：
 * - 全为 0 或缺失时整行不渲染。user 消息、老数据、失败轮都没有统计，
 *   渲染成一片 0 比不显示更误导。
 * - 明确标「累计」：promptTokens 是 llm_call_count 次调用的和，
 *   工具轮次多时会远大于单次数值。不标清楚，用户会以为配置没生效。
 * - 思考 token 为 0 时不显示，避免非推理模型上一片噪音。
 */
const AnswerUsageLine = memo(({ usage }: { usage?: ChatMessageUsage }) => {
  const formatTokens = (value?: number | null) =>
    value === null || value === undefined ? '—' : formatCount(value);
  const formatDuration = (value?: number | null) => {
    if (value === null || value === undefined) return '—';
    return value >= 1000 ? `${(value / 1000).toFixed(1)}s` : `${value}ms`;
  };
  const parts = [
    { key: 'model', label: '模型', value: usage?.model || '—' },
    { key: 'prompt', label: '输入 Token', value: formatTokens(usage?.promptTokens) },
    { key: 'completion', label: '输出 Token', value: formatTokens(usage?.completionTokens) },
    { key: 'total', label: '合计 Token', value: formatTokens(usage?.totalTokens) },
    { key: 'latency', label: '耗时', value: formatDuration(usage?.latencyMs) }
  ];

  return (
    <div className="chat-answer__usage" aria-label="本轮链路统计">
      {parts.map((part) => (
        <span key={part.key} className="chat-answer__usage-item">
          <span className="chat-answer__usage-label">{part.label}</span>
          <span className="chat-answer__usage-value">{part.value}</span>
        </span>
      ))}
    </div>
  );
});

/**
 * 「此前内容已压缩」分隔标记。
 *
 * 长对话的早期内容会被压成摘要送进模型，用户需要知道「我前面说的话并没有
 * 全部按原文给模型」。不给这个提示的话，用户会以为模型看过全文，
 * 而它其实只看到了一段摘要——回答不符合预期时也无从判断原因。
 *
 * 不落库成 message：那会占用 seq、干扰轮数计算，也会被当成真实消息渲染。
 */
function CompressionDivider({ turns }: { turns: number }) {
  return (
    <div className="chat-compression-divider" role="separator" aria-label="上下文压缩标记">
      <span className="chat-compression-divider__line" />
      <span className="chat-compression-divider__text">
        此前 {turns} 轮对话已压缩为摘要
      </span>
      <span className="chat-compression-divider__line" />
    </div>
  );
}

function createMessageId(): string {
  return `${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

function createTraceId(): string {
  return crypto.randomUUID().replace(/-/g, '');
}

function updateMessage(
  messages: ChatMessage[],
  messageId: string,
  updater: (message: ChatMessage) => ChatMessage
): ChatMessage[] {
  return messages.map((message) => (message.id === messageId ? updater(message) : message));
}

function formatValue(value: unknown): string {
  if (value === null || value === undefined) return '';
  return typeof value === 'string' ? value : JSON.stringify(value);
}

function toChatMessages(messages: ConversationMessage[]): ChatMessage[] {
  return [...messages]
    .sort((left, right) => left.seq - right.seq)
    .map((message) => {
      const references = message.references?.map((reference) => ({ ...reference }));
      const toolCalls: ChatToolCall[] | undefined = message.toolCalls?.map((tool) => ({
        toolCallId: tool.toolCallId,
        toolName: tool.toolName,
        arguments: tool.arguments ?? {},
        status: tool.status,
        output: tool.output,
        error: tool.error,
        durationMs: tool.durationMs
      }));
      const lastKnowledgeIndex = toolCalls ? findLastKnowledgeToolIndex(toolCalls) : -1;

      if (lastKnowledgeIndex >= 0 && references && references.length > 0) {
        toolCalls![lastKnowledgeIndex] = {
          ...toolCalls![lastKnowledgeIndex],
          references
        };
      }

      /*
        历史会话的统计行数据来源。
        tokenUsage 可能整体为 null（user 消息、或后端历史版本没透出该字段），
        此时 usage 里全是 undefined，渲染层据此整行不显示。
        finishReason 历史接口没有，留空——不能瞎填 'stop'，那会让 UI 错误地
        声称「正常结束」，而用户恰恰是因为怀疑截断才去翻历史。
      */
      const usage: ChatMessageUsage | undefined =
        message.role === 'USER'
          ? undefined
          : {
              model: message.model ?? null,
              promptTokens: message.tokenUsage?.promptTokens ?? null,
              completionTokens: message.tokenUsage?.completionTokens ?? null,
              reasoningTokens: message.tokenUsage?.reasoningTokens ?? null,
              totalTokens: message.tokenUsage?.totalTokens ?? null,
              latencyMs: message.latencyMs ?? null,
              ttftMs: message.ttftMs ?? null,
              finishReason: null
            };

      return {
        id: message.id,
        role: message.role === 'USER' ? 'user' : 'assistant',
        content: message.content,
        reasoning: message.reasoning ?? undefined,
        status:
          message.status === 'STREAMING'
            ? 'streaming'
            : message.status === 'ERROR'
              ? 'error'
              : message.status === 'STOPPED'
                ? 'stopped'
                : 'completed',
        serverMessageId: message.id,
        seq: message.seq,
        toolCalls,
        references,
        usage,
        errorMessage: message.errorMessage ?? undefined,
        // 老数据没有 attachments 字段，取不到时就不挂，渲染层不渲染附件区
        ...(message.attachments && message.attachments.length > 0
          ? {
              attachments: message.attachments.map((item) => ({
                fileId: item.fileId,
                fileName: item.fileName,
                kind: item.kind
              }))
            }
          : {})
      } satisfies ChatMessage;
    });
}

function mergeChatMessages(
  earlierMessages: ChatMessage[],
  currentMessages: ChatMessage[]
): ChatMessage[] {
  const messagesById = new Map<string, ChatMessage>();

  for (const message of [...earlierMessages, ...currentMessages]) {
    messagesById.set(message.id, message);
  }

  return [...messagesById.values()].sort((left, right) => (left.seq ?? 0) - (right.seq ?? 0));
}

export default function ChatPage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const previewMode = searchParams.get('preview') === 'true';
  const previewAgentId = searchParams.get('agentId');
  const [text, setText] = useState('');
  /**
   * 待发送的附件。与输入框同步清空（见 send 里 setText 那一步）。
   */
  const [pendingAttachments, setPendingAttachments] = useState<ChatAttachmentRef[]>([]);
  const [sessions, setSessions] = useState<ChatSession[]>([]);
  const [conversations, setConversations] = useState<ConversationSummary[]>([]);
  const [conversationsPage, setConversationsPage] = useState(1);
  const [conversationsTotal, setConversationsTotal] = useState(0);
  const [historyLoading, setHistoryLoading] = useState(!USE_MOCK_CHAT);
  const [historyLoadingMore, setHistoryLoadingMore] = useState(false);
  const [historyError, setHistoryError] = useState<string | null>(null);
  const [historyCollapsed, setHistoryCollapsed] = useState(false);
  const [loadingConversationId, setLoadingConversationId] = useState<string | null>(null);
  const [messagePage, setMessagePage] = useState<{
    conversationId: string;
    nextCursor: string | null;
    /** 上下文已压缩到的 seq；null 表示从未压缩 */
    summaryUntilSeq: number | null;
  } | null>(null);
  const [loadingEarlier, setLoadingEarlier] = useState(false);
  const [activeSessionId, setActiveSessionId] = useState<string | null>(
    () => sessions[0]?.id ?? null
  );
  const [running, setRunning] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [agentPickerOpen, setAgentPickerOpen] = useState(false);
  const [recycleBinOpen, setRecycleBinOpen] = useState(false);
  const [archiveOpen, setArchiveOpen] = useState(false);
  const [toolboxOpen, setToolboxOpen] = useState(false);
  const [activeTurnIndex, setActiveTurnIndex] = useState(0);
  const [agents, setAgents] = useState<AgentItem[]>(() =>
    USE_MOCK_CHAT ? [...MOCK_AGENTS] : []
  );
  const [agentsLoading, setAgentsLoading] = useState(!USE_MOCK_CHAT);
  const [agentsError, setAgentsError] = useState<string | null>(null);
  const [selectedAgentId, setSelectedAgentId] = useState<string | null>(() =>
    USE_MOCK_CHAT ? DEFAULT_MOCK_AGENT_ID : null
  );
  const abortControllerRef = useRef<AbortController | null>(null);
  const requestInFlightRef = useRef(false);
  const activeRequestSessionRef = useRef<string | null>(null);
  const activeAssistantRef = useRef<{ sessionId: string; messageId: string } | null>(null);
  const messagesContainerRef = useRef<HTMLDivElement | null>(null);
  const scrollToBottomRef = useRef(false);
  const preserveScrollRef = useRef<{ height: number; top: number } | null>(null);
  const isNearBottomRef = useRef(true);
  const turnNavRafRef = useRef<number | null>(null);
  const historyRequestRef = useRef(0);
  const historyListRequestRef = useRef(0);
  const initialAgentsRequestedRef = useRef(false);
  /*
     空状态建议 chip 点击后要聚焦输入框。

     为什么要 ref 而不是受控 focus：antd TextArea 内部是原生 textarea，
     没有暴露 focus 的受控属性，只能拿实例。类型走 antd 官方的 TextAreaRef，
     不自己写 RefObject<HTMLTextAreaElement>——两层封装对不上。
  */
  const textareaRef = useRef<TextAreaRef>(null);
  const activeSession = sessions.find((session) => session.id === activeSessionId) ?? null;
  const selectedAgent = agents.find((agent) => agent.id === selectedAgentId) ?? null;
  const selectedAgentName = activeSession?.agentName ?? selectedAgent?.name ?? null;

  useEffect(() => {
    if (previewMode && previewAgentId) {
      setSelectedAgentId(previewAgentId);
      setAgentPickerOpen(false);
    }
  }, [previewMode, previewAgentId]);

  /*
    卸载时中止进行中的流。

    为什么必须有：abort() 此前只在「发送新消息」和「点停止」时调用，
    而用户切换页面 / 切 Agent / 关标签页时组件直接卸载，流却继续跑到自然结束。
    实测（fetch 桩，50 帧的慢流）：不 abort 会读满 50 帧，有 abort 7 帧就停。
    真机后果是模型继续烧 token，且后端 streamExecutor（size=32、队列 0）
    线程被白占——占满后新请求直接 42900。

    🔴 刻意不复用 cancelCurrentRequest()：它内部会 setState（把消息标成 stopped、
    setRunning(false)），在卸载后的清理里调用会触发「更新已卸载组件」的告警，
    而且这些状态已经没人看了。这里只做纯中止。
  */
  useEffect(
    () => () => {
      abortControllerRef.current?.abort();
      abortControllerRef.current = null;
    },
    []
  );

  const currentMessages = activeSession?.messages;
  const messages = currentMessages ?? EMPTY_MESSAGES;
  const selectedConversationId = activeSession?.conversationId ?? null;
  const nextCursor =
    messagePage?.conversationId === selectedConversationId ? messagePage.nextCursor : null;
  // 只在当前会话匹配时才用它的摘要边界，避免切换会话瞬间显示上一个会话的标记
  const summaryUntilSeq =
    messagePage?.conversationId === selectedConversationId
      ? messagePage.summaryUntilSeq
      : null;

  /*
   * 脉络导航只关心「有哪些用户消息」，与 AI 流式内容无关。
   * 用结构签名当依赖：token 更新只改 content，不会重建导航；
   * 用户消息内容本身不会变，所以预览文本不会读到旧值。
   */
  const messageStructureKey = messages
    .map((message) => `${message.id}:${message.role}`)
    .join('|');
  const turnNavItems = useMemo(
    () =>
      messages
        .filter((message) => message.role === 'user')
        .map((message) => ({ id: message.id, preview: getQuestionPreview(message.content) })),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [messageStructureKey]
  );
  const safeTurnNavIndex =
    turnNavItems.length === 0 ? 0 : Math.min(activeTurnIndex, turnNavItems.length - 1);

  useLayoutEffect(() => {
    const container = messagesContainerRef.current;
    if (!container) return;

    const preserved = preserveScrollRef.current;
    if (preserved) {
      preserveScrollRef.current = null;
      container.scrollTop =
        container.scrollHeight - preserved.height + preserved.top;
      return;
    }

    if (scrollToBottomRef.current || isNearBottomRef.current) {
      scrollToBottomRef.current = false;
      container.scrollTop = container.scrollHeight;
    }
  }, [activeSessionId, currentMessages]);

  /* 只读查询：按 DOM 顺序取用户消息锚点，最后一个顶到容器上沿 24px 内的就是当前轮 */
  const syncActiveTurnFromScroll = (container: HTMLDivElement): void => {
    const anchors = Array.from(
      container.querySelectorAll<HTMLElement>('[data-message-id]')
    );
    if (anchors.length === 0) return;

    const containerTop = container.getBoundingClientRect().top;
    let nextIndex = 0;
    for (let index = 0; index < anchors.length; index += 1) {
      if (anchors[index].getBoundingClientRect().top - containerTop > 24) break;
      nextIndex = index;
    }
    // 贴底时最后一轮的回答可能把锚点顶出上沿之外，直接按“到底即最后一轮”处理
    const atBottom =
      container.scrollHeight - container.scrollTop - container.clientHeight < 8;
    setActiveTurnIndex(atBottom ? anchors.length - 1 : nextIndex);
  };

  const scrollToUserMessage = (messageId: string): void => {
    const container = messagesContainerRef.current;
    if (!container) return;

    const target = Array.from(
      container.querySelectorAll<HTMLElement>('[data-message-id]')
    ).find((element) => element.dataset.messageId === messageId);
    if (!target) return;

    // 跳转期间关掉「贴底跟随」，否则流式更新会立刻把视图拽回底部
    isNearBottomRef.current = false;
    scrollToBottomRef.current = false;

    const top =
      target.getBoundingClientRect().top -
      container.getBoundingClientRect().top +
      container.scrollTop -
      12;
    container.scrollTo({ top: Math.max(0, top), behavior: 'smooth' });
  };

  useEffect(() => {
    setActiveTurnIndex(0);
  }, [activeSessionId]);

  useEffect(() => {
    const container = messagesContainerRef.current;
    if (container) syncActiveTurnFromScroll(container);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [turnNavItems]);

  useEffect(
    () => () => {
      if (turnNavRafRef.current !== null) {
        cancelAnimationFrame(turnNavRafRef.current);
        turnNavRafRef.current = null;
      }
    },
    []
  );

  const loadAgents = useCallback(async (): Promise<void> => {
    if (USE_MOCK_CHAT) {
      setAgents([...MOCK_AGENTS]);
      setAgentsLoading(false);
      setAgentsError(null);
      return;
    }

    setAgentsLoading(true);
    setAgentsError(null);

    try {
      const response = await getAgents({
        page: 1,
        pageSize: 100,
        status: 'PUBLISHED'
      });
      setAgents(response.items);
      const firstAgent = response.items[0];
      if (firstAgent) {
        setSelectedAgentId((current) => current ?? firstAgent.id);
      }
    } catch (requestError) {
      setAgents([]);
      setAgentsError(
        requestError instanceof Error ? requestError.message : '智能体列表加载失败'
      );
    } finally {
      setAgentsLoading(false);
    }
  }, []);

  const loadConversations = useCallback(
    async (page: number, replace: boolean, agentId: string): Promise<void> => {
      const requestId = ++historyListRequestRef.current;
      if (replace) {
        setConversations([]);
        setConversationsPage(1);
        setConversationsTotal(0);
        setHistoryLoading(true);
        setHistoryError(null);
      } else {
        setHistoryLoadingMore(true);
      }

      try {
        const response = await getConversations({
          page,
          size: CONVERSATION_PAGE_SIZE,
          agentId
        });

        if (requestId !== historyListRequestRef.current) return;
        setConversations((current) => (replace ? response.list : [...current, ...response.list]));
        setConversationsPage(response.page);
        setConversationsTotal(response.total);
      } catch (requestError) {
        if (requestId === historyListRequestRef.current && replace) {
          setHistoryError(
            requestError instanceof Error ? requestError.message : '对话历史加载失败'
          );
        }
      } finally {
        if (requestId === historyListRequestRef.current) {
          if (replace) setHistoryLoading(false);
          else setHistoryLoadingMore(false);
        }
      }
    },
    []
  );

  useEffect(() => {
    if (initialAgentsRequestedRef.current) return;
    initialAgentsRequestedRef.current = true;
    void loadAgents();
  }, [loadAgents]);

  useEffect(() => {
    if (USE_MOCK_CHAT) {
      setConversations([]);
      setConversationsTotal(0);
      setHistoryLoading(false);
      return;
    }

    if (!selectedAgentId) {
      historyListRequestRef.current += 1;
      setConversations([]);
      setConversationsPage(1);
      setConversationsTotal(0);
      setHistoryError(null);
      setHistoryLoading(false);
      setHistoryLoadingMore(false);
      return;
    }

    void loadConversations(1, true, selectedAgentId);
  }, [loadConversations, selectedAgentId]);

  const updateAssistant = (
    sessionId: string,
    assistantMessageId: string,
    updater: (message: ChatMessage) => ChatMessage
  ): void => {
    if (activeRequestSessionRef.current !== sessionId) return;

    setSessions((currentSessions) =>
      currentSessions.map((session) =>
        session.id === sessionId
          ? {
              ...session,
              messages: updateMessage(session.messages, assistantMessageId, updater)
            }
          : session
      )
    );
  };

  const finishRequest = (sessionId: string): void => {
    if (activeRequestSessionRef.current !== sessionId) return;

    requestInFlightRef.current = false;
    activeRequestSessionRef.current = null;
    activeAssistantRef.current = null;
    abortControllerRef.current = null;
    setRunning(false);
  };

  const cancelCurrentRequest = (): void => {
    if (!requestInFlightRef.current) return;

    const activeAssistant = activeAssistantRef.current;
    abortControllerRef.current?.abort();

    if (activeAssistant) {
      updateAssistant(activeAssistant.sessionId, activeAssistant.messageId, (message) => ({
        ...message,
        status: 'stopped'
      }));
      finishRequest(activeAssistant.sessionId);
    } else {
      requestInFlightRef.current = false;
      activeRequestSessionRef.current = null;
      abortControllerRef.current = null;
      setRunning(false);
    }
  };

  const loadMoreConversations = (): void => {
    if (
      !selectedAgentId ||
      historyLoading ||
      historyLoadingMore ||
      conversations.length >= conversationsTotal
    ) {
      return;
    }
    void loadConversations(conversationsPage + 1, false, selectedAgentId);
  };

  const openConversation = async (conversation: ConversationSummary): Promise<void> => {
    if (activeSession?.conversationId === conversation.id) return;

    cancelCurrentRequest();
    const requestId = ++historyRequestRef.current;
    setLoadingConversationId(conversation.id);
    setError(null);

    try {
      const response = await getConversationMessages(conversation.id, {
        limit: MESSAGE_PAGE_SIZE
      });

      if (requestId !== historyRequestRef.current) return;

      const session: ChatSession = {
        id: conversation.id,
        conversationId: conversation.id,
        agentId: conversation.agentId,
        title: conversation.title,
        messages: toChatMessages(response.list)
      };

      scrollToBottomRef.current = true;
      isNearBottomRef.current = true;
      setSessions((currentSessions) => [
        session,
        ...currentSessions.filter(
          (item) => item.id !== conversation.id && item.conversationId !== conversation.id
        )
      ]);
      setActiveSessionId(conversation.id);
      setSelectedAgentId(conversation.agentId);
      setText('');
      setMessagePage({
        conversationId: conversation.id,
        nextCursor: response.nextCursor,
        summaryUntilSeq: response.summaryUntilSeq
      });
      setLoadingEarlier(false);
    } catch (requestError) {
      if (requestId === historyRequestRef.current) {
        setError(requestError instanceof Error ? requestError.message : '历史消息加载失败');
      }
    } finally {
      if (requestId === historyRequestRef.current) {
        setLoadingConversationId(null);
      }
    }
  };

  const archiveConversationFromList = async (
    conversation: ConversationSummary
  ): Promise<void> => {
    try {
      await archiveConversation(conversation.id, true);
      setConversations((current) =>
        current.filter((item) => item.id !== conversation.id)
      );
      setConversationsTotal((current) => Math.max(0, current - 1));
      if (selectedConversationId === conversation.id) {
        resetConversation();
      }
      message.success('会话已归档');
    } catch (requestError) {
      message.error(errorTextOf(requestError, '归档会话失败'));
    }
  };

  const deleteConversation = (conversation: ConversationSummary): void => {
    ConfirmDelete(
      async () => {
        try {
          await deleteConversationToRecycleBin(conversation.id);
          setConversations((current) =>
            current.filter((item) => item.id !== conversation.id)
          );
          setConversationsTotal((current) => Math.max(0, current - 1));
          if (selectedConversationId === conversation.id) {
            resetConversation();
          }
          message.success('会话已移入回收站');
        } catch (requestError) {
          message.error(errorTextOf(requestError, '删除会话失败'));
        }
      },
      '删除会话',
      '删除后会话会进入回收站，是否继续？'
    );
  };

  const loadEarlierMessages = async (): Promise<void> => {
    const conversationId = activeSession?.conversationId;
    if (!conversationId || !nextCursor || loadingEarlier) return;

    setLoadingEarlier(true);

    try {
      const response = await getConversationMessages(conversationId, {
        limit: MESSAGE_PAGE_SIZE,
        cursor: nextCursor
      });
      const earlierMessages = toChatMessages(response.list);
      const container = messagesContainerRef.current;

      if (container) {
        preserveScrollRef.current = {
          height: container.scrollHeight,
          top: container.scrollTop
        };
      }

      setSessions((currentSessions) =>
        currentSessions.map((session) =>
          session.conversationId === conversationId
            ? {
                ...session,
                messages: mergeChatMessages(earlierMessages, session.messages)
              }
            : session
        )
      );
      setMessagePage((current) =>
        current?.conversationId === conversationId
          ? {
              conversationId,
              nextCursor: response.nextCursor,
              // 翻更早的页时摘要边界可能已变化（期间发生过压缩），以最新响应为准
              summaryUntilSeq: response.summaryUntilSeq ?? current.summaryUntilSeq
            }
          : current
      );
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : '更早消息加载失败');
    } finally {
      setLoadingEarlier(false);
    }
  };

  const resetConversation = (): void => {
    cancelCurrentRequest();
    historyRequestRef.current += 1;
    setLoadingConversationId(null);
    setLoadingEarlier(false);
    setMessagePage(null);
    setActiveSessionId(null);
    scrollToBottomRef.current = false;
    preserveScrollRef.current = null;
    isNearBottomRef.current = true;
    setText('');
    setError(null);
  };

  const startNewChat = (agentId: string): void => {
    resetConversation();
    setSelectedAgentId(agentId);
    setAgentPickerOpen(false);
  };

  const handleNewChat = (): void => {
    if (!selectedAgentId) return;
    startNewChat(selectedAgentId);
  };

  const handleAgentSelected = (agent: AgentItem): void => {
    setAgentPickerOpen(false);
    setError(null);
    if (agent.id === selectedAgentId) return;

    const shouldStartNewChat = Boolean(activeSession?.conversationId) || messages.length > 0;
    resetConversation();
    historyListRequestRef.current += 1;
    setSelectedAgentId(agent.id);

    if (shouldStartNewChat) {
      message.success(`已切换至 ${agent.name}，已为你开启新对话。`);
    }
  };

  const send = async (): Promise<void> => {
    const content = text.trim();
    // 允许「只丢一个附件不打字」：后端 ChatRequestDTO 的契约就是
    // content 与 attachmentIds 至少一样，两样都空才拒绝。
    if (
      (!content && pendingAttachments.length === 0) ||
      requestInFlightRef.current ||
      loadingConversationId ||
      agentsLoading ||
      agents.length === 0
    ) {
      return;
    }

    const agentId = activeSession?.agentId ?? selectedAgentId;
    const agentName = activeSession?.agentName ?? selectedAgent?.name ?? null;

    if (!agentId) {
      setError('请先选择 Agent，再发送消息。');
      return;
    }

    const baseMessages = activeSession?.messages ?? [];
    const sentAttachments = pendingAttachments;
    const userMessage: ChatMessage = {
      id: createMessageId(),
      role: 'user',
      content,
      status: 'completed',
      // 立刻挂到气泡上：上传后到服务端回包之间，用户要能看见自己附了什么
      ...(sentAttachments.length > 0 ? { attachments: sentAttachments } : {})
    };
    const assistantMessageId = createMessageId();
    const assistantMessage: ChatMessage = {
      id: assistantMessageId,
      role: 'assistant',
      content: '',
      status: 'streaming',
      toolCalls: [],
      references: []
    };
    const nextMessages = [...baseMessages, userMessage, assistantMessage];
    const sessionId = activeSession?.id ?? createMessageId();
    const isNewConversation = !activeSession?.conversationId;

    if (activeSession) {
      setSessions((currentSessions) =>
        currentSessions.map((session) =>
          session.id === activeSession.id
            ? {
                ...session,
                agentId,
                agentName: agentName ?? undefined,
                messages: nextMessages
              }
            : session
        )
      );
    } else {
      const newSession: ChatSession = {
        id: sessionId,
        title: content.slice(0, 30),
        agentId,
        agentName: agentName ?? undefined,
        messages: nextMessages
      };

      setSessions((currentSessions) => [newSession, ...currentSessions]);
      setActiveSessionId(sessionId);
    }

    setText('');
    // 附件与输入框同一步清空：fileId 已经交给服务端，留着反而会让用户
    // 以为「再点一次发送会重新发送这些文件」，造成重复附件。
    setPendingAttachments([]);
    setError(null);
    setRunning(true);
    requestInFlightRef.current = true;
    activeRequestSessionRef.current = sessionId;
    activeAssistantRef.current = { sessionId, messageId: assistantMessageId };

    const controller = new AbortController();
    abortControllerRef.current = controller;
    const traceId = createTraceId();
    let settled = false;

    const handlers: SseHandlers = {
      onStart: (data) => {
        setSessions((currentSessions) =>
          currentSessions.map((session) =>
            session.id === sessionId
              ? {
                  ...session,
                  conversationId: data.conversationId,
                  lastTraceId: data.traceId,
                  userMessageId: data.userMessageId
                }
              : session
          )
        );

        updateAssistant(sessionId, assistantMessageId, (message) => ({
          ...message,
          serverMessageId: data.assistantMessageId,
          seq: data.assistantSeq
        }));

        if (isNewConversation && !USE_MOCK_CHAT) {
          void loadConversations(1, true, agentId);
        }
      },

      onToken: (data) => {
        updateAssistant(sessionId, assistantMessageId, (message) => ({
          ...message,
          ...(data.reasoning
            ? { reasoning: (message.reasoning ?? '') + data.text }
            : { content: message.content + data.text })
        }));
      },

      onToolCall: (data) => {
        updateAssistant(sessionId, assistantMessageId, (message) => {
          const toolCalls = [...(message.toolCalls ?? [])];
          const existing = toolCalls.findIndex((tool) => tool.toolCallId === data.toolCallId);
          const tool = {
            toolCallId: data.toolCallId,
            toolName: data.toolName,
            arguments: data.arguments
          };

          if (existing === -1) toolCalls.push(tool);
          else toolCalls[existing] = { ...toolCalls[existing], ...tool };

          return { ...message, toolCalls };
        });
      },

      onToolResult: (data) => {
        updateAssistant(sessionId, assistantMessageId, (message) => {
          const toolCalls = [...(message.toolCalls ?? [])];
          const index = toolCalls.findIndex((tool) => tool.toolCallId === data.toolCallId);
          const result = {
            toolCallId: data.toolCallId,
            toolName: data.toolName,
            arguments: toolCalls[index]?.arguments ?? {},
            status: data.status,
            output: data.output,
            error: data.error,
            durationMs: data.durationMs
          };

          if (index === -1) toolCalls.push(result);
          else toolCalls[index] = { ...toolCalls[index], ...result };

          return { ...message, toolCalls };
        });
      },

      onReference: (data) => {
        updateAssistant(sessionId, assistantMessageId, (message) => {
          const toolCalls = [...(message.toolCalls ?? [])];

          /*
            优先按 toolCallId 精确匹配。

            此前只能靠 findLastKnowledgeToolIndex 找「最后一个知识库工具」，
            那是**按顺序猜归属**：只要历史里有多条引用（或将来工具并行执行），
            引用就会挂到错误的工具卡片下面，而且没有任何报错。

            现在 Python 会给每条引用打上产出它的 toolCallId；
            prefetch 来源（模型还没调工具）不带 id，也不该往任何工具卡片上挂，
            直接进 message.references 由「孤立引用」区块统一渲染。
          */
          const targetIndex = data.toolCallId
            ? toolCalls.findIndex((tool) => tool.toolCallId === data.toolCallId)
            : -1;

          if (targetIndex >= 0) {
            toolCalls[targetIndex] = {
              ...toolCalls[targetIndex],
              references: [...(toolCalls[targetIndex].references ?? []), data]
            };
          } else if (!data.toolCallId && data.source !== 'prefetch') {
            // 老版本 Python 不下发归属字段：退回到按最后一个知识库工具挂载，
            // 保持兼容（能跑，但多引用场景可能挂错——已由新版字段解决）
            const legacyIndex = findLastKnowledgeToolIndex(toolCalls);
            if (legacyIndex >= 0) {
              toolCalls[legacyIndex] = {
                ...toolCalls[legacyIndex],
                references: [...(toolCalls[legacyIndex].references ?? []), data]
              };
            }
          }

          return {
            ...message,
            toolCalls,
            references: [...(message.references ?? []), data]
          };
        });
      },

      onDone: (data) => {
        settled = true;
        updateAssistant(sessionId, assistantMessageId, (message) => ({
          ...message,
          status: 'completed',
          stats: data,
          /*
            usage 与 stats 同时写：stats 是 done 帧原样（含 truncated/degraded 等），
            usage 是「气泡底部那一行」的统一形状。
            历史会话走 toChatMessages 得到同形状的 usage，
            这样渲染统计行时不必再区分「新对话 / 历史」两套数据源。
          */
          usage: {
            model: data.model,
            promptTokens: data.promptTokens,
            completionTokens: data.completionTokens,
            reasoningTokens: data.reasoningTokens,
            totalTokens: data.totalTokens,
            latencyMs: data.durationMs,
            ttftMs: data.ttftMs,
            finishReason: data.finishReason
          }
        }));
        finishRequest(sessionId);
      },

      onError: (requestError) => {
        settled = true;
        // 错误只挂在出错的那条回答气泡上（Item 的 status=error 分支会渲染）。
        //
        // 此前这里还额外 setError 一次，导致同一条信息出现两遍：
        // 顶部一条 Alert + 气泡内一个红 Tag。而 Alert 在消息区顶部，
        // 用户流式滚到底部时根本看不到它，反而是气泡内的提示更就位。
        // 顶部 Alert 因此已从渲染中移除，错误只保留在气泡里。
        updateAssistant(sessionId, assistantMessageId, (message) => ({
          ...message,
          status: 'error',
          errorMessage: requestError.message,
          // 码要一起留下：渲染时据此决定是否给「去模型管理」这类动作入口。
          // 只留文案的话，前端无从判断该不该给跳转 —— 50202 和 50000 的
          // 处理方式完全不同，前者用户自己能解决，后者只能等排查。
          errorCode: requestError.code
        }));
        finishRequest(sessionId);
      }
    };

    try {
      if (USE_MOCK_CHAT) {
        await streamMockChat({
          content,
          conversationId: activeSession?.conversationId,
          signal: controller.signal,
          handlers
        });
      } else {
        await streamChat(
          {
            content,
            agentId,
            ...(activeSession?.conversationId
              ? { conversationId: activeSession.conversationId }
              : {}),
            // 只传 fileId：URL 由后端按归属反查，前端给 URL 等于把 SSRF 面打开
            ...(sentAttachments.length > 0
              ? { attachmentIds: sentAttachments.map((item) => item.fileId) }
              : {}),
            isPreview: previewMode
          },
          handlers,
          {
            signal: controller.signal,
            credentials: 'include',
            headers: {
              'X-Trace-Id': traceId
            }
          }
        );
      }
    } catch (requestError) {
      if (!(requestError instanceof Error && requestError.name === 'AbortError')) {
        handlers.onError?.(
          requestError instanceof Error
            ? new ChatStreamError(requestError.message)
            : new ChatStreamError(String(requestError))
        );
      }
    } finally {
      if (!settled && activeRequestSessionRef.current === sessionId) {
        if (controller.signal.aborted) {
          updateAssistant(sessionId, assistantMessageId, (message) => ({
            ...message,
            status: 'stopped'
          }));
        } else {
          // 与 onError 同一口径：错误只挂在气泡上，不再同时弹顶部 Alert。
          const message = 'SSE 连接已结束，但未收到 done 或 error 事件。';
          updateAssistant(sessionId, assistantMessageId, (assistant) => ({
            ...assistant,
            status: 'error',
            errorMessage: message
          }));
        }
        finishRequest(sessionId);
      }
    }
  };

  return (
    <div className="chat-page">
      {!historyCollapsed && (
        <ConversationHistory
          conversations={conversations}
          selectedId={selectedConversationId}
          collapsed={false}
          loading={historyLoading}
          loadingMore={historyLoadingMore}
          loadingConversationId={loadingConversationId}
          hasMore={conversations.length < conversationsTotal}
          error={historyError}
          onToggle={() => setHistoryCollapsed(true)}
          onSelect={(conversation) => void openConversation(conversation)}
          onArchive={(conversation) => void archiveConversationFromList(conversation)}
          onDelete={deleteConversation}
          onLoadMore={loadMoreConversations}
          onRetry={() => {
            if (selectedAgentId) void loadConversations(1, true, selectedAgentId);
          }}
        />
      )}

      <RecycleBinDrawer
        open={recycleBinOpen}
        onClose={() => setRecycleBinOpen(false)}
        onRestored={() => {
          if (selectedAgentId) void loadConversations(1, true, selectedAgentId);
        }}
      />

      <ArchivedConversationsModal
        open={archiveOpen}
        agentId={selectedAgentId}
        onClose={() => setArchiveOpen(false)}
        onChanged={() => {
          if (selectedAgentId) void loadConversations(1, true, selectedAgentId);
        }}
      />

      <main className="chat-main">
        <ConversationTurnNav
          items={turnNavItems}
          activeIndex={safeTurnNavIndex}
          onSelect={scrollToUserMessage}
        />

        <div className="chat-topbar">
          <div className="chat-topbar__left">
            {historyCollapsed && (
              <Button
                type="text"
                className="chat-history-toggle"
                icon={<HistoryOutlined />}
                onClick={() => setHistoryCollapsed(false)}
                aria-label="展开对话历史"
                title="展开对话历史"
              />
            )}

            <Button
              className="chat-agent-button"
              onClick={() => setAgentPickerOpen(true)}
              aria-label="选择智能体"
            >
              <RobotOutlined />
              <span className="chat-agent-button__name">
                {selectedAgentName || (agentsLoading ? '正在加载智能体...' : '选择智能体')}
              </span>
              <DownOutlined
                className={`chat-agent-button__arrow${
                  agentPickerOpen ? ' chat-agent-button__arrow--open' : ''
                }`}
              />
            </Button>
          </div>

          <div className="chat-topbar__actions">
            <Button
              type="primary"
              className="chat-new-button"
              icon={<PlusOutlined />}
              onClick={handleNewChat}
              disabled={agentsLoading || !selectedAgentId}
            >
              新建对话
            </Button>
            
        <span className="chat-toolbox-trigger">
          <Dropdown
            trigger={['click']}
            placement="bottomRight"
            open={toolboxOpen}
            onOpenChange={setToolboxOpen}
            dropdownRender={() => (
              <div className="chat-toolbox-menu" role="menu" aria-label="工具箱">
                <Tooltip
                  title="归档列表"
                  placement="left"
                  zIndex={1300}
                  arrowPointAtCenter
                  destroyTooltipOnHide
                >
                  <button
                    type="button"
                    className="chat-toolbox-menu__item"
                    aria-label="归档列表"
                    role="menuitem"
                    onClick={() => {
                      setToolboxOpen(false);
                      setRecycleBinOpen(false);
                      setArchiveOpen(true);
                    }}
                  >
                    <InboxOutlined />
                  </button>
                </Tooltip>

                <Tooltip
                  title="回收站"
                  placement="left"
                  zIndex={1300}
                  arrowPointAtCenter
                  destroyTooltipOnHide
                >
                  <button
                    type="button"
                    className="chat-toolbox-menu__item"
                    aria-label="回收站"
                    role="menuitem"
                    onClick={() => {
                      setToolboxOpen(false);
                      setArchiveOpen(false);
                      setRecycleBinOpen(true);
                    }}
                  >
                    <DeleteOutlined />
                  </button>
                </Tooltip>

                <Tooltip
                  title="链路追踪"
                  placement="left"
                  zIndex={1300}
                  arrowPointAtCenter
                  destroyTooltipOnHide
                >
                  <button
                    type="button"
                    className="chat-toolbox-menu__item"
                    aria-label="链路追踪"
                    role="menuitem"
                    onClick={() => {
                      setToolboxOpen(false);
                      setArchiveOpen(false);
                      setRecycleBinOpen(false);
                      navigate(
                        selectedConversationId
                          ? `/app/traces?conversationId=${selectedConversationId}`
                          : '/app/traces'
                      );
                    }}
                  >
                    <NodeIndexOutlined />
                  </button>
                </Tooltip>
              </div>
            )}
          >
            <Tooltip
              title="工具箱"
              placement="bottom"
              open={toolboxOpen ? false : undefined}
              mouseLeaveDelay={0}
            >
              <Button
                className={`chat-trace-button chat-toolbox-button${
                  toolboxOpen ? ' chat-trace-button--active' : ''
                }`}
                icon={
                  <ToolOutlined
                    className={`chat-toolbox-button__icon${
                      toolboxOpen ? ' chat-toolbox-button__icon--open' : ''
                    }`}
                  />
                }
                aria-label="工具箱"
                aria-haspopup="menu"
                aria-expanded={toolboxOpen}
              />
            </Tooltip>
          </Dropdown>
        </span>
          </div>
        </div>

        <div
          ref={messagesContainerRef}
          className={`chat-messages${
            messages.length === 0 && !loadingConversationId ? ' chat-messages--empty' : ''
          }`}
          onScroll={(event) => {
            const container = event.currentTarget;
            isNearBottomRef.current =
              container.scrollHeight - container.scrollTop - container.clientHeight < 80;

            if (turnNavRafRef.current !== null) return;
            turnNavRafRef.current = requestAnimationFrame(() => {
              turnNavRafRef.current = null;
              syncActiveTurnFromScroll(container);
            });
          }}
        >
          {loadingConversationId ? (
            <div className="chat-empty">
              <Spin />
              <span className="chat-loading-text">正在加载历史消息...</span>
            </div>
          ) : (
            <>
              {nextCursor && (
                <Button
                  type="text"
                  block
                  className="chat-load-earlier"
                  loading={loadingEarlier}
                  onClick={() => void loadEarlierMessages()}
                >
                  加载更早消息
                </Button>
              )}

              {/*
                顶部 Alert 只承载「非消息级」错误：历史加载失败、未选 Agent 等。
                单轮对话失败刻意不在这里重复展示 —— 错误已经挂在对应气泡上
                （Item 的 status=error 分支），且气泡就在用户视线内；
                而这条 Alert 在消息区顶部，流式滚到底部时用户根本看不见。
              */}
              {error && <Alert className="chat-error" type="error" showIcon message={error} />}

              {messages.length === 0 ? (
                /*
                  空状态是「入口」不是「海报」：Orb 缩小、标题降一号，
                  把视觉重心让给下面的建议 chip —— 用户来这里是问问题，
                  不是来欣赏欢迎页。四条建议给了「能问什么」的具体样例。
                */
                <div className="chat-welcome">
                  <Orb
                    className="chat-welcome__orb"
                    state="reasoning"
                    size={72}
                    label="LingDa 智能体"
                  />
                  <h1>你好，我是 LingDa</h1>
                  <p>选择一个智能体，开始你的创作与探索</p>

                  {/*
                    用 button 而不是 div：键盘可 Tab 到、可回车触发。
                    点击只填文案并聚焦输入框，**不自动发送** ——
                    用户通常要在此基础上补一句「总结哪份文档」。
                  */}
                  <div className="chat-welcome__suggestions">
                    {WELCOME_SUGGESTIONS.map((suggestion) => (
                      <button
                        key={suggestion}
                        type="button"
                        className="chat-welcome__suggestion"
                        onClick={() => {
                          setText(suggestion);
                          /*
                             focus 放在下一帧：setText 触发的重渲染会替换
                            textarea 的内部状态，同一帧里 focus 可能落到
                            旧节点上，表现为「点了但没聚焦」。

                             antd TextArea 的 focus 只调 → 不滚动页面，
                            所以不需要传 preventScroll。
                          */
                          requestAnimationFrame(() => textareaRef.current?.focus());
                        }}
                      >
                        {suggestion}
                      </button>
                    ))}
                  </div>

                  {(agentsLoading || agentsError || agents.length === 0) && (
                    <small className="chat-welcome__availability">
                      {agentsLoading
                        ? '正在加载智能体...'
                        : agentsError
                          ? '智能体列表加载失败，请点击顶部智能体按钮重试'
                          : '暂无可用智能体'}
                    </small>
                  )}
                </div>
              ) : (
                <List
                  className="chat-message-list"
                  split={false}
                  dataSource={messages}
                  renderItem={(item) => (
                    /*
                      分隔标记必须包在 List.Item **外面**：List.Item 内部是
                      flex 布局（头像 + 消息体），塞进去会变成同一行的第三个元素，
                      布局直接坏掉。用 Fragment 让它作为独立的一块排在上方。
                      用 seq 判断而不是数组下标——跨页翻更早消息时下标不稳定。
                    */
                    <Fragment key={item.id}>
                      {summaryUntilSeq !== null && item.seq === summaryUntilSeq && (
                        <CompressionDivider turns={Math.ceil(item.seq / 2)} />
                      )}
                      <List.Item
                        className={`chat-message chat-message--${item.role}`}
                        data-message-id={item.role === 'user' ? item.id : undefined}
                      >
                        <div className="chat-message__body">
                          <div
                            className="chat-message__role"
                            title={item.role === 'assistant' ? selectedAgentName || 'AI' : undefined}
                          >
                            {item.role === 'user' ? '' : selectedAgentName || 'AI'}
                          </div>

                          {item.role === 'assistant' ? (
                            <AssistantOutput item={item} />
                          ) : (
                            <div className="chat-message__bubble">
                              {/*
                                附件在正文之上：图片本身是问题的一部分，
                                先看到图再读文字才符合阅读顺序。
                                纯附件消息（用户没打字）此时 content 为空，
                                ChatMarkdown 渲染空串即可，不必特判。
                              */}
                              {item.attachments && item.attachments.length > 0 && (
                                <div className="chat-attach-result">
                                  {item.attachments.map((attachment) =>
                                    attachment.kind === 'IMAGE' ? (
                                      <a
                                        key={attachment.fileId}
                                        href={fileRawUrl(attachment.fileId)}
                                        target="_blank"
                                        rel="noreferrer"
                                        className="chat-attach-result__image"
                                        title={attachment.fileName}
                                      >
                                        <img
                                          src={fileRawUrl(attachment.fileId)}
                                          alt={attachment.fileName}
                                          loading="lazy"
                                        />
                                      </a>
                                    ) : (
                                      <a
                                        key={attachment.fileId}
                                        href={fileRawUrl(attachment.fileId)}
                                        target="_blank"
                                        rel="noreferrer"
                                        className="chat-attach-result__doc"
                                        title={attachment.fileName}
                                      >
                                        <FileTextOutlined />
                                        <span>{attachment.fileName}</span>
                                      </a>
                                    )
                                  )}
                                </div>
                              )}
                              {item.content ? <ChatMarkdown content={item.content} /> : null}
                            </div>
                          )}
                        </div>
                      </List.Item>
                    </Fragment>
                  )}
                />
              )}

            </>
          )}
        </div>

        <div className="chat-composer">
          <div className="chat-composer__controls">
            {/*
              待发送附件。放在输入框上方而不是内部：
              antd TextArea 的 autoSize 会算高度，塞进去会让光标位置抖动。
            */}
            {pendingAttachments.length > 0 && (
              <ul className="chat-attach-list">
                {pendingAttachments.map((attachment) => (
                  <li key={attachment.fileId} className="chat-attach-chip">
                    {attachment.kind === 'IMAGE' ? (
                      <img
                        className="chat-attach-chip__thumb"
                        src={fileRawUrl(attachment.fileId)}
                        alt={attachment.fileName}
                      />
                    ) : (
                      <FileTextOutlined className="chat-attach-chip__icon" />
                    )}
                    <span className="chat-attach-chip__name" title={attachment.fileName}>
                      {attachment.fileName}
                    </span>
                    <button
                      type="button"
                      className="chat-attach-chip__remove"
                      aria-label={`移除 ${attachment.fileName}`}
                      onClick={() =>
                        setPendingAttachments((current) =>
                          current.filter((item) => item.fileId !== attachment.fileId)
                        )
                      }
                    >
                      <CloseOutlined />
                    </button>
                  </li>
                ))}
              </ul>
            )}

            <Input.TextArea
              ref={textareaRef}
              className="chat-input"
              value={text}
              onChange={(event) => setText(event.target.value)}
              onPressEnter={(event) => {
                if (event.shiftKey) return;
                event.preventDefault();
                if (
                  !requestInFlightRef.current &&
                  !loadingConversationId &&
                  !agentsLoading &&
                  agents.length > 0 &&
                  (text.trim() || pendingAttachments.length > 0)
                ) {
                  void send();
                }
              }}
              autoSize={{ minRows: 1, maxRows: 8 }}
              placeholder="输入你想咨询的内容……"
              aria-label="输入消息"
            />

            {/*
              footer 左侧提示 + 右侧按钮。
              提示用 margin-right:auto 把按钮顶到右边，没有 justify-content:space-between
              —— 那样在「停止」与「发送」切换时，提示文字会跟着左右跳。
            */}
            <div className="chat-composer__footer">
              <ChatAttachmentPicker
                count={pendingAttachments.length}
                disabled={requestInFlightRef.current}
                onUploaded={(attachment) =>
                  // 按 fileId 去重：重复选同一个文件不该出现两个 chip
                  setPendingAttachments((current) =>
                    current.some((item) => item.fileId === attachment.fileId)
                      ? current
                      : current.length >= MAX_CHAT_ATTACHMENTS
                        ? current
                        : [...current, attachment]
                  )
                }
              />
              <span className="chat-composer__hint">Enter 发送 · Shift+Enter 换行</span>
              {running ? (
                <Button danger className="chat-stop-button" onClick={cancelCurrentRequest}>
                  停止生成
                </Button>
              ) : (
                <Button
                  type="primary"
                  className="chat-send-button"
                  disabled={
                    // 只传附件、不打字也是合法一轮
                    (!text.trim() && pendingAttachments.length === 0) ||
                    loadingConversationId !== null ||
                    agentsLoading ||
                    agents.length === 0
                  }
                  onClick={() => void send()}
                >
                  发送
                </Button>
              )}
            </div>
          </div>
        </div>
      </main>

      <AgentPickerModal
        open={agentPickerOpen}
        currentAgentId={selectedAgentId}
        agents={agents}
        loading={agentsLoading}
        loadError={agentsError}
        onCancel={() => setAgentPickerOpen(false)}
        onConfirm={handleAgentSelected}
        onRetry={() => void loadAgents()}
      />

    </div>
  );
}

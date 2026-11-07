// minicoze-web/src/pages/ConversationChatPage.tsx
import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  DownOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  PlusOutlined,
  RobotOutlined
} from '@ant-design/icons';
// Empty 是链路追踪入口那一版需要的；Space 由对方版本移除，这里不再引入
import { Alert, Button, Input, List, Spin, Tag } from 'antd';
import type { AgentItem } from '../api/agents';
import { streamChat } from '../api/chat';
import {
  getConversationMessages,
  getConversations,
  type ConversationMessage,
  type ConversationSummary
} from '../api/conversations';
import AgentPickerModal from '../components/AgentPickerModal';
import ConversationHistory from '../components/ConversationHistory';
import {
  DEFAULT_MOCK_AGENT_ID,
  MOCK_AGENTS,
  streamMockChat,
  type ChatMessage,
  type ChatSession
} from '../mocks/chatMock';
import { ChatStreamError, type SseHandlers } from '../utils/sse';
import '../styles/ChatPage.css';

const USE_MOCK_CHAT = import.meta.env.VITE_CHAT_MODE === 'mock';

// 真实联调临时测试配置：必须是后端已发布的 Agent ID；未配置时仍走 Agent 选择器
const TEST_AGENT_ID = (import.meta.env.VITE_CHAT_AGENT_ID ?? '').trim();
const TEST_AGENT_NAME = (import.meta.env.VITE_CHAT_AGENT_NAME ?? '').trim();
const CONVERSATION_PAGE_SIZE = 20;
const MESSAGE_PAGE_SIZE = 50;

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
    .map((message) => ({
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
      toolCalls: message.toolCalls?.map((tool) => ({
        toolCallId: tool.toolCallId,
        toolName: tool.toolName,
        arguments: tool.arguments ?? {},
        status: tool.status,
        output: tool.output,
        error: tool.error,
        durationMs: tool.durationMs
      })),
      references: message.references?.map((reference) => ({ ...reference })),
      errorMessage: message.errorMessage ?? undefined
    }));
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
  const [sessions, setSessions] = useState<ChatSession[]>([]);
  const [conversations, setConversations] = useState<ConversationSummary[]>([]);
  const [conversationsPage, setConversationsPage] = useState(1);
  const [conversationsTotal, setConversationsTotal] = useState(0);
  const [historyLoading, setHistoryLoading] = useState(!USE_MOCK_CHAT);
  const [historyLoadingMore, setHistoryLoadingMore] = useState(false);
  const [historyError, setHistoryError] = useState<string | null>(null);
  const [historyCollapsed, setHistoryCollapsed] = useState(true);
  const [loadingConversationId, setLoadingConversationId] = useState<string | null>(null);
  const [messagePage, setMessagePage] = useState<{
    conversationId: string;
    nextCursor: string | null;
  } | null>(null);
  const [loadingEarlier, setLoadingEarlier] = useState(false);
  const [activeSessionId, setActiveSessionId] = useState<string | null>(
    () => sessions[0]?.id ?? null
  );
  const [running, setRunning] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [agentPickerOpen, setAgentPickerOpen] = useState(false);
  const [selectedAgentId, setSelectedAgentId] = useState<string | null>(null);
  const [selectedAgentName, setSelectedAgentName] = useState<string | null>(null);
  const abortControllerRef = useRef<AbortController | null>(null);
  const requestInFlightRef = useRef(false);
  const activeRequestSessionRef = useRef<string | null>(null);
  const activeAssistantRef = useRef<{ sessionId: string; messageId: string } | null>(null);
  const historyRequestRef = useRef(0);
  const initialHistoryRequestedRef = useRef(false);
  const activeSession = sessions.find((session) => session.id === activeSessionId) ?? null;

  useEffect(() => {
    if (previewMode && previewAgentId) {
      setSelectedAgentId(previewAgentId);
      setSelectedAgentName(null);
      setAgentPickerOpen(false);
    }
  }, [previewMode, previewAgentId]);
  const messages = activeSession?.messages ?? [];
  const selectedConversationId = activeSession?.conversationId ?? null;
  const nextCursor =
    messagePage?.conversationId === selectedConversationId ? messagePage.nextCursor : null;

  const loadConversations = useCallback(async (page: number, replace: boolean): Promise<void> => {
    if (replace) setHistoryLoading(true);
    else setHistoryLoadingMore(true);
    if (replace) setHistoryError(null);

    try {
      const response = await getConversations({
        page,
        size: CONVERSATION_PAGE_SIZE
      });

      setConversations((current) => (replace ? response.list : [...current, ...response.list]));
      setConversationsPage(response.page);
      setConversationsTotal(response.total);
    } catch (requestError) {
      if (replace) {
        setHistoryError(requestError instanceof Error ? requestError.message : '对话历史加载失败');
      }
    } finally {
      if (replace) setHistoryLoading(false);
      else setHistoryLoadingMore(false);
    }
  }, []);

  useEffect(() => {
    if (USE_MOCK_CHAT) {
      setHistoryLoading(false);
      return;
    }

    if (initialHistoryRequestedRef.current) return;
    initialHistoryRequestedRef.current = true;
    void loadConversations(1, true);
  }, [loadConversations]);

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
    if (historyLoading || historyLoadingMore || conversations.length >= conversationsTotal) return;
    void loadConversations(conversationsPage + 1, false);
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

      setSessions((currentSessions) => [
        session,
        ...currentSessions.filter(
          (item) => item.id !== conversation.id && item.conversationId !== conversation.id
        )
      ]);
      setActiveSessionId(conversation.id);
      setSelectedAgentId(conversation.agentId);
      setSelectedAgentName(null);
      setText('');
      setMessagePage({
        conversationId: conversation.id,
        nextCursor: response.nextCursor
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
          ? { conversationId, nextCursor: response.nextCursor }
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
    setText('');
    setError(null);
  };

  const startNewChat = (agentId: string, agentName?: string): void => {
    resetConversation();
    setSelectedAgentId(agentId);
    setSelectedAgentName(agentName ?? null);
    setAgentPickerOpen(false);
  };

  const handleNewChat = (): void => {
    if (!selectedAgentId) return;
    startNewChat(selectedAgentId, selectedAgentName ?? undefined);
  };

  const handleAgentSelected = (agent: AgentItem): void => {
    setSelectedAgentId(agent.id);
    setSelectedAgentName(agent.name);
    setAgentPickerOpen(false);
    setError(null);
  };

  const send = async (): Promise<void> => {
    const content = text.trim();
    if (!content || requestInFlightRef.current || loadingConversationId) return;

    const agentId =
      activeSession?.agentId ??
      selectedAgentId ??
      (USE_MOCK_CHAT ? DEFAULT_MOCK_AGENT_ID : TEST_AGENT_ID || null);
    const agentName =
      activeSession?.agentName ??
      selectedAgentName ??
      (USE_MOCK_CHAT ? MOCK_AGENTS[0].name : TEST_AGENT_NAME || null);

    if (!agentId) {
      setError('请先选择 Agent，再发送消息。');
      return;
    }

    const baseMessages = activeSession?.messages ?? [];
    const userMessage: ChatMessage = {
      id: createMessageId(),
      role: 'user',
      content,
      status: 'completed'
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
          void loadConversations(1, true);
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
        updateAssistant(sessionId, assistantMessageId, (message) => ({
          ...message,
          references: [...(message.references ?? []), data]
        }));
      },

      onDone: (data) => {
        settled = true;
        updateAssistant(sessionId, assistantMessageId, (message) => ({
          ...message,
          status: 'completed',
          stats: data
        }));
        finishRequest(sessionId);
      },

      onError: (requestError) => {
        settled = true;
        updateAssistant(sessionId, assistantMessageId, (message) => ({
          ...message,
          status: 'error',
          errorMessage: requestError.message
        }));
        setError(requestError.message);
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
          const message = 'SSE 连接已结束，但未收到 done 或 error 事件。';
          setError(message);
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
          onLoadMore={loadMoreConversations}
          onRetry={() => void loadConversations(1, true)}
        />
      )}

      <main className="chat-main">
        <div className="chat-topbar">
          <div className="chat-topbar__left">
            <Button
              type="text"
              className="chat-history-toggle"
              icon={historyCollapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
              onClick={() => setHistoryCollapsed((current) => !current)}
              aria-label={historyCollapsed ? '展开对话历史' : '收起对话历史'}
              title={historyCollapsed ? '展开对话历史' : '收起对话历史'}
            />

            <Button
              className="chat-agent-button"
              onClick={() => setAgentPickerOpen(true)}
              aria-label="选择智能体"
            >
              <RobotOutlined />
              <span className="chat-agent-button__name">{selectedAgentName || '选择智能体'}</span>
              <DownOutlined
                className={`chat-agent-button__arrow${
                  agentPickerOpen ? ' chat-agent-button__arrow--open' : ''
                }`}
              />
            </Button>
          </div>

          <Button
            type="primary"
            className="chat-new-button"
            icon={<PlusOutlined />}
            onClick={handleNewChat}
            disabled={!selectedAgentId}
          >
            新建对话
          </Button>
          {/*
            链路入口。消息表本身不带 traceId（后端 MessageVO 没有这个字段，要加得动对方接口），
            所以这里按"会话"维度进链路列表：列表页支持 conversationId 过滤，点进去就是这一轮轮的链路。
          */}
          <Button
            className="chat-trace-button"
            style={{ marginLeft: 8 }}
            onClick={() =>
              navigate(
                selectedConversationId
                  ? `/app/traces?conversationId=${selectedConversationId}`
                  : '/app/traces'
              )
            }
          >
            查看链路
          </Button>
        </div>

        <div
          className={`chat-messages${
            messages.length === 0 && !loadingConversationId ? ' chat-messages--empty' : ''
          }`}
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

              {error && <Alert className="chat-error" type="error" showIcon message={error} />}

              {messages.length === 0 ? (
                <div className="chat-welcome">
                  <h1>你好，今天有什么可以帮你？</h1>
                  <p>选择一个智能体，开始你的对话</p>
                </div>
              ) : (
                <List
                  className="chat-message-list"
                  split={false}
                  dataSource={messages}
                  renderItem={(item) => (
                    <List.Item key={item.id} className={`chat-message chat-message--${item.role}`}>
                      <div className="chat-message__body">
                        <div className="chat-message__role">{item.role === 'user' ? '' : 'AI'}</div>

                        <div className="chat-message__bubble">
                          {item.content ||
                            (item.role === 'assistant' && item.status === 'streaming'
                              ? '正在思考……'
                              : '')}
                        </div>

                        {item.reasoning && (
                          <details className="chat-reasoning">
                            <summary>思考过程</summary>
                            <div>{item.reasoning}</div>
                          </details>
                        )}

                        {item.toolCalls && item.toolCalls.length > 0 && (
                          <div className="chat-detail chat-tool-events">
                            <Tag color="purple">工具执行记录</Tag>
                            {item.toolCalls.map((tool) => (
                              <div key={tool.toolCallId} className="chat-detail__item">
                                <strong>{tool.toolName}</strong>
                                <span>
                                  {' '}
                                  {tool.status ?? '调用中'}
                                  {tool.durationMs !== undefined ? ` · ${tool.durationMs}ms` : ''}
                                </span>
                                {tool.arguments && Object.keys(tool.arguments).length > 0 && (
                                  <div>参数：{formatValue(tool.arguments)}</div>
                                )}
                                {tool.output !== undefined && (
                                  <div>结果：{formatValue(tool.output)}</div>
                                )}
                                {tool.error && <div>错误：{tool.error}</div>}
                              </div>
                            ))}
                          </div>
                        )}

                        {item.references && item.references.length > 0 && (
                          <div className="chat-detail chat-references">
                            <Tag color="gold">参考资料</Tag>
                            {item.references.map((reference, index) => (
                              <div key={reference.chunkId} className="chat-detail__item">
                                {index + 1}. {reference.documentName ?? '未命名文档'}
                                {reference.score !== null ? `（匹配度 ${reference.score}）` : ''}
                              </div>
                            ))}
                          </div>
                        )}

                        {item.status === 'stopped' && <Tag className="chat-status">已停止生成</Tag>}
                        {item.status === 'error' && item.errorMessage && (
                          <Tag className="chat-status" color="error">
                            {item.errorMessage}
                          </Tag>
                        )}
                      </div>
                    </List.Item>
                  )}
                />
              )}
            </>
          )}
        </div>

        <div className="chat-composer">
          <div className="chat-composer__controls">
            <Input.TextArea
              className="chat-input"
              value={text}
              onChange={(event) => setText(event.target.value)}
              onPressEnter={(event) => {
                if (event.shiftKey) return;
                event.preventDefault();
                if (!requestInFlightRef.current && !loadingConversationId && text.trim()) {
                  void send();
                }
              }}
              autoSize={{ minRows: 3, maxRows: 5 }}
              placeholder="输入你想咨询的内容……"
            />

            <div className="chat-composer__footer">
              <span className="chat-composer__hint">
                {USE_MOCK_CHAT
                  ? 'Mock 流式模式 · 输入“模拟错误”可验证错误状态'
                  : '真实 SSE 模式 · AI 生成的内容可能存在误差'}
              </span>

              {running ? (
                <Button danger className="chat-stop-button" onClick={cancelCurrentRequest}>
                  停止生成
                </Button>
              ) : (
                <Button
                  type="primary"
                  className="chat-send-button"
                  disabled={!text.trim() || loadingConversationId !== null}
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
        mockAgents={USE_MOCK_CHAT ? MOCK_AGENTS : undefined}
        onCancel={() => setAgentPickerOpen(false)}
        onConfirm={handleAgentSelected}
      />
    </div>
  );
}

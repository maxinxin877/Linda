// minicoze-web/src/pages/ChatPage.tsx
import { useRef, useState } from 'react';
import { Alert, Button, Empty, Input, List, Space, Tag } from 'antd';
import type { AgentItem } from '../api/agents';
import { streamChat } from '../api/chat';
import AgentPickerModal from '../components/AgentPickerModal';
import {
  createInitialChatSessions,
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

export default function ChatPage() {
  const [text, setText] = useState('');
  const [sessions, setSessions] = useState<ChatSession[]>(() =>
    USE_MOCK_CHAT ? createInitialChatSessions() : []
  );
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
  const activeSession = sessions.find((session) => session.id === activeSessionId) ?? null;
  const messages = activeSession?.messages ?? [];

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

  const startNewChat = (agentId: string, agentName?: string): void => {
    cancelCurrentRequest();
    setSelectedAgentId(agentId);
    setSelectedAgentName(agentName ?? null);
    setAgentPickerOpen(false);
    setActiveSessionId(null);
    setText('');
    setError(null);
  };

  const handleNewChat = (): void => {
    // 配置了测试 Agent 时直接新建，避免真实模式必须先去拉 Agent 列表
    if (!USE_MOCK_CHAT && TEST_AGENT_ID) {
      startNewChat(TEST_AGENT_ID, TEST_AGENT_NAME || undefined);
      return;
    }

    setAgentPickerOpen(true);
  };

  const handleStartNewChat = (agent: AgentItem): void => {
    startNewChat(agent.id, agent.name);
  };

  const handleSwitchChat = (sessionId: string): void => {
    if (sessionId === activeSessionId) return;

    cancelCurrentRequest();
    const session = sessions.find((item) => item.id === sessionId);
    if (!session) return;

    setActiveSessionId(sessionId);
    setSelectedAgentId(session.agentId ?? null);
    setSelectedAgentName(session.agentName ?? null);
    setText('');
    setError(null);
  };

  const send = async (): Promise<void> => {
    const content = text.trim();
    if (!content || requestInFlightRef.current) return;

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
            isPreview: false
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
      <aside className="chat-sidebar">
        <Button type="primary" block className="chat-new-button" onClick={handleNewChat}>
          + 新建对话
        </Button>

        <div className="chat-sidebar__heading">最近对话</div>

        <div className="chat-session-list">
          {sessions.map((session) => (
            <div
              key={session.id}
              onClick={() => handleSwitchChat(session.id)}
              className={`chat-session ${
                session.id === activeSessionId ? 'chat-session--active' : ''
              }`}
            >
              <span className="chat-session__title">{session.title}</span>
            </div>
          ))}
        </div>
      </aside>

      <main className="chat-main">
        <div className="chat-messages">
          {error && <Alert className="chat-error" type="error" showIcon message={error} />}

          {messages.length === 0 ? (
            <div className="chat-empty">
              <Empty
                description={
                  selectedAgentId && selectedAgentName
                    ? `与 ${selectedAgentName} 开始一段新对话`
                    : '开始一段新对话'
                }
              />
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
        </div>

        <div className="chat-composer">
          <Space.Compact className="chat-composer__controls">
            <Input
              className="chat-input"
              value={text}
              onChange={(event) => setText(event.target.value)}
              onPressEnter={() => {
                if (!requestInFlightRef.current && text.trim()) void send();
              }}
              placeholder="输入消息……"
            />
            {running ? (
              <Button danger className="chat-stop-button" onClick={cancelCurrentRequest}>
                停止生成
              </Button>
            ) : (
              <Button
                type="primary"
                className="chat-send-button"
                disabled={!text.trim()}
                onClick={() => void send()}
              >
                发送
              </Button>
            )}
          </Space.Compact>

          <div className="chat-composer__hint">
            {USE_MOCK_CHAT
              ? 'Mock 流式模式 · 输入“模拟错误”可验证错误状态'
              : '真实 SSE 模式 · AI 生成的内容可能存在误差'}
          </div>
        </div>
      </main>

      <AgentPickerModal
        open={agentPickerOpen}
        mockAgents={USE_MOCK_CHAT ? MOCK_AGENTS : undefined}
        onCancel={() => setAgentPickerOpen(false)}
        onConfirm={handleStartNewChat}
      />
    </div>
  );
}

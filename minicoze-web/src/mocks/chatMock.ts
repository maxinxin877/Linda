import type { AgentItem } from '../api/agents';
import type { ChatAttachmentRef } from '../types/api';
import {
  ChatStreamError,
  dispatchSseEnvelope,
  type SseDoneData,
  type SseEnvelope,
  type SseEventType,
  type SseHandlers,
  type SseReferenceData
} from '../utils/sse';

export type ChatMessageStatus = 'streaming' | 'completed' | 'error' | 'stopped';

export type ChatReference = SseReferenceData;

export interface ChatToolCall {
  toolCallId: string;
  toolName: string;
  arguments: Record<string, unknown>;
  status?: 'SUCCESS' | 'FAILED';
  output?: unknown;
  error?: string | null;
  durationMs?: number;
  references?: ChatReference[];
}

/**
 * 气泡底部常驻显示的链路统计。
 *
 * 两个来源必须统一成这一个形状：
 * - 新对话：来自 done 帧（stats，SseDoneData）
 * - 历史会话：来自 GET /conversations/{id}/messages 的 tokenUsage 等字段
 *
 * 不直接复用 SseDoneData 是因为历史接口给不出 finishReason/degraded 这些字段，
 * 硬塞进去会造出一堆「假装存在」的值；渲染时也就分不清「真的 stop」和「不知道」。
 */
export type ChatMessageUsage = {
  model?: string | null;
  promptTokens?: number | null;
  completionTokens?: number | null;
  reasoningTokens?: number | null;
  totalTokens?: number | null;
  latencyMs?: number | null;
  ttftMs?: number | null;
  finishReason?: string | null;
};

export type ChatMessage = {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  reasoning?: string;
  status?: ChatMessageStatus;
  serverMessageId?: string;
  seq?: number;
  toolCalls?: ChatToolCall[];
  references?: ChatReference[];
  stats?: SseDoneData;
  usage?: ChatMessageUsage;
  errorMessage?: string;
  /**
   * 失败时的业务码。
   *
   * 为什么要存：同样的文案在不同码下要做不同事 ——
   * 50202（额度不足）要引导去充值，50000 只能让用户重试。
   * 只留 message 的话，前端无从判断该不该给跳转入口。
   */
  errorCode?: number;
  /**
   * 本轮附件。
   *
   * 用户消息才有值；assistant 消息恒为空。
   * 刚发出去时来自上传结果（无行 id），从历史拉回来时来自接口（有行 id），
   * 渲染层两者都要能处理。
   */
  attachments?: ChatAttachmentRef[];
};

export type ChatSession = {
  id: string;
  conversationId?: string;
  lastTraceId?: string;
  agentId?: string;
  agentName?: string;
  userMessageId?: string;
  title: string;
  messages: ChatMessage[];
};

export const DEFAULT_MOCK_AGENT_ID = 'mock-agent-general';

export const MOCK_AGENTS: AgentItem[] = [
  {
    id: DEFAULT_MOCK_AGENT_ID,
    name: '示例助手',
    description: '用于本地流式对话和工具调用演示',
    status: 'PUBLISHED',
    revision: '0',
  },
  {
    id: 'mock-agent-support',
    name: '客服助手',
    description: '模拟订单、物流和售后咨询',
    status: 'PUBLISHED',
    revision: '0',
  },
  {
    id: 'mock-agent-knowledge',
    name: '知识助手',
    description: null,
    status: 'PUBLISHED',
    revision: '0',
  }
];

const initialSessions: ChatSession[] = [
  {
    id: 'mock-session-order',
    title: '订单状态查询',
    messages: [
      {
        id: 'mock-order-user',
        role: 'user',
        content: '帮我查一下订单 MC20261020001 的物流状态。',
        status: 'completed'
      },
      {
        id: 'mock-order-assistant',
        role: 'assistant',
        content:
          '已查询到订单 MC20261020001：商品已于今天 10:20 发出，当前状态为“运输中”。预计明天下午送达。',
        status: 'completed',
        toolCalls: [
          {
            toolCallId: 'mock-call-order',
            toolName: '订单查询',
            arguments: { orderNo: 'MC20261020001' },
            status: 'SUCCESS',
            output: { status: '运输中' },
            error: null,
            durationMs: 86
          }
        ],
        references: [
          {
            chunkId: 'mock-ref-order',
            documentName: '订单履约说明',
            score: 0.92
          }
        ]
      }
    ]
  },
  {
    id: 'mock-session-expense',
    title: '差旅报销咨询',
    messages: [
      {
        id: 'mock-expense-user',
        role: 'user',
        content: '出差回来以后，报销需要准备哪些材料？',
        status: 'completed'
      },
      {
        id: 'mock-expense-assistant',
        role: 'assistant',
        content:
          '通常需要准备发票、行程单和出差审批记录，并在出差结束后 10 个工作日内提交。具体金额标准以公司现行差旅制度为准。',
        status: 'completed',
        references: [
          {
            chunkId: 'mock-ref-expense',
            documentName: '差旅报销制度',
            score: 0.88
          }
        ]
      }
    ]
  },
  {
    id: 'mock-session-product',
    title: 'Agent 能力介绍',
    messages: [
      {
        id: 'mock-product-user',
        role: 'user',
        content: '你能帮我做哪些事情？',
        status: 'completed'
      },
      {
        id: 'mock-product-assistant',
        role: 'assistant',
        content:
          '你可以让我回答问题、查询已绑定的知识库，或者在配置允许时调用工具。涉及实时业务数据时，我会展示工具调用过程。',
        status: 'completed'
      }
    ]
  }
];

export interface MockChatRequest {
  content: string;
  conversationId?: string;
  signal?: AbortSignal;
  handlers: SseHandlers;
}

function createMockId(prefix: string): string {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

function createMockReply(input: string): {
  content: string;
  withTool: boolean;
} {
  if (/停止测试/.test(input)) {
    return {
      content: '这是一条用于验证停止功能的较长 Mock 回复。'.repeat(6),
      withTool: false
    };
  }

  if (/订单|物流/.test(input)) {
    return {
      content:
        '这是一条 Mock 流式回复：示例订单当前处于“运输中”。真实联调后，这里会由 Agent 根据工具返回结果逐步生成回答。',
      withTool: true
    };
  }

  if (/报销|发票|制度/.test(input)) {
    return {
      content:
        '这是一条 Mock 流式回复：报销通常需要发票、行程单和审批记录。真实联调后，回答会来自 Agent 与知识库检索结果。',
      withTool: true
    };
  }

  return {
    content:
      '这是一条 Mock 流式回复。当前使用本地事件模拟逐字输出；收到 done 后消息才会结束生成状态。',
    withTool: false
  };
}

function wait(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('请求已取消', 'AbortError'));
      return;
    }

    const timer = globalThis.setTimeout(() => {
      signal?.removeEventListener('abort', handleAbort);
      resolve();
    }, ms);

    const handleAbort = (): void => {
      globalThis.clearTimeout(timer);
      reject(new DOMException('请求已取消', 'AbortError'));
    };

    signal?.addEventListener('abort', handleAbort, { once: true });
  });
}

function emit(type: SseEventType, data: unknown, handlers: SseHandlers): boolean {
  return dispatchSseEnvelope(
    {
      code: 0,
      message: 'ok',
      data: { type, data }
    } as SseEnvelope,
    handlers
  );
}

export function createInitialChatSessions(): ChatSession[] {
  return initialSessions.map((session) => ({
    ...session,
    messages: session.messages.map((message) => ({
      ...message,
      toolCalls: message.toolCalls?.map((tool) => ({ ...tool })),
      references: message.references?.map((reference) => ({ ...reference }))
    }))
  }));
}

export async function streamMockChat({
  content,
  conversationId,
  signal,
  handlers
}: MockChatRequest): Promise<void> {
  const resolvedConversationId = conversationId ?? createMockId('mock-conversation');
  const assistantMessageId = createMockId('mock-assistant');
  const reply = createMockReply(content);

  emit(
    'start',
    {
      conversationId: resolvedConversationId,
      userMessageId: createMockId('mock-user'),
      assistantMessageId,
      assistantSeq: 2,
      traceId: crypto.randomUUID().replace(/-/g, '')
    },
    handlers
  );

  await wait(120, signal);

  if (/思考/.test(content)) {
    for (const text of ['正在整理上下文，', '准备生成回答。']) {
      emit('token', { text, reasoning: true }, handlers);
      await wait(45, signal);
    }
  }

  if (reply.withTool) {
    const toolCallId = createMockId('mock-tool');
    const toolName = /订单|物流/.test(content) ? '订单查询' : '知识库检索';

    emit(
      'tool_call',
      {
        toolCallId,
        toolName,
        arguments: { query: content }
      },
      handlers
    );
    await wait(90, signal);
    emit(
      'tool_result',
      {
        toolCallId,
        toolName,
        status: 'SUCCESS',
        output: /订单|物流/.test(content) ? { status: '运输中' } : { hits: 1 },
        error: null,
        durationMs: 86
      },
      handlers
    );
    await wait(60, signal);
    emit(
      'reference',
      {
        chunkId: createMockId('mock-reference'),
        documentName: /订单|物流/.test(content) ? '订单履约说明' : '差旅报销制度',
        score: 0.9
      },
      handlers
    );
    await wait(90, signal);
  }

  if (/模拟错误/.test(content)) {
    handlers.onError?.(new ChatStreamError('Mock 流式服务返回了错误', 50000), {
      code: 50000,
      message: 'Mock 流式服务返回了错误'
    });
    return;
  }

  const characters = Array.from(reply.content);
  for (let index = 0; index < characters.length; index += 2) {
    emit('token', { text: characters.slice(index, index + 2).join('') }, handlers);
    await wait(60, signal);
  }

  emit(
    'done',
    {
      model: 'mock-stream-model',
      modelId: 'mock-model',
      tokenUsage: JSON.stringify({
        promptTokens: 12,
        completionTokens: Math.ceil(characters.length / 2),
        totalTokens: 12 + Math.ceil(characters.length / 2),
        reasoningTokens: 0
      }),
      durationMs: 1200,
      ttftMs: 120,
      promptTokens: 12,
      completionTokens: Math.ceil(characters.length / 2),
      totalTokens: 12 + Math.ceil(characters.length / 2),
      reasoningTokens: 0,
      llmCallCount: 1,
      toolCallCount: reply.withTool ? 1 : 0,
      referenceCount: reply.withTool ? 1 : 0,
      finishReason: 'stop',
      degraded: false,
      truncated: false,
      emptyBody: false
    },
    handlers
  );
}

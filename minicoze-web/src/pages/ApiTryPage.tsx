// minicoze-web/src/pages/ApiTryPage.tsx
// API 试用页：用 API Key 走核心 D 的对外接口（/v1/agents/**），验证封装完整性。
//
// 为什么不做成「对话页直接切换」：
//   API Key 明文只在创建时返回一次（架构文档 §L278），普通登录用户手里没有 Key，
//   强行切换会让对话页对所有 JWT 用户失效。本页让使用者显式填入 Key，
//   既满足「通过 API 层调用」的验收目的，又不破坏现有对话链路。
//
// 需要验证的 7 类帧：start / token / tool_call / tool_result / reference / done / error
import { useCallback, useEffect, useState } from 'react';
import {
  Alert,
  Button,
  Card,
  Collapse,
  Empty,
  Input,
  Select,
  Space,
  Table,
  Tabs,
  Tag,
  Typography,
  theme
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  MAX_CONTENT_CHARS,
  MAX_MESSAGES,
  agentStreamUrl,
  runAgent,
  type AgentMessage,
  type AgentReference,
  type AgentToolCall,
  type AgentUsage
} from '../api/agent';
import { getPublishedAgents, type AgentItem } from '../api/agents';
import { postAgentSSE, type AgentErrorDetail, type AgentSseFrame } from '../utils/agentSse';
import ApiDebugPanel from './ApiDebugPanel';

const KEY_STORAGE = 'minicoze.try.apiKey';

interface ChatTurn {
  role: 'user' | 'assistant';
  content: string;
}

export default function ApiTryPage() {
  const { token } = theme.useToken();

  const [apiKey, setApiKey] = useState<string>(
    () => sessionStorage.getItem(KEY_STORAGE) ?? ''
  );
  const [agentId, setAgentId] = useState('');
  /** 可选的已发布智能体 */
  const [agents, setAgents] = useState<AgentItem[]>([]);
  const [systemPrompt, setSystemPrompt] = useState('');
  const [input, setInput] = useState('你好');
  const [history, setHistory] = useState<ChatTurn[]>([]);

  const [answer, setAnswer] = useState('');
  const [running, setRunning] = useState(false);
  const [traceId, setTraceId] = useState('');
  const [requestId, setRequestId] = useState('');
  const [usage, setUsage] = useState<AgentUsage | null>(null);
  const [references, setReferences] = useState<AgentReference[]>([]);
  const [toolCalls, setToolCalls] = useState<AgentToolCall[]>([]);
  const [frames, setFrames] = useState<string[]>([]);
  const [error, setError] = useState<AgentErrorDetail | null>(null);

  const saveKey = (value: string): void => {
    setApiKey(value);
    sessionStorage.setItem(KEY_STORAGE, value);
  };

  /** 载入已发布智能体，供下拉选择 */
  const loadAgents = useCallback(async () => {
    try {
      const data = await getPublishedAgents();
      const items = data?.items ?? [];
      setAgents(items);
      // 默认选中第一个，省得每次手填
      if (items.length > 0) {
        setAgentId((prev) => (prev ? prev : items[0].id));
      }
    } catch {
      // 统一拦截器已提示，下拉保持空列表
    }
  }, []);

  useEffect(() => {
    void loadAgents();
  }, [loadAgents]);

  const resetResult = (): void => {
    setAnswer('');
    setTraceId('');
    setRequestId('');
    setUsage(null);
    setReferences([]);
    setToolCalls([]);
    setFrames([]);
    setError(null);
  };

  /** 组装 messages：system 在前，历史在后，最后一条是本次输入 */
  const buildMessages = (question: string): AgentMessage[] => {
    const list: AgentMessage[] = [];
    if (systemPrompt.trim()) {
      list.push({ role: 'system', content: systemPrompt.trim() });
    }
    for (const turn of history) {
      list.push({ role: turn.role, content: turn.content });
    }
    list.push({ role: 'user', content: question });
    return list;
  };

  /** 客户端先拦一次，避免明知会 40000 还发一次请求 */
  const precheck = (messages: AgentMessage[]): string | null => {
    if (messages.length > MAX_MESSAGES) {
      return `messages 共 ${messages.length} 条，超过上限 ${MAX_MESSAGES} 条（含 system）`;
    }
    const chars = messages.reduce((sum, m) => sum + m.content.length, 0);
    if (chars > MAX_CONTENT_CHARS) {
      return `content 共 ${chars} 字符，超过上限 ${MAX_CONTENT_CHARS}`;
    }
    return null;
  };

  const upsertToolCall = (patch: Partial<AgentToolCall> & { toolCallId: string }): void => {
    setToolCalls((prev) => {
      const index = prev.findIndex((item) => item.toolCallId === patch.toolCallId);
      if (index === -1) {
        return [
          ...prev,
          { toolName: null, status: null, resultPreview: null, durationMs: null, ...patch }
        ];
      }
      const next = [...prev];
      next[index] = { ...next[index], ...patch };
      return next;
    });
  };

  const handleFrame = (frame: AgentSseFrame): void => {
    const { event, data } = frame;
    setFrames((prev) => [...prev, `${event}  ${JSON.stringify(data)}`]);

    switch (event) {
      case 'start':
        setTraceId(String(data.traceId ?? ''));
        break;
      case 'token':
        // delta 是增量，必须自己累加；这不是整段文本
        setAnswer((prev) => prev + String(data.delta ?? ''));
        break;
      case 'reference':
        setReferences((prev) => [
          ...prev,
          {
            index: Number(data.index ?? prev.length),
            docName: (data.docName as string | null) ?? null,
            chunkId: (data.chunkId as string | null) ?? null,
            score: Number(data.score ?? 0),
            snippet: (data.snippet as string | null) ?? null
          }
        ]);
        break;
      case 'tool_call':
        upsertToolCall({
          toolCallId: String(data.toolCallId ?? ''),
          toolName: (data.toolName as string | null) ?? null
        });
        break;
      case 'tool_result':
        upsertToolCall({
          toolCallId: String(data.toolCallId ?? ''),
          status: (data.status as string | null) ?? null,
          resultPreview: (data.resultPreview as string | null) ?? null,
          durationMs: Number(data.durationMs ?? 0)
        });
        break;
      case 'done':
        setUsage({
          promptTokens: Number(data.promptTokens ?? 0),
          completionTokens: Number(data.completionTokens ?? 0),
          totalTokens: Number(data.totalTokens ?? 0),
          ttftMs: Number(data.ttftMs ?? 0),
          durationMs: Number(data.durationMs ?? 0)
        });
        break;
      case 'error':
        setError({
          httpStatus: 200,
          code: Number(data.code ?? -1),
          message: String(data.message ?? '流内返回 error 帧'),
          traceId: (data.traceId as string | undefined) ?? undefined
        });
        break;
      default:
        break;
    }
  };

  const sendStream = async (): Promise<void> => {
    if (!apiKey.trim()) {
      setError({ httpStatus: 0, message: '请先填写 API Key（sk- 开头）' });
      return;
    }
    const question = input.trim();
    if (!question) return;

    const messages = buildMessages(question);
    const bad = precheck(messages);
    if (bad) {
      setError({ httpStatus: 0, message: bad });
      return;
    }

    resetResult();
    setRunning(true);
    let collected = '';

    await postAgentSSE(agentStreamUrl(agentId.trim()), { messages }, apiKey.trim(), {
      onFrame: (frame) => {
        if (frame.event === 'token') {
          collected += String(frame.data.delta ?? '');
        }
        handleFrame(frame);
      },
      onDone: () => {
        setHistory((prev) => [
          ...prev,
          { role: 'user', content: question },
          { role: 'assistant', content: collected }
        ]);
      },
      onError: (detail) => setError(detail)
    });

    setRunning(false);
  };

  const sendSync = async (): Promise<void> => {
    if (!apiKey.trim()) {
      setError({ httpStatus: 0, message: '请先填写 API Key（sk- 开头）' });
      return;
    }
    const question = input.trim();
    if (!question) return;

    const messages = buildMessages(question);
    const bad = precheck(messages);
    if (bad) {
      setError({ httpStatus: 0, message: bad });
      return;
    }

    resetResult();
    setRunning(true);
    try {
      const data = await runAgent(agentId.trim(), messages, apiKey.trim());
      setAnswer(data.content);
      setRequestId(data.requestId);
      setReferences(data.references ?? []);
      setToolCalls(data.toolCalls ?? []);
      setUsage(data.usage);
      setHistory((prev) => [
        ...prev,
        { role: 'user', content: question },
        { role: 'assistant', content: data.content }
      ]);
    } catch (err) {
      setError({
        httpStatus: 0,
        message: err instanceof Error ? err.message : String(err)
      });
    } finally {
      setRunning(false);
    }
  };

  const referenceColumns: ColumnsType<AgentReference> = [
    { title: '#', dataIndex: 'index', width: 56 },
    { title: '文档', dataIndex: 'docName', ellipsis: true },
    { title: 'chunkId', dataIndex: 'chunkId', ellipsis: true },
    { title: 'score', dataIndex: 'score', width: 88 }
  ];

  const toolColumns: ColumnsType<AgentToolCall> = [
    { title: '工具', dataIndex: 'toolName', ellipsis: true },
    { title: '状态', dataIndex: 'status', width: 110 },
    { title: '耗时(ms)', dataIndex: 'durationMs', width: 100 },
    { title: '结果预览', dataIndex: 'resultPreview', ellipsis: true }
  ];

  const agentPanel = (
    <Space direction="vertical" size={token.marginMD} style={{ width: '100%' }}>
      <Typography.Title level={4} style={{ margin: 0 }}>
        API 试用（通过核心 D 对外接口调用）
      </Typography.Title>
      <Typography.Text type="secondary">
        POST /api/v1/agents/{'{agentId}'}/stream，鉴权走 Authorization: Bearer sk-xxx。
        Key 明文只在创建时返回一次，请从「API Key」页新建后立即粘贴到这里。
      </Typography.Text>
      {agents.length === 0 && (
        <Alert
          type="info"
          showIcon
          message="还没有已发布的智能体可选"
          description="先到「Agent 搭建」把智能体发布出来，这里才能选；也可以切到「原始 HTTP 请求」页签手填地址测试。"
        />
      )}

      <Card size="small" title="连接配置">
        <Space direction="vertical" size={token.marginSM} style={{ width: '100%' }}>
          <Input.Password
            placeholder="API Key（sk- 开头，仅保存在本标签页 sessionStorage）"
            value={apiKey}
            onChange={(e) => saveKey(e.target.value)}
            autoComplete="off"
          />
          <Space wrap>
            <Select
              showSearch
              style={{ width: 280 }}
              placeholder="选择已发布的智能体"
              value={agentId || undefined}
              onChange={setAgentId}
              optionFilterProp="label"
              notFoundContent="没有已发布的智能体"
              options={agents.map((a) => ({
                label: `${a.name}（${a.id}）`,
                value: a.id
              }))}
            />
            <Input
              addonBefore="system"
              style={{ width: 420 }}
              placeholder="可选，会与 Agent 配置的 systemPrompt 拼接"
              value={systemPrompt}
              onChange={(e) => setSystemPrompt(e.target.value)}
            />
          </Space>
        </Space>
      </Card>

      <Card size="small" title="提问">
        <Space direction="vertical" size={token.marginSM} style={{ width: '100%' }}>
          <Input.TextArea
            rows={3}
            value={input}
            onChange={(e) => setInput(e.target.value)}
            placeholder="输入问题，Ctrl+Enter 直接发送"
            onKeyDown={(e) => {
              if (e.ctrlKey && e.key === 'Enter' && !running) void sendStream();
            }}
          />
          <Space wrap>
            <Button type="primary" loading={running} onClick={() => void sendStream()}>
              流式调用 /stream
            </Button>
            <Button loading={running} onClick={() => void sendSync()}>
              同步调用 /run
            </Button>
            <Button
              onClick={() => {
                setHistory([]);
                resetResult();
              }}
            >
              清空对话
            </Button>
            <Typography.Text type="secondary">
              历史 {history.length} 条 / 上限 {MAX_MESSAGES}
            </Typography.Text>
          </Space>
        </Space>
      </Card>

      {error && (
        <Alert
          type="error"
          showIcon
          message={`调用失败${error.code !== undefined ? `（code=${error.code}）` : ''}`}
          description={
            <Space direction="vertical" size={2}>
              <span>{error.message}</span>
              <Typography.Text type="secondary" style={{ fontSize: token.fontSizeSM }}>
                httpStatus={error.httpStatus}
                {error.traceId ? ` traceId=${error.traceId}` : ''}
              </Typography.Text>
            </Space>
          }
        />
      )}

      <Card size="small" title="回答">
        {answer ? (
          <Typography.Paragraph style={{ whiteSpace: 'pre-wrap', marginBottom: 0 }}>
            {answer}
          </Typography.Paragraph>
        ) : (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有内容" />
        )}
      </Card>

      <Card size="small" title="链路信息">
        <Space direction="vertical" size={4} style={{ width: '100%' }}>
          <Space wrap>
            <Tag color="blue">traceId {traceId || '-'}</Tag>
            {/* requestId 只有 /run 返回，流式接口没有这个字段，空时不占位避免误解 */}
            {requestId && <Tag color="geekblue">requestId {requestId}</Tag>}
            {usage && <Tag color="green">totalTokens {usage.totalTokens}</Tag>}
            {usage && <Tag>ttft {usage.ttftMs}ms</Tag>}
            {usage && <Tag>耗时 {usage.durationMs}ms</Tag>}
          </Space>
          <Typography.Text type="secondary" style={{ fontSize: token.fontSizeSM }}>
            references {references.length} 条 · toolCalls {toolCalls.length} 条 ·
            帧 {frames.length} 个
          </Typography.Text>
        </Space>
      </Card>

      {references.length > 0 && (
        <Card size="small" title="知识库引用（reference 帧）">
          <Table
            size="small"
            rowKey={(row) => `${row.index}-${row.chunkId ?? ''}`}
            columns={referenceColumns}
            dataSource={references}
            pagination={false}
          />
        </Card>
      )}

      {toolCalls.length > 0 && (
        <Card size="small" title="工具调用（tool_call / tool_result 帧）">
          <Table
            size="small"
            rowKey="toolCallId"
            columns={toolColumns}
            dataSource={toolCalls}
            pagination={false}
          />
        </Card>
      )}

      <Collapse
        size="small"
        items={[
          {
            key: 'frames',
            label: `原始帧（${frames.length}）`,
            children:
              frames.length === 0 ? (
                <Typography.Text type="secondary">暂无</Typography.Text>
              ) : (
                <pre style={{ margin: 0, maxHeight: 320, overflow: 'auto' }}>
                  {frames.join('\n')}
                </pre>
              )
          }
        ]}
      />
    </Space>
  );

  return (
    <Tabs
      defaultActiveKey="agent"
      items={[
        { key: 'agent', label: '智能体调用', children: agentPanel },
        { key: 'http', label: '原始 HTTP 请求', children: <ApiDebugPanel /> }
      ]}
    />
  );
}

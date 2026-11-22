// minicoze-web/src/pages/ApiDebugPanel.tsx
// 原始 HTTP 请求调试面板：方法、路径、请求头、请求体、响应全部可手填。
//
// 为什么要有它：文档页原来引导到 Knife4j，那是对内的 Swagger 页面，
// 路径与参数都写死在框架里。平台内自己一个调试器，调用方想试什么就填什么，
// 响应头（Retry-After 这些）也能看到。
//
// 与「智能体调用」页签的分工：那边填 Key 加提问，验智能体的行为；
// 这边是裸 HTTP，验协议本身：状态码、错误体、限流头。
import { useMemo, useState } from 'react';
import {
  Alert,
  Button,
  Collapse,
  Input,
  Segmented,
  Select,
  Space,
  Table,
  Tag,
  Typography
} from 'antd';
import { CopyOutlined, DeleteOutlined, PlusOutlined, SendOutlined } from '@ant-design/icons';
import {
  generateSnippets,
  sendDebugRequest,
  type DebugHeader,
  type DebugResult
} from '../utils/apiDebug';

const { Text, Paragraph } = Typography;

/** 与 ApiTryPage 共用同一个 sessionStorage 键，两页之间不用重贴 Key */
const KEY_STORAGE = 'minicoze.try.apiKey';

const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'];

/** 快捷模板：一键填好一个能跑通的请求 */
const TEMPLATES = [
  {
    label: '同步 /run',
    method: 'POST',
    url: '/api/v1/agents/run',
    accept: 'application/json',
    body: JSON.stringify(
      { messages: [{ role: 'user', content: '你们的退货政策是什么' }] },
      null,
      2
    )
  },
  {
    label: '流式 /stream',
    method: 'POST',
    url: '/api/v1/agents/stream',
    accept: 'text/event-stream',
    body: JSON.stringify(
      { messages: [{ role: 'user', content: '你们的退货政策是什么' }] },
      null,
      2
    )
  }
] as const;

function statusColor(status: number): string {
  if (status === 0) return 'error';
  if (status >= 500) return 'error';
  if (status >= 400) return 'warning';
  if (status >= 200 && status < 300) return 'success';
  return 'default';
}

export default function ApiDebugPanel() {
  const [method, setMethod] = useState('POST');
  const [url, setUrl] = useState('/api/v1/agents/run');
  // 请求头初始就带上已保存的 Key：刷新页面后不用重贴一遍
  const [headers, setHeaders] = useState<DebugHeader[]>(() => {
    const saved = (sessionStorage.getItem(KEY_STORAGE) ?? '').trim();
    return [
      { key: 'Authorization', value: `Bearer ${saved}`, enabled: true },
      { key: 'Content-Type', value: 'application/json', enabled: true },
      { key: 'Accept', value: 'application/json', enabled: true }
    ];
  });
  const [body, setBody] = useState<string>(TEMPLATES[0].body);
  const [result, setResult] = useState<DebugResult | null>(null);
  const [sending, setSending] = useState(false);

  /** 与「智能体调用」页签共用同一份 Key */
  const [apiKey, setApiKey] = useState<string>(
    () => sessionStorage.getItem(KEY_STORAGE) ?? ''
  );

  const saveKey = (value: string): void => {
    setApiKey(value);
    sessionStorage.setItem(KEY_STORAGE, value);
    // 同步 Authorization 头：填了 Key 就该直接能跑。
    // 之前只在「套用模板」时写 Authorization，用户自己敲完 Key 直接发送，
    // 请求头里还是 "Bearer "，返回 401 却看不出是哪错了。
    setHeaders((prev) =>
      prev.map((h) =>
        h.key.trim().toLowerCase() === 'authorization'
          ? { ...h, value: `Bearer ${value.trim()}` }
          : h
      )
    );
  };

  /** 套用模板：把 Key 一起填进 Authorization，省得手工改 */
  const applyTemplate = (t: (typeof TEMPLATES)[number]): void => {
    setMethod(t.method);
    setUrl(t.url);
    setHeaders([
      { key: 'Authorization', value: `Bearer ${apiKey.trim()}`, enabled: true },
      { key: 'Content-Type', value: 'application/json', enabled: true },
      { key: 'Accept', value: t.accept, enabled: true }
    ]);
    setBody(t.body);
  };

  const updateHeader = (index: number, patch: Partial<DebugHeader>): void => {
    setHeaders((prev) =>
      prev.map((h, i) => (i === index ? { ...h, ...patch } : h))
    );
  };

  const removeHeader = (index: number): void => {
    setHeaders((prev) => prev.filter((_, i) => i !== index));
  };

  const send = async (): Promise<void> => {
    setSending(true);
    setResult(null);
    try {
      const res = await sendDebugRequest({ method, url, headers, body });
      setResult(res);
    } finally {
      setSending(false);
    }
  };

  /** 按当前参数生成四种语言代码 */
  const snippets = useMemo(
    () => generateSnippets({ method, url, headers, body }),
    [method, url, headers, body]
  );

  const [codeLang, setCodeLang] = useState<string>('curl');
  const currentSnippet = snippets.find((s) => s.lang === codeLang) ?? snippets[0];

  const copyCode = async (): Promise<void> => {
    try {
      await navigator.clipboard.writeText(currentSnippet.code);
    } catch {
      // 剪贴板不可用时静默失败
    }
  };

  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <Space wrap>
        <Text type="secondary">模板：</Text>
        {TEMPLATES.map((t) => (
          <Button key={t.label} size="small" onClick={() => applyTemplate(t)}>
            {t.label}
          </Button>
        ))}
      </Space>

      <Space.Compact style={{ width: '100%' }}>
        <Select
          value={method}
          onChange={setMethod}
          style={{ width: 110 }}
          options={METHODS.map((m) => ({ label: m, value: m }))}
        />
        <Input
          value={url}
          onChange={(e) => setUrl(e.target.value)}
          placeholder="/api/v1/agents/run"
          style={{ flex: 1 }}
        />
        <Button
          type="primary"
          icon={<SendOutlined />}
          loading={sending}
          onClick={() => void send()}
        >
          发送
        </Button>
      </Space.Compact>

      <Input.Password
        placeholder="API Key（sk- 开头，只存在本标签页 sessionStorage）"
        value={apiKey}
        onChange={(e) => saveKey(e.target.value)}
        autoComplete="off"
      />

      <div>
        <Text strong>请求头</Text>
        <div style={{ marginTop: 6 }}>
          {headers.map((h, index) => (
            <Space key={index} size={4} style={{ display: 'flex', marginBottom: 4 }}>
              <Input
                value={h.key}
                onChange={(e) => updateHeader(index, { key: e.target.value })}
                placeholder="Header"
                style={{ width: 200 }}
              />
              <Input
                value={h.value}
                onChange={(e) => updateHeader(index, { value: e.target.value })}
                placeholder="Value"
                style={{ width: 320 }}
              />
              <Button
                size="small"
                type={h.enabled ? 'primary' : 'default'}
                onClick={() => updateHeader(index, { enabled: !h.enabled })}
              >
                {h.enabled ? '启用' : '停用'}
              </Button>
              <Button
                size="small"
                danger
                icon={<DeleteOutlined />}
                onClick={() => removeHeader(index)}
              />
            </Space>
          ))}
          <Button
            size="small"
            icon={<PlusOutlined />}
            onClick={() =>
              setHeaders((prev) => [...prev, { key: '', value: '', enabled: true }])
            }
          >
            加一行
          </Button>
        </div>
      </div>

      <Input.TextArea
        rows={7}
        value={body}
        onChange={(e) => setBody(e.target.value)}
        placeholder="请求体（JSON）"
        style={{ fontFamily: 'monospace' }}
      />

      {/* 一键生成调用代码 */}
      <div>
        <Space style={{ width: '100%', justifyContent: 'space-between', marginBottom: 6 }}>
          <Text strong>生成调用代码</Text>
          <Button size="small" icon={<CopyOutlined />} onClick={() => void copyCode()}>
            复制当前语言
          </Button>
        </Space>
        <Segmented
          size="small"
          value={codeLang}
          onChange={(v) => setCodeLang(String(v))}
          options={snippets.map((s) => s.lang)}
          style={{ marginBottom: 6 }}
        />
        <pre
          style={{
            margin: 0,
            padding: 12,
            maxHeight: 320,
            overflow: 'auto',
            background: 'rgba(127,127,127,0.08)',
            borderRadius: 6,
            fontSize: 12,
            lineHeight: 1.6,
            fontFamily:
              "ui-monospace, SFMono-Regular, Menlo, Consolas, 'Liberation Mono', monospace",
            whiteSpace: 'pre'
          }}
        >
          {currentSnippet.code}
        </pre>
        <Paragraph type="secondary" style={{ fontSize: 12, marginTop: 4 }}>
          相对路径会补成本机后端地址（http://localhost:8080），生成后按你的服务地址替换。
        </Paragraph>
      </div>

      {result && (
        <div>
          <Space wrap style={{ marginBottom: 8 }}>
            <Tag color={statusColor(result.status)}>
              {result.status} {result.statusText}
            </Tag>
            <Tag>耗时 {result.durationMs} ms</Tag>
            {result.frames.length > 0 && <Tag color="blue">{result.frames.length} 帧</Tag>}
          </Space>

          {result.error && (
            <Alert type="error" showIcon message="请求失败" description={result.error} />
          )}

          {Object.keys(result.headers).length > 0 && (
            <Collapse
              size="small"
              style={{ marginBottom: 8 }}
              items={[
                {
                  key: 'headers',
                  label: '响应头',
                  children: (
                    <Table
                      size="small"
                      pagination={false}
                      rowKey={(row) => row.key}
                      columns={[
                        { title: '名称', dataIndex: 'key', width: 220 },
                        { title: '值', dataIndex: 'value' }
                      ]}
                      dataSource={Object.entries(result.headers).map(([key, value]) => ({
                        key,
                        value
                      }))}
                    />
                  )
                }
              ]}
            />
          )}

          {result.frames.length > 0 ? (
            <Table
              size="small"
              pagination={false}
              rowKey={(row) => `${row.event}-${row.data}`}
              columns={[
                { title: 'event', dataIndex: 'event', width: 140 },
                { title: 'data', dataIndex: 'data' }
              ]}
              dataSource={result.frames}
            />
          ) : (
            <pre
              style={{
                margin: 0,
                padding: 12,
                maxHeight: 420,
                overflow: 'auto',
                background: 'rgba(127,127,127,0.08)',
                borderRadius: 6,
                fontSize: 12
              }}
            >
              {result.json !== undefined
                ? JSON.stringify(result.json, null, 2)
                : result.body || '(空响应体)'}
            </pre>
          )}
        </div>
      )}

      <Paragraph type="secondary" style={{ marginBottom: 0, fontSize: 12 }}>
        路径用相对地址（如 /api/v1/agents/run），开发环境由前端代理转到后端；
        生产环境把前缀换成你的服务域名即可。
      </Paragraph>
    </Space>
  );
}



// minicoze-web/src/pages/ApiDocPage.tsx
// 开放平台 API 文档：对外调用方看的文档站。
//
// 版式对标 DeepSeek 的 API 文档站：顶部横幅 + 左侧二级导航 + 正文 + 右侧本页目录，
// 右上角带搜索、复制 Markdown、语言切换。
//
// 为什么不再引 Knife4j：Knife4j 是给内部开发自测的 Swagger 页，
// 路径参数都写死在框架里，外部调用方看不懂也不需要。文档归文档，调试归调试
// （调试在「API 试用」页，平台内的原生 HTTP 调试器）。
//
// 遵循《MiniCoze UI 设计规范》：颜色、圆角、间距一律取 theme token，不写死。
import { useEffect, useMemo, useState } from 'react';
import { Alert, Button, Input, Space, Table, Tag, Typography, theme } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  ApiOutlined,
  CodeOutlined,
  CopyOutlined,
  RocketOutlined,
  SearchOutlined,
  ThunderboltOutlined,
  WarningOutlined
} from '@ant-design/icons';

const { Title, Paragraph, Text } = Typography;

const BASE_URL = 'http://localhost:8080/api';

/**
 * 三语言 SDK 的版本与分发状态。
 *
 * 这里的版本号必须与三处源文件一致：Java 的 pom.xml、Python 的 __version__、
 * Node 的 package.json。改 SDK 版本时这里要跟着改，否则文档说的是旧版本。
 */
interface SdkVersionRow {
  pkg: string;
  version: string;
  status: string;
  statusEn: string;
}

const SDK_VERSIONS: SdkVersionRow[] = [
  {
    pkg: 'com.minicoze:minicoze-sdk-java',
    version: '0.2.0-SNAPSHOT',
    status: '仓库内，需 mvn install',
    statusEn: 'In repo, needs mvn install'
  },
  {
    pkg: 'minicoze-sdk-python',
    version: '0.2.0',
    status: '仓库内，pip install -e',
    statusEn: 'In repo, pip install -e'
  },
  {
    pkg: 'minicoze-sdk-node',
    version: '0.2.0',
    status: '仓库内，npm install 本地路径',
    statusEn: 'In repo, npm install local path'
  }
];

function sdkVersionColumns(lang: 'zh' | 'en'): ColumnsType<SdkVersionRow> {
  return [
    { title: lang === 'zh' ? '包名' : 'Package', dataIndex: 'pkg' },
    { title: lang === 'zh' ? '版本' : 'Version', dataIndex: 'version', width: 160 },
    {
      title: lang === 'zh' ? '分发方式' : 'Distribution',
      dataIndex: lang === 'zh' ? 'status' : 'statusEn',
      width: 220
    }
  ];
}

/** 文档里出现的全部小节，按阅读顺序 */
interface DocSection {
  id: string;
  title: string;
  titleEn: string;
  /** 左侧导航里归属的一级分组 */
  group: string;
  groupEn: string;
}

const SECTIONS: DocSection[] = [
  { id: 'quickstart', title: '首次调用 API', titleEn: 'First API call', group: '快速开始', groupEn: 'Quickstart' },
  { id: 'clients', title: '接入方式', titleEn: 'Client libraries', group: '快速开始', groupEn: 'Quickstart' },
  { id: 'sdk-quickstart', title: 'SDK 快速上手', titleEn: 'SDK quickstart', group: '快速开始', groupEn: 'Quickstart' },
  { id: 'sdk-version', title: '版本与变更', titleEn: 'Versions', group: '快速开始', groupEn: 'Quickstart' },
  { id: 'auth', title: '鉴权', titleEn: 'Authentication', group: 'API 指南', groupEn: 'API guide' },
  { id: 'base', title: '基础信息', titleEn: 'Base URL', group: 'API 指南', groupEn: 'API guide' },
  { id: 'agent-tools', title: '接入 Agent 工具', titleEn: 'Agent tools', group: 'API 指南', groupEn: 'API guide' },
  { id: 'run', title: '同步调用', titleEn: 'Create a run', group: 'API 文档', groupEn: 'API reference' },
  { id: 'stream', title: '流式调用', titleEn: 'Stream a run', group: 'API 文档', groupEn: 'API reference' },
  { id: 'sse', title: 'SSE 事件', titleEn: 'SSE events', group: 'API 文档', groupEn: 'API reference' },
  { id: 'errors', title: '错误码', titleEn: 'Error codes', group: '错误码', groupEn: 'Errors' },
  { id: 'ratelimit', title: '限速规则', titleEn: 'Rate limits', group: '限速规则', groupEn: 'Rate limits' },
  { id: 'usage', title: '用量统计', titleEn: 'Usage', group: '用量统计', groupEn: 'Usage' },
  { id: 'pricing', title: '模型价格', titleEn: 'Pricing', group: '模型价格', groupEn: 'Pricing' }
];

/** 代码块：等宽字体 + 一键复制 */
function CodeBlock({ code, caption, lang = 'zh' }: { code: string; caption?: string; lang?: 'zh' | 'en' }) {
  const { token } = theme.useToken();
  const [copied, setCopied] = useState(false);

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(code);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      // 非 https 或浏览器禁用剪贴板时静默失败，不打断阅读
    }
  };

  return (
    <div style={{ position: 'relative', margin: `${token.marginXS}px 0 ${token.marginMD}px` }}>
      {caption && (
        <div style={{ marginBottom: 4 }}>
          <Text type="secondary" style={{ fontSize: token.fontSizeSM }}>
            {caption}
          </Text>
        </div>
      )}
      <pre
        style={{
          margin: 0,
          padding: token.padding,
          paddingRight: 72,
          background: token.colorFillQuaternary,
          border: `1px solid ${token.colorBorderSecondary}`,
          borderRadius: token.borderRadiusLG,
          fontFamily:
            "ui-monospace, SFMono-Regular, Menlo, Consolas, 'Liberation Mono', monospace",
          fontSize: token.fontSizeSM,
          lineHeight: 1.7,
          overflowX: 'auto',
          whiteSpace: 'pre'
        }}
      >
        {code}
      </pre>
      <Button
        size="small"
        type="text"
        onClick={copy}
        style={{ position: 'absolute', top: caption ? 28 : 8, right: 8 }}
      >
        {lang === 'en' ? (copied ? 'Copied' : 'Copy') : (copied ? '已复制' : '复制')}
      </Button>
    </div>
  );
}

/** 多语言示例：顶部 tab 切换 curl / Python / Node.js / Java */
function MultiCodeBlock({ items, lang = 'zh' }: { items: { lang: string; code: string }[]; lang?: 'zh' | 'en' }) {
  const { token } = theme.useToken();
  const [active, setActive] = useState(items[0]?.lang ?? '');
  const current = items.find((i) => i.lang === active) ?? items[0];

  return (
    <div style={{ margin: `${token.marginXS}px 0 ${token.marginMD}px` }}>
      <Space size={0} style={{ marginBottom: 6 }}>
        {items.map((item) => (
          <Button
            key={item.lang}
            size="small"
            type={item.lang === active ? 'primary' : 'text'}
            onClick={() => setActive(item.lang)}
            style={{ borderRadius: 0 }}
          >
            {item.lang}
          </Button>
        ))}
      </Space>
      {current && <CodeBlock code={current.code} lang={lang} />}
    </div>
  );
}

/**
 * 参数表。
 *
 * 每个字段都带中英两份：文档站顶部有语言切换，只翻标题和段落、
 * 表格里仍是中文，切过去等于没切。requiredEn 省略时回退到 required
 * （错误码表那一列装的是「HTTP 400」这类值，两种语言本来就一样）。
 */
interface ParamRow {
  /** 参数名或字段名；少数几行是中文短语（如「路径前缀」），那种要补 nameEn */
  name: string;
  nameEn?: string;
  /** 有的表这一列是数据类型，有的装的是中文短语（如「首帧」「参数校验失败」） */
  type: string;
  typeEn?: string;
  required: string;
  requiredEn?: string;
  desc: string;
  descEn: string;
}

/** 供 ParamTable 渲染的行：已按语言挑好文案 */
type ParamRowView = {
  key: string;
  nameText: string;
  typeText: string;
  requiredText: string;
  descText: string;
};

function ParamTable({ rows, lang }: { rows: ParamRow[]; lang: 'zh' | 'en' }) {
  const { token } = theme.useToken();
  const isEn = lang === 'en';

  const data: ParamRowView[] = rows.map((r) => ({
    key: r.name,
    nameText: isEn ? (r.nameEn ?? r.name) : r.name,
    typeText: isEn ? (r.typeEn ?? r.type) : r.type,
    requiredText: isEn ? (r.requiredEn ?? r.required) : r.required,
    descText: isEn ? r.descEn : r.desc
  }));

  const columns: ColumnsType<ParamRowView> = [
    { title: isEn ? 'Parameter' : '参数', dataIndex: 'nameText', width: 170 },
    { title: isEn ? 'Type' : '类型', dataIndex: 'typeText', width: 120 },
    { title: isEn ? 'Required' : '必填', dataIndex: 'requiredText', width: 90 },
    { title: isEn ? 'Description' : '说明', dataIndex: 'descText' }
  ];

  return (
    <Table<ParamRowView>
      columns={columns}
      dataSource={data}
      rowKey={(r) => r.key}
      pagination={false}
      size="small"
      bordered
      style={{ marginBottom: token.marginMD }}
    />
  );
}

/** 接口标题行：方法 + 路径 */
function Endpoint({ method, path, note }: { method: string; path: string; note?: string }) {
  const { token } = theme.useToken();
  const color =
    method === 'GET' ? token.colorInfo : method === 'DELETE' ? token.colorError : token.colorSuccess;
  return (
    <Space size={8} wrap style={{ marginBottom: token.marginXS }}>
      <Tag color={color} style={{ fontFamily: 'monospace', fontWeight: 600 }}>
        {method}
      </Tag>
      <Text code style={{ fontSize: token.fontSize }}>
        {path}
      </Text>
      {note && (
        <Tag color="warning" style={{ fontWeight: 400 }}>
          {note}
        </Tag>
      )}
    </Space>
  );
}

/** 章节容器：带锚点、标题、正文 */
function Section({
  id,
  title,
  icon,
  children
}: {
  id: string;
  title: string;
  icon: React.ReactNode;
  children: React.ReactNode;
}) {
  const { token } = theme.useToken();
  return (
    <section id={id} style={{ scrollMarginTop: 88, marginBottom: token.marginXL }}>
      <Space align="center" size={8} style={{ marginBottom: token.marginSM }}>
        <span style={{ color: token.colorPrimary, fontSize: token.fontSizeHeading5 }}>{icon}</span>
        <Title level={4} style={{ margin: 0 }}>
          {title}
        </Title>
      </Space>
      {children}
    </section>
  );
}

/**
 * 「复制 Markdown」按钮复制的内容。
 *
 * 与页面上的 React 渲染是两份独立文本：前者是给编辑器与 LLM 用的纯文本，
 * 后者是给人看的排版版本。改动接口时两处都要同步。
 */
const DOC_MARKDOWN = `# 开放 API 文档

通过 HTTP 或 SDK 调用已发布的智能体，支持同步返回与流式输出。

## 首次调用 API

1. 在「API Key」页创建 Key，绑定一个已发布的智能体，复制明文（只显示一次）。
2. 发第一个请求：

\`\`\`bash
curl -X POST 'http://localhost:8080/api/v1/agents/run' \\
  -H "Authorization: Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx" \\
  -H "Content-Type: application/json" \\
  -d '{"messages":[{"role":"user","content":"你们的退货政策是什么"}]}'
\`\`\`

返回 \`{code, message, data, traceId}\`，code 为 0 表示成功。
data 里含 content、references、toolCalls、usage。

## 鉴权

\`\`\`
Authorization: Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx
\`\`\`

sk- 加 32 位字符，Bearer 后有一个空格。明文只在创建或轮换时返回一次。

## 同步调用

POST /v1/agents/run —— 智能体由 Key 的绑定关系决定，地址不带 agentId。

请求参数：
- messages: array，必填，最多 50 条（含 system），总字符不超过 32000
- messages[].role: string，必填，user / assistant / system
- messages[].content: string，必填，消息正文
- maxTokens: integer，选填
- temperature: number，选填

老地址 POST /v1/agents/{agentId}/run 仍然可用。

## 流式调用

POST /v1/agents/stream —— SSE 逐帧推送，请求体与同步调用一致。

帧类型：start / token / tool_call / tool_result / reference / done / error。
收到 done 才算成功；上游超时是静默断连，不会有 error 帧。

## 错误码

- 40000 参数校验失败（HTTP 400）
- 40100 缺少或格式错误（HTTP 401）
- 40101 Key 无效或已撤销（HTTP 401）
- 40400 资源不存在或无权访问（HTTP 404）
- 42900 超出限流（HTTP 429，附 Retry-After）
- 50201 Agent 服务不可用（HTTP 502）
- 50401 Agent 服务超时（HTTP 504）
- 50000 服务内部错误（HTTP 500）

## 限速规则

- qps_limit：每秒请求上限，默认 10。超限 Retry-After 为 1
- daily_limit：每日调用量上限，默认 1000。超限 Retry-After 是距次日零点的秒数

## 用量统计

usage.totalTokens / usage.ttftMs / usage.durationMs / requestId / traceId。
每次调用都会落账本，可按 Key 查看累计用量。

## 模型价格

按模型服务商的价格计费，以对应服务商官方定价为准。平台不加价，
响应里不返回金额，按 usage 的 token 数自行核算。
`;

const RUN_PARAMS: ParamRow[] = [
  {
    name: 'messages', type: 'array', required: '是', requiredEn: 'yes',
    desc: '对话消息数组，最多 50 条（含 system），总字符不超过 32000',
    descEn: 'Array of messages, at most 50 including system messages, 32,000 characters in total'
  },
  {
    name: 'messages[].role', type: 'string', required: '是', requiredEn: 'yes',
    desc: 'user / assistant / system',
    descEn: 'user / assistant / system'
  },
  {
    name: 'messages[].content', type: 'string', required: '是', requiredEn: 'yes',
    desc: '消息正文',
    descEn: 'Message text'
  },
  {
    name: 'maxTokens', type: 'integer', required: '否', requiredEn: 'no',
    desc: '本次回复的最大 token 数',
    descEn: 'Maximum tokens for this reply'
  },
  {
    name: 'temperature', type: 'number', required: '否', requiredEn: 'no',
    desc: '采样温度',
    descEn: 'Sampling temperature'
  },
  {
    name: 'stream', type: 'boolean', required: '否', requiredEn: 'no',
    desc: '保留字段；/run 与 /stream 由路径区分，传了也不生效',
    descEn: 'Reserved. /run and /stream are distinguished by path, so this field has no effect'
  }
];

const ERROR_ROWS: ParamRow[] = [
  {
    name: '40000', type: '参数校验失败', typeEn: 'Invalid parameter', required: 'HTTP 400',
    desc: 'messages 超 50 条、内容超 32000 字符、agentId 非数字、请求体不是合法 JSON',
    descEn: 'More than 50 messages, content over 32,000 characters, non-numeric agentId, or a malformed JSON body'
  },
  {
    name: '40100', type: '缺少或格式错误', typeEn: 'Missing or malformed', required: 'HTTP 401',
    desc: '没有 Authorization 头，或不是 Bearer sk-xxx 格式',
    descEn: 'No Authorization header, or it is not in the form "Bearer sk-xxx"'
  },
  {
    name: '40101', type: 'Key 无效或已撤销', typeEn: 'Invalid or revoked key', required: 'HTTP 401',
    desc: '查不到这把 Key，或它已被撤销。两种情况不给区分，避免探测',
    descEn: 'The key does not exist or has been revoked. The two cases are deliberately not distinguished to prevent probing'
  },
  {
    name: '40400', type: '资源不存在', typeEn: 'Not found', required: 'HTTP 404',
    desc: '智能体不存在，或该 API Key 无权访问它',
    descEn: 'The agent does not exist, or this key has no access to it'
  },
  {
    name: '42900', type: '超出限流', typeEn: 'Rate limited', required: 'HTTP 429',
    desc: 'QPS 或日配额超限，响应头带 Retry-After（建议重试的秒数）',
    descEn: 'QPS or daily quota exceeded. The response carries Retry-After with the suggested retry delay in seconds'
  },
  {
    name: '50201', type: 'Agent 服务不可用', typeEn: 'Agent service unavailable', required: 'HTTP 502',
    desc: '上游故障，可重试',
    descEn: 'Upstream failure. Safe to retry'
  },
  {
    name: '50401', type: 'Agent 服务超时', typeEn: 'Agent service timeout', required: 'HTTP 504',
    desc: '上游 60 秒未返回完整结果，可重试',
    descEn: 'Upstream did not finish within 60 seconds. Safe to retry'
  },
  {
    name: '50000', type: '服务内部错误', typeEn: 'Internal error', required: 'HTTP 500',
    desc: '未预期的异常，带 traceId 提交问题',
    descEn: 'Unexpected error. Include the traceId when reporting the issue'
  }
];

const SSE_ROWS: ParamRow[] = [
  {
    name: 'start', type: '首帧', typeEn: 'First frame', required: '', requiredEn: '—',
    desc: '链路已建立，带 traceId',
    descEn: 'Stream established; carries the traceId'
  },
  {
    name: 'token', type: '正文', typeEn: 'Body', required: '', requiredEn: '—',
    desc: '增量文本，按序拼接即得完整回答。思维链不会出现在这里',
    descEn: 'Incremental text; concatenate in order to get the full answer. Chain-of-thought never appears here'
  },
  {
    name: 'tool_call', type: '工具', typeEn: 'Tool', required: '', requiredEn: '—',
    desc: '开始调用某个工具',
    descEn: 'A tool invocation begins'
  },
  {
    name: 'tool_result', type: '工具', typeEn: 'Tool', required: '', requiredEn: '—',
    desc: '工具返回，按 toolCallId 与上一条配对',
    descEn: 'Tool result; pair it with the preceding tool_call by toolCallId'
  },
  {
    name: 'reference', type: '引用', typeEn: 'Reference', required: '', requiredEn: '—',
    desc: '命中的知识库片段',
    descEn: 'A matched knowledge-base fragment'
  },
  {
    name: 'done', type: '结束', typeEn: 'End', required: '', requiredEn: '—',
    desc: '正常结束，带 token 用量与耗时',
    descEn: 'Normal end; carries token usage and duration'
  },
  {
    name: 'error', type: '结束', typeEn: 'End', required: '', requiredEn: '—',
    desc: '异常结束，data 里带 code 与 message',
    descEn: 'Abnormal end; data carries the code and message'
  }
];

const CURL_RUN = `curl -X POST '${BASE_URL}/v1/agents/run' \\
  -H "Authorization: Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx" \\
  -H "Content-Type: application/json" \\
  -d '{"messages":[{"role":"user","content":"你们的退货政策是什么"}]}'`;

const PYTHON_RUN = `import requests

response = requests.post(
    "${BASE_URL}/v1/agents/run",
    headers={
        "Authorization": "Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx",
        "Content-Type": "application/json",
    },
    json={"messages": [{"role": "user", "content": "你们的退货政策是什么"}]},
    timeout=120,
)

data = response.json()["data"]
print(data["content"])
for ref in data.get("references", []):
    print(f"[{ref['score']:.4f}] {ref['docName']}")`;

const NODE_RUN = `const res = await fetch('${BASE_URL}/v1/agents/run', {
  method: 'POST',
  headers: {
    Authorization: 'Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx',
    'Content-Type': 'application/json'
  },
  body: JSON.stringify({
    messages: [{ role: 'user', content: '你们的退货政策是什么' }]
  })
});

const body = await res.json();
console.log(body.data.content);
(body.data.references ?? []).forEach((r) =>
  console.log(\`[\${r.score.toFixed(4)}] \${r.docName}\`)
);`;

const JAVA_RUN = `MinicozeClient client = MinicozeClient.builder()
    .baseUrl("${BASE_URL}")
    .apiKey(System.getenv("MINICOZE_API_KEY"))
    .build();

RunResponse resp = client.run(RunRequest.of("你们的退货政策是什么"));
System.out.println(resp.content());
resp.references().forEach(r -> System.out.println(r.score() + " " + r.docName()));`;

const CURL_STREAM = `curl -N -X POST '${BASE_URL}/v1/agents/stream' \\
  -H "Authorization: Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx" \\
  -H "Content-Type: application/json" \\
  -H "Accept: text/event-stream" \\
  -d '{"messages":[{"role":"user","content":"你们的退货政策是什么"}]}'`;

const PYTHON_STREAM = `import requests

with requests.post(
    "${BASE_URL}/v1/agents/stream",
    headers={
        "Authorization": "Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx",
        "Accept": "text/event-stream",
    },
    json={"messages": [{"role": "user", "content": "你们的退货政策是什么"}]},
    stream=True,
    timeout=300,
) as response:
    for line in response.iter_lines():
        if line.startswith("data:"):
            print(line[5:].strip())`;

const NODE_STREAM = `const res = await fetch('${BASE_URL}/v1/agents/stream', {
  method: 'POST',
  headers: {
    Authorization: 'Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx',
    Accept: 'text/event-stream',
    'Content-Type': 'application/json'
  },
  body: JSON.stringify({
    messages: [{ role: 'user', content: '你们的退货政策是什么' }]
  })
});

const reader = res.body.getReader();
const decoder = new TextDecoder();
while (true) {
  const { done, value } = await reader.read();
  if (done) break;
  process.stdout.write(decoder.decode(value, { stream: true }));
}`;

const JAVA_STREAM = `client.stream(RunRequest.of("你好"), new StreamHandler() {
    @Override public void onDelta(JsonNode data) {
        System.out.print(data.path("delta").asText());
    }
    @Override public void onReference(JsonNode data) {
        System.out.println("\\n[引用] " + data.path("docName").asText());
    }
    @Override public void onError(JsonNode data) {
        System.err.println("失败 code=" + data.path("code").asInt());
    }
});`;

const RESPONSE_SAMPLE = `{
  "code": 0,
  "message": "ok",
  "data": {
    "content": "我们的退货政策是……",
    "references": [
      { "index": 0, "docName": "demo-refund.txt", "chunkId": "1024", "score": 0.82, "snippet": null }
    ],
    "toolCalls": [],
    "usage": { "promptTokens": 812, "completionTokens": 156, "totalTokens": 968,
               "ttftMs": 320, "durationMs": 2100 },
    "requestId": "6fc5bb62c8e14b0c9a2f1d3e4b5a6c7d"
  },
  "traceId": "6fc5bb62c8e14b0c9a2f1d3e4b5a6c7d"
}`;

const SSE_SAMPLE = `event:start
data:{"traceId":"...","messageId":null,"seq":1}

event:token
data:{"delta":"我们的"}

event:tool_call
data:{"toolCallId":"c1","toolName":"weather_plugin_test__get_weather"}

event:tool_result
data:{"toolCallId":"c1","status":"SUCCEEDED","resultPreview":"晴 18℃","durationMs":420}

event:reference
data:{"index":0,"docName":"demo-refund.txt","chunkId":"1024","score":0.82,"snippet":null}

event:done
data:{"messageId":null,"promptTokens":812,"completionTokens":156,"totalTokens":968,"ttftMs":320,"durationMs":2100}`;

export default function ApiDocPage() {
  const { token } = theme.useToken();
  const [active, setActive] = useState<string>(SECTIONS[0].id);
  const [lang, setLang] = useState<'zh' | 'en'>('zh');
  const [keyword, setKeyword] = useState('');

  /** 中文 or 英文标题 */
  const t = (zh: string, en: string): string => (lang === 'zh' ? zh : en);

  // 滚动跟随：整页滚动时，判断哪个章节是「当前正在看的那一节」。
  // 监听 window 而不是某个内部容器：页面改成整页滚动后，
  // 内部容器不再滚动，监听它会永远不触发。
  useEffect(() => {
    const onScroll = () => {
      let current = SECTIONS[0].id as string;
      for (const item of SECTIONS) {
        const el = document.getElementById(item.id);
        // 标题越过这条线就算进入该章节。
        // 只按「标题在视口顶部之上」判断的话，滚到页面底部时
        // 最后一节的标题还在屏幕中间，永远高亮不到。
        if (el && el.getBoundingClientRect().top <= 100) {
          current = item.id;
        }
      }
      // 已经滚到底：最后一节就是当前节，不看它的标题位置
      if (window.innerHeight + window.scrollY >= document.documentElement.scrollHeight - 4) {
        current = SECTIONS[SECTIONS.length - 1].id;
      }
      setActive(current);
    };
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, []);

  const jump = (id: string) => {
    const el = document.getElementById(id);
    if (!el) {
      return;
    }
    // 目标顶部离视口留 84px，避开吸顶的顶栏（60）与导航（72）
    const top = el.getBoundingClientRect().top + window.scrollY - 84;
    window.scrollTo({ top, behavior: 'smooth' });
  };

  /** 导航按关键词过滤（DeepSeek 文档站右上角那个搜索框） */
  const visibleSections = useMemo(() => {
    const kw = keyword.trim().toLowerCase();
    if (!kw) {
      return SECTIONS;
    }
    return SECTIONS.filter(
      (s) =>
        s.title.toLowerCase().includes(kw) ||
        s.titleEn.toLowerCase().includes(kw) ||
        s.group.toLowerCase().includes(kw) ||
        s.groupEn.toLowerCase().includes(kw)
    );
  }, [keyword]);

  /** 按分组整理导航 */
  const groups = useMemo(() => {
    const map = new Map<string, DocSection[]>();
    for (const s of visibleSections) {
      const list = map.get(s.group) ?? [];
      list.push(s);
      map.set(s.group, list);
    }
    return [...map.entries()];
  }, [visibleSections]);

  const copyMarkdown = async () => {
    try {
      await navigator.clipboard.writeText(DOC_MARKDOWN);
    } catch {
      // 剪贴板不可用时静默失败
    }
  };

  const navLinkStyle = (id: string): React.CSSProperties => ({
    display: 'block',
    padding: '5px 10px',
    marginBottom: 1,
    borderRadius: token.borderRadius,
    cursor: 'pointer',
    fontSize: token.fontSizeSM,
    color: active === id ? token.colorPrimary : token.colorTextSecondary,
    background: active === id ? token.colorPrimaryBg : 'transparent',
    borderLeft: `2px solid ${active === id ? token.colorPrimary : 'transparent'}`
  });

  return (
    <div>
      {/* 左侧导航内部可滚，但滚动条隐藏：屏幕矮时底部的章节项也得点得到，
          页面上又不该出现一条竖条。 */}
      <style>{`.doc-nav::-webkit-scrollbar { width: 0; height: 0; display: none; }`}</style>

      {/* 标题区：与其他页面保持一致，不加额外底色 */}
      <div style={{ marginBottom: token.marginMD }}>
        <Space align="center" size={8} style={{ marginBottom: 4 }}>
          <ApiOutlined style={{ fontSize: token.fontSizeHeading4, color: token.colorPrimary }} />
          <Title level={4} style={{ margin: 0 }}>
            {t('开放 API 文档', 'Open API Documentation')}
          </Title>
        </Space>
        <Paragraph type="secondary" style={{ marginBottom: token.marginSM }}>
          {t(
            '通过 HTTP 或 SDK 调用已发布的智能体，支持同步返回与流式输出，回答可带知识库引用与工具调用记录。',
            'Call published agents over HTTP or SDK, with synchronous or streaming responses, knowledge references and tool-call records.'
          )}
        </Paragraph>
        <Space wrap>
          <Input
            allowClear
            prefix={<SearchOutlined />}
            placeholder={t('搜索文档内容', 'Search docs')}
            value={keyword}
            onChange={(e) => setKeyword(e.target.value)}
            style={{ width: 220 }}
          />
          <Button icon={<CopyOutlined />} onClick={() => void copyMarkdown()}>
            {t('复制 Markdown', 'Copy Markdown')}
          </Button>
          <Button.Group size="small">
            <Button type={lang === 'zh' ? 'primary' : 'default'} onClick={() => setLang('zh')}>
              中文
            </Button>
            <Button type={lang === 'en' ? 'primary' : 'default'} onClick={() => setLang('en')}>
              EN
            </Button>
          </Button.Group>
        </Space>
      </div>

      {/* 三栏：整页滚动，导航吸顶跟随，不出现内部滚动条 */}
      <div style={{ display: 'flex', gap: token.marginXL, alignItems: 'flex-start' }}>
        {/* 左侧导航：分组 + 二级 */}
        <nav
          className="doc-nav"
          style={{
            width: 190,
            flex: '0 0 auto',
            // 吸顶跟随：顶栏 60px 高，导航停在它下面
            position: 'sticky',
            top: 72,
            // 导航比视口高时（屏幕矮 / 分组多），底部的项会够不着点不到。
            // 给个上限让它自己内部滚动，但滚动条藏起来 —— 页面上不出现竖条。
            maxHeight: 'calc(100vh - 88px)',
            overflowY: 'auto',
            borderRight: `1px solid ${token.colorBorderSecondary}`,
            paddingRight: token.paddingXS
          }}
        >
          {groups.map(([group, items]) => (
            <div key={group} style={{ marginBottom: token.marginSM }}>
              <div
                style={{
                  fontSize: token.fontSizeSM,
                  fontWeight: 600,
                  color: token.colorText,
                  padding: '4px 10px',
                  marginBottom: 2
                }}
              >
                {lang === 'zh' ? group : (items[0]?.groupEn ?? group)}
              </div>
              {items.map((item) => (
                <a
                  key={item.id}
                  style={navLinkStyle(item.id)}
                  onClick={() => jump(item.id)}
                >
                  {lang === 'zh' ? item.title : item.titleEn}
                </a>
              ))}
            </div>
          ))}
          {groups.length === 0 && (
            <Text type="secondary" style={{ padding: '0 10px' }}>
              {t('没有匹配的章节', 'No matching section')}
            </Text>
          )}
        </nav>

        {/* 正文 */}
        <div style={{ flex: 1, minWidth: 0, paddingRight: token.paddingSM }}>
          <Section id="quickstart" title={t('首次调用 API', 'First API call')} icon={<RocketOutlined />}>
            <Paragraph>
              {t(
                '两步就能发起第一次调用：先在「API Key」页创建一把 Key 并绑定智能体，然后按下面的示例发请求。',
                'Two steps: create an API key bound to a published agent on the API Key page, then send the request below.'
              )}
            </Paragraph>
            <Title level={5}>{t('1. 获取 API Key', '1. Get an API key')}</Title>
            <Paragraph>
              {t(
                '进入「API Key」页，点「新建 Key」，选一个已发布的智能体，复制弹窗里的明文。',
                'Open the API Key page, click New Key, pick a published agent, and copy the plaintext.'
              )}
              <Text type="danger"> {t('明文只显示这一次', 'The plaintext is shown only once')}</Text>
              {t('，关闭后无法再次查看；丢了只能轮换。', ', it cannot be retrieved later; rotate instead.')}
            </Paragraph>
            <Title level={5}>{t('2. 发第一个请求', '2. Send the first request')}</Title>
            <MultiCodeBlock
              items={[
                { lang: 'curl', code: CURL_RUN },
                { lang: 'Python', code: PYTHON_RUN },
                { lang: 'Node.js', code: NODE_RUN },
                { lang: 'Java', code: JAVA_RUN }
              ]}
              lang={lang}
            />
            <CodeBlock caption={t('返回（data 里是结果，code 为 0 表示成功）', 'Response (code 0 means success)')} code={RESPONSE_SAMPLE} lang={lang} />
            <Alert
              type="info"
              showIcon
              message={t('先判 code，再看 HTTP 状态码', 'Check code first, then HTTP status')}
              description={t(
                '对外调用域的参数错误是 HTTP 400 + code 40000；控制台管理接口沿用内部约定，参数错误仍是 HTTP 200 + code 40000。两边都必须以 body.code 判断成败。',
                'On the public domain, parameter errors are HTTP 400 with code 40000. Console management APIs keep the internal convention of HTTP 200 with code 40000. Always branch on body.code.'
              )}
            />
          </Section>

          <Section id="clients" title={t('接入方式', 'Client libraries')} icon={<CodeOutlined />}>
            <Paragraph>
              {t(
                '四种方式都调用同一套接口，示例代码可以整段复制。Java SDK 自带重试，HTTP 方式需要自己处理重试。',
                'All four talk to the same endpoints; copy any snippet as is. The Java SDK retries automatically, plain HTTP does not.'
              )}
            </Paragraph>
            <MultiCodeBlock
              items={[
                { lang: 'curl', code: CURL_RUN },
                { lang: 'Python', code: PYTHON_RUN },
                { lang: 'Node.js', code: NODE_RUN },
                { lang: 'Java', code: JAVA_RUN }
              ]}
              lang={lang}
            />
          </Section>

          <Section id="sdk-quickstart" title={t('SDK 快速上手', 'SDK quickstart')} icon={<RocketOutlined />}>
            <Paragraph>
              {t(
                '三个 SDK 目前随仓库分发，还没有发布到 Maven Central / PyPI / npm，所以安装指向本地路径。能力对齐：同步与流式双模式、指数退避重试、401 与业务码非 0 不重试、已吐出过帧就不再重试。',
                'The three SDKs ship with the repository and are not yet published to Maven Central, PyPI or npm, so the install commands point at local paths. Feature parity: sync and stream, exponential backoff, no retry on 401 or non-zero business codes, and no retry once frames have been emitted.'
              )}
            </Paragraph>

            <Text strong>{t('安装', 'Install')}</Text>
            <MultiCodeBlock
              items={[
                {
                  lang: 'Java',
                  code: `<dependency>
  <groupId>com.minicoze</groupId>
  <artifactId>minicoze-sdk-java</artifactId>
  <version>0.2.0-SNAPSHOT</version>
</dependency>

<!-- 仓库内使用：mvn install 到本地仓库 -->
cd sdk/java/minicoze-sdk-java && mvn install -DskipTests`
                },
                {
                  lang: 'Python',
                  code: `# 仓库内使用（可编辑安装）
pip install -e sdk/python/minicoze-sdk-python`
                },
                {
                  lang: 'Node.js',
                  code: `# 仓库内使用；需要 Node 18+（依赖原生 fetch）
npm install ./sdk/node/minicoze-sdk-node`
                }
              ]}
              lang={lang}
            />

            <Text strong>{t('最小调用', 'Minimal call')}</Text>
            <MultiCodeBlock
              items={[
                {
                  lang: 'Java',
                  code: `MinicozeClient client = MinicozeClient.builder()
    .baseUrl("${BASE_URL}")
    .apiKey(System.getenv("MINICOZE_API_KEY"))
    .build();

RunResponse resp = client.run(RunRequest.of("你们的退货政策是什么"));
System.out.println(resp.content());`
                },
                {
                  lang: 'Python',
                  code: `import os
from minicoze import MinicozeClient

client = MinicozeClient(
    base_url="${BASE_URL}",
    api_key=os.environ["MINICOZE_API_KEY"],
)
resp = client.run([{"role": "user", "content": "你们的退货政策是什么"}])
# run() 返回完整信封 {code, message, data, traceId}，回答在 data 里
print(resp["data"]["content"])`
                },
                {
                  lang: 'Node.js',
                  code: `import { MinicozeClient } from 'minicoze-sdk-node';

const client = new MinicozeClient(
  '${BASE_URL}',
  process.env.MINICOZE_API_KEY!
);
const res = await client.run([
  { role: 'user', content: '你们的退货政策是什么' }
]);
// run() 返回 { code, message, data, traceId }，回答在 data 里
console.log(res.data.content);`
                }
              ]}
              lang={lang}
            />

            <Alert
              type="info"
              showIcon
              message={t('地址里不带 agentId', 'No agentId in the URL')}
              description={t(
                '智能体由 API Key 的绑定关系决定，换智能体只需换一把 Key。带 agentId 的旧地址 /v1/agents/{agentId}/run 仍然可用，已上线的调用方不必改动。',
                'The agent comes from the API key binding, so switching agents only needs a different key. The old /v1/agents/{agentId}/run form still works; existing callers need no change.'
              )}
            />

            <Paragraph type="secondary" style={{ marginBottom: 0 }}>
              {t(
                '三种语言的能力差异、完整示例与各语言独立 demo 工程，见「SDK 与示例」页。',
                'Full examples, the feature matrix and standalone demo projects are on the SDK page.'
              )}
            </Paragraph>
          </Section>

          <Section id="sdk-version" title={t('版本与变更', 'Versions')} icon={<ThunderboltOutlined />}>
            <Paragraph>
              {t(
                '三种语言版本号保持一致，对外能力与错误语义对齐同一套约定。变更明细见仓库 sdk/CHANGELOG.md。',
                'All three SDKs share the same version line and the same capability and error semantics. See sdk/CHANGELOG.md in the repository for details.'
              )}
            </Paragraph>
            <Table<SdkVersionRow>
              columns={sdkVersionColumns(lang)}
              dataSource={SDK_VERSIONS}
              rowKey={(r) => r.pkg}
              pagination={false}
              size="small"
              bordered
            />
            <Paragraph type="secondary" style={{ marginTop: 12, marginBottom: 0, fontSize: 13 }}>
              {t(
                'Java 的版本号带 -SNAPSHOT，因为只装在本地仓库、没有对外发布；Python 与 Node 的 0.2.0 也是仓库内版本，npm / PyPI 上搜不到同名包。',
                'The Java artifact carries -SNAPSHOT because it is installed locally and not published; the Python and Node 0.2.0 builds are likewise repository-local and not on npm or PyPI.'
              )}
            </Paragraph>
          </Section>

          <Section id="auth" title={t('鉴权', 'Authentication')} icon={<ApiOutlined />}>
            <Paragraph>
              {t(
                '所有 /v1/** 接口都需要在请求头里带 API Key：',
                'Every /v1/** endpoint expects the key in the request header:'
              )}
            </Paragraph>
            <CodeBlock code={`Authorization: Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx`} lang={lang} />
            <Paragraph>
              {t(
                '格式固定为 sk- 加 32 位字符，',
                'The format is sk- followed by 32 characters; '
              )}
              <Text strong>{t('Bearer 后面必须有一个空格', 'there must be exactly one space after Bearer')}</Text>
              {t('。', '.')}
            </Paragraph>
            <Alert
              type="warning"
              showIcon
              message={t('明文只在创建或轮换时返回一次', 'The plaintext is returned only on create or rotate')}
              description={t(
                '服务端只存哈希，无法反查。Key 泄漏时到「API Key」页点「轮换」，旧值立即失效。',
                'The server stores only a hash. On leak, rotate the key on the API Key page; the old value dies immediately.'
              )}
            />
          </Section>

          <Section id="base" title={t('基础信息', 'Base URL')} icon={<ApiOutlined />}>
            <ParamTable
              lang={lang}
              rows={[
                {
                  name: 'base_url', type: 'string', required: '是', requiredEn: 'yes',
                  desc: '服务地址。本地开发是 http://localhost:8080/api，生产环境替换成你的域名',
                  descEn: 'Service address. Use http://localhost:8080/api locally; replace it with your domain in production'
                },
                {
                  name: '路径前缀', nameEn: 'Path prefix', type: 'string', required: '是', requiredEn: 'yes',
                  desc: '对外接口统一在 /v1 下，如 /v1/agents/run',
                  descEn: 'All public endpoints live under /v1, for example /v1/agents/run'
                },
                {
                  name: '鉴权', nameEn: 'Authentication', type: 'header', required: '是', requiredEn: 'yes',
                  desc: 'Authorization: Bearer sk-xxx',
                  descEn: 'Authorization: Bearer sk-xxx'
                },
                {
                  name: '编码', nameEn: 'Encoding', type: 'string', required: '是', requiredEn: 'yes',
                  desc: '请求与响应均为 UTF-8',
                  descEn: 'Both request and response are UTF-8'
                },
                {
                  name: '超时建议', nameEn: 'Suggested timeout', type: 'integer', required: '否', requiredEn: 'no',
                  desc: '同步 60s 封顶，建议客户端设 120s；流式最长 300s',
                  descEn: 'Synchronous calls cap at 60s; set 120s on the client. Streaming can run up to 300s'
                }
              ]}
            />
          </Section>

          <Section id="agent-tools" title={t('接入 Agent 工具', 'Agent tools')} icon={<ThunderboltOutlined />}>
            <Paragraph>
              {t(
                '智能体可以挂工具与知识库。调用时不需要额外配置，工具由智能体自己决定何时调用；命中的知识库片段会出现在 references 里。',
                'An agent may carry tools and knowledge bases. Nothing extra is needed at call time: the agent decides when to use a tool, and matched knowledge fragments come back in references.'
              )}
            </Paragraph>
            <ParamTable
              lang={lang}
              rows={[
                {
                  name: 'references', type: 'array', required: '否', requiredEn: 'no',
                  desc: '命中的知识库片段，含文档名、片段 ID 与相似度 score',
                  descEn: 'Matched knowledge fragments with document name, chunk ID and similarity score'
                },
                {
                  name: 'toolCalls', type: 'array', required: '否', requiredEn: 'no',
                  desc: '工具调用记录，含工具名、状态、耗时与结果预览',
                  descEn: 'Tool call records with tool name, status, duration and a preview of the result'
                },
                {
                  name: 'usage', type: 'object', required: '否', requiredEn: 'no',
                  desc: 'token 用量与耗时：promptTokens / completionTokens / totalTokens / ttftMs / durationMs',
                  descEn: 'Token usage and timings: promptTokens / completionTokens / totalTokens / ttftMs / durationMs'
                }
              ]}
            />
            <Alert
              type="info"
              showIcon
              message={t('references 为空说明没命中知识库', 'Empty references mean nothing was matched')}
              description={t(
                '如果智能体绑了知识库却没有引用，通常是切片或向量维度不匹配，可到「知识库」页用同一智能体做一次检索测试。',
                'If the agent has a knowledge base but returns no references, chunking or embedding dimensions likely differ; test retrieval on the Knowledge page with the same agent.'
              )}
            />
          </Section>

          <Section id="run" title={t('同步调用', 'Create a run')} icon={<CodeOutlined />}>
            <Endpoint method="POST" path="/v1/agents/run" />
            <Paragraph>
              {t(
                '智能体由 API Key 的绑定关系决定，地址里不带 agentId。服务端把整段回答聚合成 JSON 一次性返回，适合后端服务直接调用。',
                'The agent comes from the key binding, so the URL carries no agentId. The whole answer is aggregated into one JSON response.'
              )}
            </Paragraph>
            <ParamTable rows={RUN_PARAMS} lang={lang} />
            <Alert
              type="info"
              showIcon
              message={t('老地址仍可用', 'The old URL still works')}
              description={t(
                'POST /v1/agents/{agentId}/run 保持兼容，已上线的调用方不必改。新接入建议用不带 ID 的写法。',
                'POST /v1/agents/{agentId}/run stays compatible so existing callers need no change. New integrations should use the URL without the ID.'
              )}
            />
          </Section>

          <Section id="stream" title={t('流式调用', 'Stream a run')} icon={<ThunderboltOutlined />}>
            <Endpoint method="POST" path="/v1/agents/stream" />
            <Paragraph>
              {t(
                '以 SSE 逐帧推送，首字延迟明显低于同步调用。请求体与同步调用完全一致。',
                'Frames are pushed over SSE with much lower first-token latency. The request body is identical to the synchronous call.'
              )}
            </Paragraph>
            <MultiCodeBlock
              items={[
                { lang: 'curl', code: CURL_STREAM },
                { lang: 'Python', code: PYTHON_STREAM },
                { lang: 'Node.js', code: NODE_STREAM },
                { lang: 'Java', code: JAVA_STREAM }
              ]}
              lang={lang}
            />
            <Alert
              type="warning"
              showIcon
              message={t('curl 要加 -N', 'curl needs -N')}
              description={t(
                '不加 -N 会关掉缓冲，看起来像服务端没返回。客户端也要逐行读，不要等整个 body 结束。',
                'Without -N curl buffers the response and it looks like the server never replied. Read line by line instead of waiting for the whole body.'
              )}
            />
          </Section>

          <Section id="sse" title={t('SSE 事件', 'SSE events')} icon={<CodeOutlined />}>
            <Paragraph>
              {t(
                '流以 start 开始、以 done 或 error 结束。收到 done 才算成功 —— 上游超时是静默断连，不会有 error 帧。',
                'A stream starts with start and ends with done or error. Only done means success: an upstream timeout is a silent disconnect with no error frame.'
              )}
            </Paragraph>
            <CodeBlock code={SSE_SAMPLE} lang={lang} />
            <ParamTable rows={SSE_ROWS} lang={lang} />
          </Section>

          <Section id="errors" title={t('错误码', 'Error codes')} icon={<WarningOutlined />}>
            <Paragraph>
              {t(
                '所有响应体都是 {code, message, data, traceId}，code 为 0 表示成功。HTTP 状态码与 code 对齐，排查时优先看 code 与 traceId。',
                'Every response body is {code, message, data, traceId}; code 0 means success. HTTP status aligns with code; for debugging look at code and traceId first.'
              )}
            </Paragraph>
            <ParamTable rows={ERROR_ROWS} lang={lang} />
            <Alert
              type="info"
              showIcon
              message={t('40400 与「不存在」不区分', '40400 covers both missing and forbidden')}
              description={t(
                '智能体不存在与该 Key 无权访问它都返回 40400，外部无法据此探测某个 ID 是否存在。',
                'A missing agent and a forbidden agent both return 40400, so callers cannot probe whether an ID exists.'
              )}
            />
          </Section>

          <Section id="ratelimit" title={t('限速规则', 'Rate limits')} icon={<ThunderboltOutlined />}>
            <Paragraph>
              {t(
                '限流分两层：每秒请求数（QPS）与每日调用量，都在创建 Key 时设置。',
                'Two layers: requests per second and daily calls, both set when the key is created.'
              )}
            </Paragraph>
            <ParamTable
              lang={lang}
              rows={[
                {
                  name: 'qps_limit', type: 'integer', required: '否', requiredEn: 'no',
                  desc: '每秒请求上限，默认 10。超限返回 429，Retry-After 为 1',
                  descEn: 'Requests per second, default 10. Exceeding it returns 429 with Retry-After set to 1'
                },
                {
                  name: 'daily_limit', type: 'integer', required: '否', requiredEn: 'no',
                  desc: '每日调用量上限，默认 1000。超限返回 429，Retry-After 是距次日零点的秒数',
                  descEn: 'Daily call limit, default 1000. Exceeding it returns 429 with Retry-After set to the seconds until midnight'
                }
              ]}
            />
            <CodeBlock
              lang={lang}
              code={`HTTP/1.1 429
Retry-After: 5587

{"code":42900,"message":"日调用量已用尽","data":null,"traceId":"..."}`}
            />
            <Alert
              type="warning"
              showIcon
              message={t('按 Retry-After 退避', 'Back off per Retry-After')}
              description={t(
                'QPS 超限时 Retry-After 为 1，1 秒后就有名额；日配额用尽时 Retry-After 是距零点的秒数，此时立即重试没有意义。',
                'A QPS breach sets Retry-After to 1. A daily exhaustion sets it to the seconds until midnight, when an immediate retry is pointless.'
              )}
            />
          </Section>

          <Section id="usage" title={t('用量统计', 'Usage')} icon={<CodeOutlined />}>
            <Paragraph>
              {t(
                '每次调用都会落一条账本，记录状态码、错误码、token 用量与耗时，并带上上游的 traceId 便于对账。',
                'Every call is written to the ledger with status, error code, token usage and duration, plus the upstream traceId for reconciliation.'
              )}
            </Paragraph>
            <ParamTable
              lang={lang}
              rows={[
                {
                  name: 'usage.totalTokens', type: 'integer', required: '否', requiredEn: 'no',
                  desc: '本次消耗的 token 总数（prompt + completion）',
                  descEn: 'Total tokens consumed by this call (prompt + completion)'
                },
                {
                  name: 'usage.ttftMs', type: 'integer', required: '否', requiredEn: 'no',
                  desc: '首字延迟，流式调用尤为关注',
                  descEn: 'Time to first token, especially relevant for streaming calls'
                },
                {
                  name: 'usage.durationMs', type: 'integer', required: '否', requiredEn: 'no',
                  desc: '端到端耗时',
                  descEn: 'End-to-end duration'
                },
                {
                  name: 'requestId', type: 'string', required: '否', requiredEn: 'no',
                  desc: '本次请求的业务 ID，排查时与 traceId 一起提供',
                  descEn: 'Business ID of this request; provide it together with the traceId when debugging'
                },
                {
                  name: 'traceId', type: 'string', required: '否', requiredEn: 'no',
                  desc: '链路追踪 ID，提交问题时一并附上',
                  descEn: 'Distributed tracing ID; attach it when reporting an issue'
                }
              ]}
            />
            <Paragraph type="secondary">
              {t(
                '按 Key 维度的累计用量可以在平台的「用量统计」页查看。',
                'Per-key totals are available on the Usage page of the console.'
              )}
            </Paragraph>
          </Section>

          <Section id="pricing" title={t('模型价格', 'Pricing')} icon={<ApiOutlined />}>
            <Paragraph>
              {t(
                '本平台按模型服务商的价格计费，智能体实际使用的模型由智能体配置决定，价格以对应服务商的官方定价为准。',
                'Calls are billed at the model provider rates. Which model an agent uses is decided by its configuration; refer to the provider official pricing.'
              )}
            </Paragraph>
            <Alert
              type="info"
              showIcon
              message={t('价格随模型而定', 'Price depends on the model')}
              description={t(
                '平台侧不额外加价，也不会在响应里返回金额。需要精确成本时，按 usage 里的 token 数乘以对应模型的单价自行核算。',
                'The platform adds no markup and does not return an amount in the response. Compute cost from the token counts in usage and your provider unit price.'
              )}
            />
          </Section>


        </div>
      </div>
    </div>
  );
}





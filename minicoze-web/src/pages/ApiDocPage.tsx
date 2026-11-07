// minicoze-web/src/pages/ApiDocPage.tsx
// 对外 API 文档页：给调用方读的文档站，不是内部调试台。
//
// 与 Knife4j（/api/doc.html）的分工：
//   本页 = 使用者视角：怎么拿 Key、怎么发第一个请求、参数与返回长什么样、错误码是什么
//   Knife4j = 开发者视角：自测与联调，右上角「在线调试」跳过去
//
// 遵循《MiniCoze UI 设计规范》：颜色、圆角、间距一律取 theme token，不写死。
import { useEffect, useMemo, useRef, useState } from 'react';
import { Alert, Button, Space, Table, Tag, Typography, theme } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  ApiOutlined,
  BugOutlined,
  CodeOutlined,
  KeyOutlined,
  RocketOutlined,
  ThunderboltOutlined,
  WarningOutlined
} from '@ant-design/icons';

const { Title, Paragraph, Text } = Typography;

/** 左侧导航；顺序即阅读顺序 */
const NAV = [
  { id: 'quickstart', label: '快速开始' },
  { id: 'auth', label: '鉴权' },
  { id: 'agent', label: 'Agent 调用' },
  { id: 'sse', label: 'SSE 事件' },
  { id: 'keys', label: 'API Key 管理' },
  { id: 'sdk', label: 'Java SDK' },
  { id: 'errors', label: '错误码与限流' }
] as const;

const BASE_URL = 'http://localhost:8080/api';

/** 代码块：等宽字体 + 一键复制 */
function CodeBlock({ code, caption }: { code: string; caption?: string }) {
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
        {copied ? '已复制' : '复制'}
      </Button>
    </div>
  );
}

/** 参数表 */
interface ParamRow {
  name: string;
  type: string;
  required: string;
  desc: string;
}

function ParamTable({ rows }: { rows: ParamRow[] }) {
  const columns: ColumnsType<ParamRow> = [
    { title: '参数', dataIndex: 'name', width: 150 },
    { title: '类型', dataIndex: 'type', width: 110 },
    { title: '必填', dataIndex: 'required', width: 70 },
    { title: '说明', dataIndex: 'desc' }
  ];
  return (
    <Table<ParamRow>
      columns={columns}
      dataSource={rows}
      rowKey={(r) => r.name}
      pagination={false}
      size="small"
      bordered
      style={{ marginBottom: 16 }}
    />
  );
}

/** 接口标题行：方法 + 路径 */
function Endpoint({ method, path }: { method: string; path: string }) {
  const { token } = theme.useToken();
  const color = method === 'GET' ? token.colorInfo : method === 'DELETE' ? token.colorError : token.colorSuccess;
  return (
    <Space size={8} style={{ marginBottom: token.marginXS }}>
      <Tag color={color} style={{ fontFamily: 'monospace', fontWeight: 600 }}>
        {method}
      </Tag>
      <Text code style={{ fontSize: token.fontSize }}>
        {path}
      </Text>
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

export default function ApiDocPage() {
  const { token } = theme.useToken();
  const [active, setActive] = useState<string>(NAV[0].id);
  const contentRef = useRef<HTMLDivElement>(null);

  // 滚动跟随：哪个章节的上边缘越过滚动容器顶部，就算当前章节。
  // 监听的是内容区自己的滚动事件 —— 整页滚动时左侧导航会跟着窗口跑，
  // 滑到底部还会被父容器一起带走，看起来像「菜单不见了」。
  useEffect(() => {
    const container = contentRef.current;
    if (!container) {
      return;
    }
    const onScroll = () => {
      let current = NAV[0].id as string;
      const containerTop = container.getBoundingClientRect().top;
      for (const item of NAV) {
        const el = document.getElementById(item.id);
        if (el && el.getBoundingClientRect().top - containerTop <= 24) {
          current = item.id;
        }
      }
      setActive(current);
    };
    onScroll();
    container.addEventListener('scroll', onScroll, { passive: true });
    return () => container.removeEventListener('scroll', onScroll);
  }, []);

  const jump = (id: string) => {
    const container = contentRef.current;
    const el = document.getElementById(id);
    if (!container || !el) {
      return;
    }
    // 在内容区内滚动，而不是整页滚：scrollIntoView 会连带把外层窗口一起滚。
    // 用两个 rect 的差值算相对位置，比 offsetTop 可靠（offsetParent 不确定）
    const delta = el.getBoundingClientRect().top - container.getBoundingClientRect().top;
    container.scrollTo({ top: container.scrollTop + delta - 12, behavior: 'smooth' });
  };

  const runParams = useMemo<ParamRow[]>(
    () => [
      { name: 'messages', type: 'array', required: '是', desc: '对话消息数组，最多 50 条（含 system），总字符不超过 32000' },
      { name: 'messages[].role', type: 'string', required: '是', desc: 'user / assistant / system' },
      { name: 'messages[].content', type: 'string', required: '是', desc: '消息正文' },
      { name: 'stream', type: 'boolean', required: '否', desc: '保留字段，/run 与 /stream 由路径区分，传了也不生效' },
      { name: 'maxTokens', type: 'integer', required: '否', desc: '本次回复的最大 token 数' },
      { name: 'agentId', type: 'path', required: '是', desc: '智能体 ID，必须是数字；非数字返回 40000' }
    ],
    []
  );

  const errorRows: ParamRow[] = [
    { name: '40000', type: '参数校验失败', required: 'HTTP 200', desc: 'messages 超 50 条、内容超 32000 字符、agentId 非数字。注意：HTTP 状态是 200，必须先判 body.code' },
    { name: '40100', type: '缺少或格式错误', required: 'HTTP 401', desc: '没有 Authorization 头，或不是 Bearer sk-xxx 格式' },
    { name: '40101', type: 'Key 无效或已撤销', required: 'HTTP 401', desc: '查不到这把 Key，或它已被撤销。两种情况不给区分，避免探测' },
    { name: '40400', type: '资源不存在', required: 'HTTP 404', desc: 'Agent 不存在，或 Key 不属于当前用户' },
    { name: '42900', type: '超出限流', required: 'HTTP 429', desc: 'QPS 或日配额超限，响应头带 Retry-After（建议重试的秒数）' },
    { name: '50201', type: 'Agent 服务不可用', required: 'HTTP 502', desc: '上游故障，可重试' },
    { name: '50401', type: 'Agent 服务超时', required: 'HTTP 504', desc: '上游 60 秒未返回完整结果，可重试' },
    { name: '50000', type: '服务内部错误', required: 'HTTP 500', desc: '未预期的异常，带 traceId 提交问题' }
  ];

  const keyApiRows: ParamRow[] = [
    { name: 'GET /v1/api-keys', type: '列表', required: 'page, pageSize', desc: '分页查询（pageSize 上限 100）。已撤销的 Key 不在列表里' },
    { name: 'POST /v1/api-keys', type: '创建', required: 'name', desc: '明文只在本次响应返回一次。可带 Idempotency-Key 头做重放保护' },
    { name: 'GET /v1/api-keys/{id}', type: '详情', required: 'id', desc: '脱敏详情，不含明文' },
    { name: 'PATCH /v1/api-keys/{id}', type: '改名/改配额', required: 'id', desc: '只更新传入的字段，不传的保持不变' },
    { name: 'DELETE /v1/api-keys/{id}', type: '撤销', required: 'id', desc: '立即失效且不可逆，撤销后不再出现在列表里' },
    { name: 'POST /v1/api-keys/{id}/rotate', type: '轮换', required: 'id', desc: '生成新明文，旧 Key 立即失效' }
  ];

  const navStyle = (id: string): React.CSSProperties => ({
    display: 'block',
    padding: '6px 12px',
    marginBottom: 2,
    borderRadius: token.borderRadius,
    cursor: 'pointer',
    fontSize: token.fontSizeSM,
    color: active === id ? token.colorPrimary : token.colorTextSecondary,
    background: active === id ? token.colorPrimaryBg : 'transparent',
    borderLeft: `2px solid ${active === id ? token.colorPrimary : 'transparent'}`
  });

  return (
    <div>
      {/* 页头 */}
      <div style={{ marginBottom: token.marginLG }}>
        <Space align="center" size={8} style={{ marginBottom: 4 }}>
          <ApiOutlined style={{ fontSize: token.fontSizeHeading4, color: token.colorPrimary }} />
          <Title level={4} style={{ margin: 0 }}>
            API 文档
          </Title>
          <Button
            type="link"
            size="small"
            icon={<BugOutlined />}
            onClick={() => window.open('/api/doc.html', '_blank', 'noopener')}
          >
            在线调试
          </Button>
        </Space>
        <Paragraph type="secondary" style={{ margin: 0 }}>
          通过 HTTP 或 Java SDK 调用已发布的智能体，支持同步返回与流式输出，回答可带知识库引用与工具调用记录。
        </Paragraph>
      </div>

      {/* 文档区固定高度、内部各自滚动：左侧导航常驻，右侧正文独立滚动 */}
      <div
        style={{
          display: 'flex',
          gap: token.marginXL,
          alignItems: 'stretch',
          height: 'calc(100vh - 190px)',
          minHeight: 420
        }}
      >
        {/* 左侧导航（不随正文滚动） */}
        <nav
          style={{
            width: 168,
            flex: '0 0 auto',
            height: '100%',
            overflowY: 'auto',
            borderRight: `1px solid ${token.colorBorderSecondary}`,
            paddingRight: token.paddingXS
          }}
        >
          {NAV.map((item) => (
            <a key={item.id} style={navStyle(item.id)} onClick={() => jump(item.id)}>
              {item.label}
            </a>
          ))}
        </nav>

        {/* 正文（自己的滚动容器） */}
        <div
          ref={contentRef}
          style={{
            flex: 1,
            minWidth: 0,
            maxWidth: 860,
            height: '100%',
            overflowY: 'auto',
            paddingRight: token.paddingSM
          }}
        >
          <Section id="quickstart" title="快速开始" icon={<RocketOutlined />}>
            <Paragraph>
              两步就能发起第一次调用：先在
              <Text strong> 「API Key」 </Text>
              页创建一把 Key，然后按下面的示例发请求。
            </Paragraph>

            <Title level={5}>1. 获取 API Key</Title>
            <Paragraph>
              进入 <Text code>/app/keys</Text> → 点「新建 Key」→ 复制弹窗里的明文。
              <Text type="danger"> 明文只显示这一次 </Text>
              ，关闭后无法再次查看；丢了只能轮换。
            </Paragraph>

            <Title level={5}>2. 发第一个请求</Title>
            <CodeBlock
              caption="curl"
              code={`curl -X POST '${BASE_URL}/v1/agents/{agentId}/run' \\
  -H "Authorization: Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx" \\
  -H "Content-Type: application/json" \\
  -d '{"messages":[{"role":"user","content":"你们的退货政策是什么"}]}'`}
            />
            <CodeBlock
              caption="返回（data 里是结果，code 为 0 表示成功）"
              code={`{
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
}`}
            />
            <Alert
              type="info"
              showIcon
              message="先判 code，再看 HTTP 状态码"
              description="参数校验失败时 HTTP 是 200、code 是 40000。只看状态码会把失败当成成功。"
            />
          </Section>

          <Section id="auth" title="鉴权" icon={<KeyOutlined />}>
            <Paragraph>
              所有 <Text code>/v1/**</Text> 接口都需要在请求头里带 API Key：
            </Paragraph>
            <CodeBlock code={`Authorization: Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx`} />
            <Paragraph>
              格式固定为 <Text code>sk-</Text> 加 32 位字符，<Text strong>Bearer 后面必须有一个空格</Text>。
            </Paragraph>
            <Alert
              type="warning"
              showIcon
              message="明文只在创建或轮换时返回一次"
              description="服务端只存哈希，无法反查。Key 泄漏时到「API Key」页点「轮换」，旧值立即失效。"
            />
          </Section>

          <Section id="agent" title="Agent 调用" icon={<CodeOutlined />}>
            <Endpoint method="POST" path="/v1/agents/{agentId}/run" />
            <Paragraph>同步调用：服务端把整段回答流聚合完，一次性返回 JSON。适合后端服务直接调用。</Paragraph>
            <ParamTable rows={runParams} />

            <Endpoint method="POST" path="/v1/agents/{agentId}/stream" />
            <Paragraph>
              流式调用：以 SSE 逐帧推送，首字延迟明显低于同步调用。请求体与 <Text code>/run</Text> 完全一致。
            </Paragraph>
            <CodeBlock
              caption="curl（-N 关闭缓冲，否则看不到流式效果）"
              code={`curl -N -X POST '${BASE_URL}/v1/agents/{agentId}/stream' \\
  -H "Authorization: Bearer sk-xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx" \\
  -H "Content-Type: application/json" \\
  -H "Accept: text/event-stream" \\
  -d '{"messages":[{"role":"user","content":"你们的退货政策是什么"}]}'`}
            />
          </Section>

          <Section id="sse" title="SSE 事件" icon={<ThunderboltOutlined />}>
            <Paragraph>
              流以 <Text code>start</Text> 开始、以 <Text code>done</Text> 或{' '}
              <Text code>error</Text> 结束。收到 <Text code>done</Text> 才算成功 ——
              上游超时是静默断连，不会有 error 帧。
            </Paragraph>
            <CodeBlock
              code={`event:start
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
data:{"messageId":null,"promptTokens":812,"completionTokens":156,"totalTokens":968,"ttftMs":320,"durationMs":2100}`}
            />
            <Table<ParamRow>
              columns={[
                { title: '事件', dataIndex: 'name', width: 130 },
                { title: '时机', dataIndex: 'type', width: 120 },
                { title: '说明', dataIndex: 'desc' }
              ]}
              dataSource={[
                { name: 'start', type: '首帧', required: '', desc: '链路已建立，带 traceId' },
                { name: 'token', type: '正文', required: '', desc: '增量文本，按序拼接即得完整回答。思维链不会出现在这里' },
                { name: 'tool_call', type: '工具', required: '', desc: '开始调用某个工具' },
                { name: 'tool_result', type: '工具', required: '', desc: '工具返回，按 toolCallId 与上一条配对' },
                { name: 'reference', type: '引用', required: '', desc: '命中的知识库片段' },
                { name: 'done', type: '结束', required: '', desc: '正常结束，带 token 用量与耗时' },
                { name: 'error', type: '结束', required: '', desc: '异常结束，data 里带 code 与 message' }
              ]}
              rowKey={(r) => r.name}
              pagination={false}
              size="small"
              bordered
            />
          </Section>

          <Section id="keys" title="API Key 管理" icon={<KeyOutlined />}>
            <Paragraph>Key 的生命周期完全由下面 6 个接口管理，明文只在创建与轮换时出现。</Paragraph>
            <Table<ParamRow>
              columns={[
                { title: '接口', dataIndex: 'name', width: 220 },
                { title: '动作', dataIndex: 'type', width: 100 },
                { title: '必填参数', dataIndex: 'required', width: 130 },
                { title: '说明', dataIndex: 'desc' }
              ]}
              dataSource={keyApiRows}
              rowKey={(r) => r.name}
              pagination={false}
              size="small"
              bordered
              style={{ marginBottom: 16 }}
            />
            <CodeBlock
              caption="创建时带 Idempotency-Key：网络超时重发不会多造一把 Key"
              code={`curl -X POST '${BASE_URL}/v1/api-keys' \\
  -H "Authorization: Bearer sk-..." \\
  -H "Content-Type: application/json" \\
  -H "Idempotency-Key: 6f1b9c2e-8a4d-4f6b-9c3e-2d1a0b7c5e4f" \\
  -d '{"name":"生产调用","qpsLimit":10,"dailyLimit":1000}'`}
            />
          </Section>

          <Section id="sdk" title="Java SDK" icon={<CodeOutlined />}>
            <CodeBlock
              caption="Maven"
              code={`<dependency>
  <groupId>com.minicoze</groupId>
  <artifactId>minicoze-sdk-java</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>`}
            />
            <CodeBlock
              caption="同步调用"
              code={`MinicozeClient client = MinicozeClient.builder()
        .baseUrl("${BASE_URL}")
        .apiKey(System.getenv("MINICOZE_API_KEY"))
        .build();

RunResponse resp = client.run("123", RunRequest.of("你们的退货政策是什么"));
System.out.println(resp.content());
System.out.println(resp.references().size() + " 条引用");`}
            />
            <CodeBlock
              caption="流式调用（7 个回调全是 default，只实现关心的那几个）"
              code={`client.stream("123", RunRequest.of("你好"), new StreamHandler() {
    @Override public void onDelta(JsonNode data) {
        System.out.print(data.path("delta").asText());
    }
    @Override public void onReference(JsonNode data) {
        System.out.println("\\n[引用] " + data.path("docName").asText());
    }
    @Override public void onError(JsonNode data) {
        System.err.println("失败 code=" + data.path("code").asInt());
    }
});`}
            />
            <Alert
              type="info"
              showIcon
              message="SDK 自带重试，但只对可重试错误生效"
              description="429 与 5xx 会按指数退避重试（默认 3 次），401 / 400 / 业务码错误不重试。可用 RetryPolicy.disabled() 关闭。"
            />
          </Section>

          <Section id="errors" title="错误码与限流" icon={<WarningOutlined />}>
            <Table<ParamRow>
              columns={[
                { title: 'code', dataIndex: 'name', width: 90 },
                { title: '含义', dataIndex: 'type', width: 150 },
                { title: 'HTTP', dataIndex: 'required', width: 90 },
                { title: '说明', dataIndex: 'desc' }
              ]}
              dataSource={errorRows}
              rowKey={(r) => r.name}
              pagination={false}
              size="small"
              bordered
              style={{ marginBottom: 16 }}
            />
            <Paragraph>
              限流分两层：<Text strong>每秒请求数（QPS）</Text> 与 <Text strong>每日调用量</Text>，
              都在创建 Key 时设置。超限返回 <Text code>429</Text> 并附带{' '}
              <Text code>Retry-After</Text> 头：
            </Paragraph>
            <CodeBlock
              code={`HTTP/1.1 429
Retry-After: 5587

{"code":42900,"message":"日调用量已用尽","data":null,"traceId":"..."}`}
            />
            <Paragraph type="secondary" style={{ marginBottom: 0 }}>
              QPS 超限时 Retry-After 为 1（1 秒后就有名额）；日配额用尽是距次日零点的秒数，此时立即重试没有意义。
            </Paragraph>
          </Section>
        </div>
      </div>
    </div>
  );
}

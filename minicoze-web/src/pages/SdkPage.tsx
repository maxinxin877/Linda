// minicoze-web/src/pages/SdkPage.tsx
// SDK 与示例：三语言 SDK 的安装、最小示例、能力对照。
//
// 这个页面原来只有一行 `export { default } from './ApiDocPage'` ——
// 那是一期为了不让历史书签 /app/sdk 变空白页做的转跳，内容是文档。
// 二期真的写了 Java / Python / Node.js 三个 SDK 之后，转跳到文档就不对了：
// 调用方点「SDK」是想拿可复制的代码，不是读接口说明。
//
// 与文档页的分工：文档页讲协议（参数、事件、错误码），这里讲怎么用 SDK。
// 代码片段全部与仓库里的实际签名对齐，改 SDK 时这里要同步。
import { useState } from 'react';
import { Button, Card, Space, Table, Tabs, Tag, Typography, theme } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { ApiOutlined, CodeOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router-dom';

const { Title, Paragraph, Text } = Typography;

/** 与 Java SDK 的 pom、Node 的 package.json、Python 的 __init__ 保持一致 */
const SDK_VERSION = '0.2.0';

/** 代码块：等宽字体 + 一键复制 */
function CodeBlock({ code }: { code: string }) {
  const { token } = theme.useToken();
  const [copied, setCopied] = useState(false);

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(code);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      // 非 https 或浏览器禁用剪贴板时静默失败
    }
  };

  return (
    <div style={{ position: 'relative', marginBottom: token.marginMD }}>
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
        onClick={() => void copy()}
        style={{ position: 'absolute', top: 8, right: 8 }}
      >
        {copied ? '已复制' : '复制'}
      </Button>
    </div>
  );
}

const JAVA_INSTALL = `<dependency>
  <groupId>com.minicoze</groupId>
  <artifactId>minicoze-sdk-java</artifactId>
  <version>0.2.0-SNAPSHOT</version>
</dependency>

# 仓库内使用：先装进本地仓库，demo 才能解析到坐标
cd sdk/java/minicoze-sdk-java && mvn install -DskipTests`;

const JAVA_RUN = `MinicozeClient client = MinicozeClient.builder()
    .baseUrl("http://localhost:8080/api")
    .apiKey(System.getenv("MINICOZE_API_KEY"))
    .build();

// 智能体由 API Key 的绑定关系决定，不用传 agentId
RunResponse resp = client.run(RunRequest.of("你们的退货政策是什么"));

System.out.println(resp.content());
System.out.println("token: " + resp.usage().totalTokens());
resp.references().forEach(r ->
        System.out.println("[" + r.score() + "] " + r.docName()));`;

const JAVA_STREAM = `// 7 个回调参数都是 JsonNode（原始帧载荷），按需覆盖
client.stream(RunRequest.of("你们的退货政策是什么"), new StreamHandler() {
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

const PY_INSTALL = `# 可编辑安装：任意目录都能 import，改 SDK 不用重装
pip install -e sdk/python/minicoze-sdk-python

# 需要 Python 3.8+；依赖只有 requests`;

const PY_RUN = `import os
from minicoze import MinicozeClient

client = MinicozeClient(
    base_url="http://localhost:8080/api",
    api_key=os.environ["MINICOZE_API_KEY"],
)

# 智能体由 API Key 的绑定关系决定，不用传 agent_id
resp = client.run([{"role": "user", "content": "你们的退货政策是什么"}])

# run() 返回完整信封 {code, message, data, traceId}，回答与引用都在 data 里
data = resp["data"]
print(data["content"])
for ref in data.get("references", []):
    print(f"[{ref['score']:.4f}] {ref['docName']}")`;

const PY_STREAM = `from minicoze import MinicozeClient, StreamHandler

class Printer(StreamHandler):
    def on_token(self, data):
        print(data["delta"], end="", flush=True)

    def on_reference(self, data):
        print(f"\\n[引用] {data['docName']}")

    def on_error(self, data):
        print(f"\\n失败 code={data['code']}")

client.stream([{"role": "user", "content": "你好"}], Printer())`;

const NODE_INSTALL = `# 还没发布到 npm，装仓库内的本地路径；需要 Node 18+（依赖原生 fetch）
npm install ./sdk/node/minicoze-sdk-node

# 从源码使用时要先构建，dist/ 不入库
cd sdk/node/minicoze-sdk-node && npm install && npm run build`;

const NODE_RUN = `import { MinicozeClient } from 'minicoze-sdk-node';

const client = new MinicozeClient(
  'http://localhost:8080/api',
  process.env.MINICOZE_API_KEY!
);

// 智能体由 API Key 的绑定关系决定，不用传 agentId
const res = await client.run([
  { role: 'user', content: '你们的退货政策是什么' }
]);

// run() 返回 { code, message, data, traceId }，回答与引用都在 data 里
console.log(res.data.content);
console.log('token:', res.data.usage?.totalTokens);
(res.data.references ?? []).forEach((r) =>
  console.log(\`[\${r.score.toFixed(4)}] \${r.docName}\`)
);`;

const NODE_STREAM = `await client.stream(
  [{ role: 'user', content: '你好' }],
  {
    onToken: (data) => process.stdout.write(data.delta),
    onReference: (data) => console.log(\`\\n[引用] \${data.docName}\`),
    onError: (data) => console.error(\`失败 code=\${data.code}\`)
  }
);`;

interface FeatureRow {
  feature: string;
  java: string;
  python: string;
  node: string;
}

const FEATURES: FeatureRow[] = [
  { feature: '同步调用', java: '✅', python: '✅', node: '✅' },
  { feature: '流式调用（SSE）', java: '✅', python: '✅', node: '✅' },
  { feature: '指数退避重试', java: '✅', python: '✅', node: '✅' },
  { feature: '流中断不重试（防重复内容）', java: '✅', python: '✅', node: '✅' },
  { feature: '自定义 traceId', java: '✅', python: '—', node: '—' },
  { feature: '运行时依赖', java: 'jackson', python: 'requests', node: '无（原生 fetch）' }
];

const FEATURE_COLUMNS: ColumnsType<FeatureRow> = [
  { title: '能力', dataIndex: 'feature', width: 240 },
  { title: 'Java', dataIndex: 'java', width: 110, align: 'center' },
  { title: 'Python', dataIndex: 'python', width: 110, align: 'center' },
  { title: 'Node.js', dataIndex: 'node', width: 110, align: 'center' }
];

/** 一个语言的完整面板：安装 + 同步 + 流式 */
function LangPanel({
  install,
  sync,
  stream
}: {
  install: string;
  sync: string;
  stream: string;
}) {
  return (
    <Space direction="vertical" size={4} style={{ width: '100%' }}>
      <Text strong>安装</Text>
      <CodeBlock code={install} />

      <Text strong>同步调用</Text>
      <CodeBlock code={sync} />

      <Text strong>流式调用</Text>
      <CodeBlock code={stream} />
    </Space>
  );
}

export default function SdkPage() {
  const { token } = theme.useToken();
  const navigate = useNavigate();

  return (
    <Space direction="vertical" size={token.marginLG} style={{ width: '100%' }}>
      <div>
        <Space align="center" size={8} style={{ marginBottom: 6 }}>
          <CodeOutlined style={{ fontSize: token.fontSizeHeading4, color: token.colorPrimary }} />
          <Title level={4} style={{ margin: 0 }}>
            SDK 与示例
          </Title>
          <Tag color="processing">v{SDK_VERSION}</Tag>
        </Space>
        <Paragraph type="secondary" style={{ marginBottom: 0 }}>
          三种语言能力对齐：同步与流式双模式、指数退避重试、连接中断检测。
          调用地址不带 agentId —— 智能体由 API Key 的绑定关系决定，换智能体只需换一把 Key。
        </Paragraph>
      </div>

      <Card size="small">
        <Tabs
          defaultActiveKey="java"
          items={[
            {
              key: 'java',
              label: 'Java',
              children: (
                <LangPanel install={JAVA_INSTALL} sync={JAVA_RUN} stream={JAVA_STREAM} />
              )
            },
            {
              key: 'python',
              label: 'Python',
              children: <LangPanel install={PY_INSTALL} sync={PY_RUN} stream={PY_STREAM} />
            },
            {
              key: 'node',
              label: 'Node.js',
              children: <LangPanel install={NODE_INSTALL} sync={NODE_RUN} stream={NODE_STREAM} />
            }
          ]}
        />
      </Card>

      <Card size="small" title="能力对照">
        <Table<FeatureRow>
          columns={FEATURE_COLUMNS}
          dataSource={FEATURES}
          rowKey={(r) => r.feature}
          pagination={false}
          size="small"
          bordered
        />
      </Card>

      <Card size="small" title="版本与变更">
        <Paragraph style={{ marginBottom: token.marginSM }}>
          当前统一版本 <Text code>v{SDK_VERSION}</Text>，三种语言版本号保持一致，
          对外能力与错误语义对齐同一套约定。变更明细见仓库{' '}
          <Text code>sdk/CHANGELOG.md</Text>。
        </Paragraph>
        <Paragraph type="secondary" style={{ marginBottom: 0, fontSize: token.fontSizeSM }}>
          带 agentId 的旧写法仍然可用（
          <Text code>{'{baseUrl}/v1/agents/{agentId}/run'}</Text>
          ），已上线的调用方不必改动；新接入建议用不带 ID 的地址。
        </Paragraph>
        <Paragraph type="secondary" style={{ marginBottom: 0, fontSize: token.fontSizeSM }}>
          Java 的 Maven 坐标版本是 <Text code>0.2.0-SNAPSHOT</Text>（只装本地仓库，未发布）；
          三个语言各有一个可直接运行的 demo 工程，在仓库 <Text code>sdk/demo/</Text> 下。
        </Paragraph>
      </Card>

      <Card size="small" title="想直接试？">
        <Space wrap>
          <Button type="primary" icon={<ApiOutlined />} onClick={() => navigate('/app/try')}>
            打开 API 试用
          </Button>
          <Button onClick={() => navigate('/app/docs')}>查看接口文档</Button>
          <Button onClick={() => navigate('/app/keys')}>管理 API Key</Button>
        </Space>
        <Paragraph type="secondary" style={{ marginTop: token.marginSM, marginBottom: 0, fontSize: token.fontSizeSM }}>
          「API 试用」页内置 HTTP 调试器，能填任意方法、路径、请求头与请求体，
          也能看到响应头与原样 SSE 帧。
        </Paragraph>
      </Card>
    </Space>
  );
}



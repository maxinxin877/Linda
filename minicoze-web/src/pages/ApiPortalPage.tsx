// minicoze-web/src/pages/ApiPortalPage.tsx
// 开放平台入口页：把文档、试用、SDK、Key 管理收在一个页面上。
//
// 为什么要有它：这几块原来散在侧边栏的不同菜单项里，调用方第一次进来
// 不知道该从哪开始。一个入口页给出「三步接入」的路径和每个资源的入口，
// 比在菜单里多两项更容易看懂。
import {
  ApiOutlined,
  CodeOutlined,
  ExperimentOutlined,
  KeyOutlined,
  ThunderboltOutlined
} from '@ant-design/icons';
import { Button, Card, Col, Row, Space, Tag, Typography, theme } from 'antd';
import { useNavigate } from 'react-router-dom';

const { Title, Paragraph, Text } = Typography;

interface PortalEntry {
  key: string;
  icon: React.ReactNode;
  title: string;
  desc: string;
  action: string;
  path: string;
  /** 主推的入口给个高亮标签 */
  badge?: string;
}

const ENTRIES: PortalEntry[] = [
  {
    key: 'docs',
    icon: <ApiOutlined />,
    title: 'API 文档',
    desc: '接口参数、返回结构、SSE 事件、错误码与限速规则，含 curl / Python / Node.js / Java 四种示例。',
    action: '查看文档',
    path: '/app/docs'
  },
  {
    key: 'try',
    icon: <ExperimentOutlined />,
    title: 'API 试用',
    desc: '平台内置的 HTTP 调试器：任意方法、路径、请求头与请求体，能看到响应头与原样 SSE 帧。',
    action: '打开调试器',
    path: '/app/try',
    badge: '内置调试'
  },
  {
    key: 'keys',
    icon: <KeyOutlined />,
    title: 'API Key 管理',
    desc: '创建、轮换、撤销 Key，设置每秒与每日调用上限。新建时绑定一个已发布的智能体。',
    action: '管理 Key',
    path: '/app/keys'
  },
  {
    key: 'sdk',
    icon: <CodeOutlined />,
    title: 'SDK 与示例',
    desc: 'Java / Python / Node.js 三种语言，同步与流式双模式，内置指数退避重试。',
    action: '查看 SDK',
    path: '/app/sdk'
  }
];

const STEPS = [
  { title: '创建 Key', desc: '在「API Key 管理」新建一把 Key，绑定一个已发布的智能体' },
  { title: '发起调用', desc: '请求 POST /v1/agents/run 或 /agents/stream，地址里不带 agentId' },
  { title: '查看用量', desc: '每次调用都会落账本，可按 Key 查看调用量与 token 消耗' }
];

export default function ApiPortalPage() {
  const { token } = theme.useToken();
  const navigate = useNavigate();

  return (
    <Space direction="vertical" size={token.marginLG} style={{ width: '100%' }}>
      {/* 标题 */}
      <div>
        <Space align="center" size={8} style={{ marginBottom: 6 }}>
          <ApiOutlined style={{ fontSize: token.fontSizeHeading4, color: token.colorPrimary }} />
          <Title level={4} style={{ margin: 0 }}>
            开放平台
          </Title>
        </Space>
        <Paragraph type="secondary" style={{ marginBottom: 0 }}>
          通过 HTTP 或 SDK 调用已发布的智能体，支持同步返回与流式输出，
          回答可带知识库引用与工具调用记录。
        </Paragraph>
      </div>

      {/* 三步接入 */}
      <Card size="small" title="三步接入">
        <Row gutter={[token.marginMD, token.marginMD]}>
          {STEPS.map((step, index) => (
            <Col xs={24} md={8} key={step.title}>
              <Space align="start" size={8}>
                <Tag
                  color={token.colorPrimary}
                  style={{
                    width: 22,
                    height: 22,
                    lineHeight: '22px',
                    textAlign: 'center',
                    borderRadius: 11,
                    padding: 0,
                    marginTop: 2
                  }}
                >
                  {index + 1}
                </Tag>
                <div>
                  <Text strong>{step.title}</Text>
                  <div>
                    <Text type="secondary" style={{ fontSize: token.fontSizeSM }}>
                      {step.desc}
                    </Text>
                  </div>
                </div>
              </Space>
            </Col>
          ))}
        </Row>
      </Card>

      {/* 四个入口 */}
      <Row gutter={[token.marginMD, token.marginMD]}>
        {ENTRIES.map((entry) => (
          <Col xs={24} md={12} key={entry.key}>
            <Card
              hoverable
              size="small"
              style={{ height: '100%' }}
              onClick={() => navigate(entry.path)}
            >
              <Space align="start" size={12} style={{ width: '100%' }}>
                <span
                  style={{
                    fontSize: token.fontSizeHeading3,
                    color: token.colorPrimary,
                    lineHeight: 1
                  }}
                >
                  {entry.icon}
                </span>
                <div style={{ flex: 1 }}>
                  <Space size={6} wrap>
                    <Text strong style={{ fontSize: token.fontSizeLG }}>
                      {entry.title}
                    </Text>
                    {entry.badge && <Tag color="processing">{entry.badge}</Tag>}
                  </Space>
                  <Paragraph
                    type="secondary"
                    style={{ margin: '4px 0 8px', fontSize: token.fontSizeSM }}
                  >
                    {entry.desc}
                  </Paragraph>
                  <Button
                    size="small"
                    type="link"
                    style={{ padding: 0 }}
                    icon={<ThunderboltOutlined />}
                    onClick={(e) => {
                      e.stopPropagation();
                      navigate(entry.path);
                    }}
                  >
                    {entry.action}
                  </Button>
                </div>
              </Space>
            </Card>
          </Col>
        ))}
      </Row>

      <Paragraph type="secondary" style={{ fontSize: token.fontSizeSM, marginBottom: 0 }}>
        调用凭据只以明文形式返回一次，服务端仅保存哈希，丢失后只能轮换。
      </Paragraph>
    </Space>
  );
}

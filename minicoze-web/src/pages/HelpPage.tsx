import { Typography, Card, Steps, Space, Button } from 'antd';
import { 
  DatabaseOutlined, 
  RobotOutlined, 
  MessageOutlined,
  QuestionCircleOutlined 
} from '@ant-design/icons';
import { Link } from 'react-router-dom';

const { Title, Paragraph, Text } = Typography;

const stepItems = [
    {
        title: <Text strong style={{ fontSize: 16 }}>第一步：准备知识（可选）</Text>,
        description: (
        <div style={{ marginTop: 8 }}>
            <Text type="secondary">去「知识库」页面创建一个新的知识库，并上传你的 PDF、Word 或 Markdown 文档。系统会自动帮你解析和切片。</Text>
            <br />
            <Link to="/app/knowledge">
            <Button type="link" size="small" style={{ padding: 0, marginTop: 8 }}>去创建知识库 →</Button>
            </Link>
        </div>
        ),
        icon: <DatabaseOutlined style={{ color: '#1e88e5' }} />,
    },
    {
        title: <Text strong style={{ fontSize: 16 }}>第二步：搭建智能体（Agent）</Text>,
        description: (
        <div style={{ marginTop: 8 }}>
            <Text type="secondary">去「Agent 搭建」页面，给你的 AI 取个名字，写下它的专属 Prompt（提示词），并挂载刚才创建的知识库或插件。</Text>
            <br />
            <Link to="/app/agents">
            <Button type="link" size="small" style={{ padding: 0, marginTop: 8 }}>去搭建agent →</Button>
            </Link>
        </div>
        ),
        icon: <RobotOutlined style={{ color: '#b37feb' }} />,
    },
    {
        title: <Text strong style={{ fontSize: 16 }}>第三步：开启对话测试</Text>,
        description: (
        <div style={{ marginTop: 8 }}>
            <Text type="secondary">去「对话」页面，选择你刚做好的 Agent，向它提问，看看它回答得怎么样！</Text>
            <br />
            <Link to="/app">
            <Button type="link" size="small" style={{ padding: 0, marginTop: 8 }}>去开始对话 →</Button>
            </Link>
        </div>
        ),
        icon: <MessageOutlined style={{ color: '#69c0ff' }} />,
    },
]


function HelpPage() {
  return (
    <div style={{ maxWidth: 900, margin: '0 auto' }}>
      {/* 页面标题区 */}
      <div style={{ marginBottom: 40 }}>
        <Title level={2} style={{ margin: 0 }}>
          <QuestionCircleOutlined style={{ color: '#1e88e5', marginRight: 12 }} />
          帮助与新手引导
        </Title>
        <Paragraph type="secondary" style={{ fontSize: 16, marginTop: 12 }}>
          欢迎使用 MiniCoze。只需简单的几步，即可打造属于你的专属 AI 智能体。
        </Paragraph>
      </div>

      {/* 核心引导：时间轴步骤条 */}
      <Card bordered={false} style={{ borderRadius: 16, padding: '20px 0' }}>
        <Steps
          direction="vertical"
          current={0}
          items={stepItems}
        />
      </Card>

      {/* 快捷入口按钮组 */}
      <div style={{ marginTop: 32, textAlign: 'center' }}>
        <Space size="large">
          <Link to="/app/home">
            <Button size="large" style={{ borderRadius: 8 }}>返回工作台</Button>
          </Link>
        </Space>
      </div>
    </div>
  );
}

export default HelpPage;

import { Typography, Row, Col, Card, Statistic, Button, List, Space, Tag } from 'antd';
import { 
  MessageOutlined, 
  DatabaseOutlined, 
  ApiOutlined, 
  ThunderboltOutlined,
  PlusOutlined,
  UploadOutlined,
  RightOutlined
} from '@ant-design/icons';
import { Link } from 'react-router-dom';
import HoverCard from '@/components/cssComponents/HoverCard';

const { Title, Paragraph, Text } = Typography;

function HomePage() {
  // 模拟的数据看板
  const stats = [
    { title: '总对话数', value: 128, suffix: '次', icon: <MessageOutlined />, color: '#ed9ac6', path:"/app" },
    { title: '知识库数量', value: 5, suffix: '个', icon: <DatabaseOutlined />, color: '#b37feb', path:"/app/knowledge" },
    { title: 'API 调用量', value: 1024, suffix: '次', icon: <ApiOutlined />, color: '#69c0ff', path:"/app/usage" },
    { title: 'Token 消耗', value: 45.6, suffix: 'K', icon: <ThunderboltOutlined />, color: '#95de64', path:"/app/usage" },
  ];

  // 模拟的最近活动数据
  const recentActivities = [
    { title: '创建了新的知识库「产品手册库」', time: '10 分钟前', type: '知识库' },
    { title: '上传了文档「需求说明书_v2.pdf」', time: '1 小时前', type: '文件' },
    { title: '与 Agent 进行了一次长对话', time: '3 小时前', type: '对话' },
    { title: '修改了检索测试参数', time: '昨天', type: '设置' },
  ];

  return (
    <div style={{ maxWidth: 1200, margin: '0 auto' }}>
      {/* 顶部欢迎语 */}
      <div style={{ marginBottom: 32 }}>
        <Title level={2} style={{ margin: 0 }}>早上好，欢迎回来 👋</Title>
        <Paragraph style={{ color: '#999', marginTop: 8 }}>今天也要努力和 AI 一起搭建好用的智能体哦。</Paragraph>
      </div>

       {/* 数据看板区 */}
      <Row gutter={[24, 24]} style={{ marginBottom: 32 }}>
        {stats.map((stat, index) => {
          // 1. 先把卡片的内部抽出来
          const cardInner = (
            <HoverCard >
              <div style={{ padding: '15px', textAlign: 'left' }}>
                <Statistic
                  title={<Text type="secondary">{stat.title}</Text>}
                  value={stat.value}
                  suffix={<span style={{ fontSize: 14, color: '#999', marginLeft: 4 }}>{stat.suffix}</span>}
                  prefix={<span style={{ color: stat.color, marginRight: 12, fontSize: 24 }}>{stat.icon}</span>}
                  valueStyle={{ color: '#333', fontWeight: 600, fontSize: 28 }}
                />
              </div>
            </HoverCard>
          );

          // 2. 返回时判断有没有 path
          return (
            <Col xs={24} sm={12} lg={6} key={index}>
              <Link to={stat.path}>{cardInner}</Link>
            </Col>
          );
        })}
      </Row>

      <Row gutter={[24, 24]}>
        {/* 左侧：快捷操作入口 */}
        <Col xs={24} lg={8}>
          <Card title="快捷操作" bordered={false} style={{ borderRadius: 16, height: '100%' }}>
            <Space direction="vertical" style={{ width: '100%' }} size="middle">
              <Link to="/app/agent">
                <Button block size="large" icon={<PlusOutlined />} style={{ height: 50, justifyContent: 'flex-start', borderRadius: 8 }}>
                  创建一个新 Agent
                </Button>
              </Link>
              <Link to="/app/knowledge">
                <Button block size="large" icon={<DatabaseOutlined />} style={{ height: 50, justifyContent: 'flex-start', borderRadius: 8 }}>
                  新建知识库
                </Button>
              </Link>
              <Link to="/app/knowledge/files">
                <Button block size="large" icon={<UploadOutlined />} style={{ height: 50, justifyContent: 'flex-start', borderRadius: 8 }}>
                  上传文件资源
                </Button>
              </Link>
            </Space>
          </Card>
        </Col>

        {/* 右侧：最近活动 */}
        <Col xs={24} lg={16}>
          <Card 
            title="最近活动" 
            bordered={false} 
            style={{ borderRadius: 16, height: '100%' }}
            extra={<Link to="/app/knowledge">查看全部 <RightOutlined style={{ fontSize: 10 }} /></Link>}
          >
            <List
              itemLayout="horizontal"
              dataSource={recentActivities}
              renderItem={(item) => (
                <List.Item>
                  <List.Item.Meta
                    title={<Text strong>{item.title}</Text>}
                    description={<Text type="secondary" style={{ fontSize: 12 }}>{item.time}</Text>}
                  />
                  <Tag color="default">{item.type}</Tag>
                </List.Item>
              )}
            />
          </Card>
        </Col>
      </Row>
    </div>
  );
}

export default HomePage;


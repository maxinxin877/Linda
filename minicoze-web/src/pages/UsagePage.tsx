import { Typography, Row, Col, Card, Statistic, Table, Tag, Tabs } from 'antd';
import { ApiOutlined, CheckCircleOutlined, ClockCircleOutlined, ThunderboltOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';

const { Title, Text } = Typography;

interface UsageRecord {
  key: string;
  time: string;
  type: string;
  tokens: number;
  status: '成功' | '失败';
}

function UsagePage() {
  // 顶部指标数据
  const metrics = [
    { title: '总调用量', value: 12345, suffix: '次', icon: <ApiOutlined />, color: '#1e88e5' },
    { title: '成功调用', value: 12300, suffix: '次', icon: <CheckCircleOutlined />, color: '#52c41a' },
    { title: 'Token 消耗', value: '45.6K', suffix: '', icon: <ThunderboltOutlined />, color: '#faad14' },
    { title: '平均耗时', value: 1.2, suffix: 's', icon: <ClockCircleOutlined />, color: '#69c0ff' },
  ];

  // 模拟的调用明细数据
  const mockDetails: UsageRecord[] = [
    { key: '1', time: '2026-10-31 10:00:00', type: '对话', tokens: 120, status: '成功' },
    { key: '2', time: '2026-10-31 09:45:00', type: '知识库检索', tokens: 45, status: '成功' },
    { key: '3', time: '2026-10-31 09:30:00', type: 'Agent 运行', tokens: 230, status: '失败' },
    { key: '4', time: '2026-10-31 09:15:00', type: '对话', tokens: 180, status: '成功' },
  ];

  // 表格列定义
  const columns: ColumnsType<UsageRecord> = [
    { title: '调用时间', dataIndex: 'time', key: 'time' },
    { title: '调用类型', dataIndex: 'type', key: 'type' },
    { title: 'Token 消耗', dataIndex: 'tokens', key: 'tokens' },
    { 
      title: '状态', 
      dataIndex: 'status', 
      key: 'status',
      render: (status) => (
        <Tag color={status === '成功' ? 'success' : 'error'}>{status}</Tag>
      )
    },
  ];

  return (
    <div style={{ maxWidth: 1200, margin: '0 auto' }}>
      <div style={{ marginBottom: 24 }}>
        <Title level={2} style={{ margin: 0 }}>用量统计</Title>
        <Text type="secondary">查看你的 API 调用和 Token 消耗情况</Text>
      </div>

      {/* 1. 顶部 4 个数据指标 */}
      <Row gutter={[24, 24]} style={{ marginBottom: 24 }}>
        {metrics.map((metric, index) => (
          <Col xs={24} sm={12} lg={6} key={index}>
            <Card bordered={false} style={{ borderRadius: 16 }}>
              <Statistic
                title={metric.title}
                value={metric.value}
                suffix={metric.suffix}
                prefix={<span style={{ color: metric.color, marginRight: 12, fontSize: 20 }}>{metric.icon}</span>}
                valueStyle={{ color: '#333', fontWeight: 600 }}
              />
            </Card>
          </Col>
        ))}
      </Row>

      {/* 2. 时间筛选 Tabs */}
      <Tabs 
        defaultActiveKey="7d" 
        items={[
          { key: '7d', label: '最近 7 天' },
          { key: '30d', label: '最近 30 天' },
          { key: 'month', label: '本月' },
        ]} 
        style={{ marginBottom: 16 }}
      />

      {/* 3. 图表占位区（如果你以后要接图表库，可以把这里替换掉） */}
      <Row gutter={[24, 24]} style={{ marginBottom: 24 }}>
        <Col xs={24} lg={16}>
          <Card title="每日调用趋势" bordered={false} style={{ borderRadius: 16, height: 300 }}>
             <div style={{ display: 'flex', height: '100%', alignItems: 'center', justifyContent: 'center', color: '#ccc' }}>
                📊 图表占位区域（待接入 @ant-design/charts）
             </div>
          </Card>
        </Col>
        <Col xs={24} lg={8}>
          <Card title="调用类型分布" bordered={false} style={{ borderRadius: 16, height: 300 }}>
             <div style={{ display: 'flex', height: '100%', alignItems: 'center', justifyContent: 'center', color: '#ccc' }}>
                🥧 饼图占位区域
             </div>
          </Card>
        </Col>
      </Row>

      {/* 4. 底部明细表格 */}
      <Card title="调用明细" bordered={false} style={{ borderRadius: 16 }}>
        <Table
          columns={columns}
          dataSource={mockDetails}
          pagination={{ pageSize: 10, showSizeChanger: false }}
        />
      </Card>
    </div>
  );
}

export default UsagePage;
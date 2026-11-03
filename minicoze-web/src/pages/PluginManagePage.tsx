import { useState } from 'react';
import { Typography, Row, Col, Card, Button, Tag, Space, Switch, message, Empty } from 'antd';
import { ApiOutlined, GlobalOutlined, CodeOutlined, PlusOutlined } from '@ant-design/icons';

const { Title, Text } = Typography;

interface PluginItem {
  id: string;
  name: string;
  description: string;
  type: 'api' | 'web' | 'code';
  enabled: boolean;
}

function PluginPage() {
  // 模拟的插件数据
  const [plugins, setPlugins] = useState<PluginItem[]>([
    { id: '1', name: '网页搜索', description: '允许 AI 搜索最新网页内容', type: 'web', enabled: true },
    { id: '2', name: '天气查询 API', description: '获取实时天气信息', type: 'api', enabled: false },
    { id: '3', name: '代码执行器', description: '在安全沙箱中执行 Python 代码', type: 'code', enabled: true },
  ]);

  // 切换启用/禁用状态（纯前端交互演示）
  const handleToggle = (id: string, checked: boolean) => {
    const newPlugins = plugins.map(p => p.id === id ? { ...p, enabled: checked } : p);
    setPlugins(newPlugins);
    message.success(checked ? '插件已启用' : '插件已禁用');
  };

  const renderTypeTag = (type: string) => {
    const map: Record<string, { color: string; text: string; icon: React.ReactNode }> = {
      api: { color: 'blue', text: 'API 服务', icon: <ApiOutlined /> },
      web: { color: 'purple', text: '网页搜索', icon: <GlobalOutlined /> },
      code: { color: 'orange', text: '代码执行', icon: <CodeOutlined /> },
    };
    return <Tag color={map[type]?.color}>{map[type]?.icon} {map[type]?.text}</Tag>;
  };

  return (
    <div style={{ maxWidth: 1200, margin: '0 auto' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 24 }}>
        <div>
          <Title level={2} style={{ margin: 0 }}>插件管理</Title>
          <Text type="secondary">管理 AI 可以调用的外部工具</Text>
        </div>
        <Button type="primary" icon={<PlusOutlined />} onClick={() => message.info('新建插件待开发')}>
          新建插件
        </Button>
      </div>

      {plugins.length === 0 ? (
        <Empty description="暂无插件" />
      ) : (
        <Row gutter={[24, 24]}>
          {plugins.map((plugin) => (
            <Col xs={24} sm={12} lg={8} key={plugin.id}>
              <Card 
                bordered={false} 
                style={{ borderRadius: 16 }}
                actions={[
                  <Space key="status">
                    <Text type="secondary">状态：</Text>
                    <Switch 
                      checked={plugin.enabled} 
                      onChange={(checked) => handleToggle(plugin.id, checked)} 
                    />
                  </Space>,
                  <Button key="config" type="link" onClick={() => message.info('配置待开发')}>配置</Button>
                ]}
              >
                <Card.Meta
                  title={<Text strong style={{ fontSize: 18 }}>{plugin.name}</Text>}
                  description={
                    <div style={{ marginTop: 8 }}>
                      <div style={{ marginBottom: 12 }}>{renderTypeTag(plugin.type)}</div>
                      <Text type="secondary">{plugin.description}</Text>
                    </div>
                  }
                />
              </Card>
            </Col>
          ))}
        </Row>
      )}
    </div>
  );
}

export default PluginPage;
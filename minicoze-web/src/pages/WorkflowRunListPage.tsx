import { Alert, Button, Typography } from 'antd';
import { useNavigate } from 'react-router-dom';

const { Title, Text } = Typography;

export default function WorkflowRunListPage() {
  const navigate = useNavigate();

  return (
    <div style={{ maxWidth: 900, margin: '0 auto' }}>
      <Title level={4} style={{ marginBottom: 4 }}>
        工作流运行记录
      </Title>
      <Text type="secondary">
        用于查看工作流自身的运行历史，与对话页链路列表相互独立。
      </Text>
      <Alert
        style={{ marginTop: 20 }}
        type="info"
        showIcon
        message="运行记录列表暂不可用"
        description="当前后端尚未提供工作流运行记录列表接口。本次仅接入按 runId 查询单次运行详情的现有接口，不调用对话链路接口，也不生成占位记录。"
      />
      <Button style={{ marginTop: 16 }} onClick={() => navigate('/app/workflow')}>
        返回工作流管理
      </Button>
    </div>
  );
}

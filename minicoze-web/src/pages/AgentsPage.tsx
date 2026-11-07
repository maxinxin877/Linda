import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button, Card, Input, List, Popconfirm, Segmented, Space, Tag, Tooltip, Typography, message } from 'antd';
import { DeleteOutlined } from '@ant-design/icons';
import { createAgent, deleteAgent, getAgents, type AgentItem } from '../api/agents';

export default function AgentsPage() {
  const [agents, setAgents] = useState<AgentItem[]>([]);
  const [agentName, setAgentName] = useState('');
  const [description, setDescription] = useState('');
  const [namePlaceholder, setNamePlaceholder] = useState('📚 公司制度问答助手');
  const [loading, setLoading] = useState(false);
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'PUBLISHED' | 'DRAFT'>('ALL');
  const navigate = useNavigate();
  const load = async () => {
    try {
      const data = await getAgents({ page: 1, pageSize: 20 });
      setAgents(data.items ?? []);
    } catch {
      /* interceptor displays errors */
    }
  };
  useEffect(() => {
    void load();
  }, []);
  useEffect(() => {
    if (agentName) return;
    const examples = ['📚 公司制度问答助手', '💬 客服回复助手', '🔎 知识库检索助手', '⚙️ 自动化工作流助手'];
    let index = 0;
    const timer = window.setInterval(() => {
      index = (index + 1) % examples.length;
      setNamePlaceholder(examples[index]);
    }, 3200);
    return () => window.clearInterval(timer);
  }, [agentName]);
  const createFromPrompt = async () => {
    const trimmedName = agentName.trim();
    if (!trimmedName) return;
    setLoading(true);
    try {
      const created = await createAgent({
        name: trimmedName,
        description: description.trim()
      });
      message.success('Agent 已创建，可以继续配置');
      setAgentName('');
      setDescription('');
      await load();
      navigate(`/app/agents/${created.id}/edit`);
    } finally {
      setLoading(false);
    }
  };
  const removeAgent = async (agentId: string) => {
    await deleteAgent(agentId);
    message.success('Agent 已删除');
    await load();
  };
  const filteredAgents = statusFilter === 'ALL'
    ? agents
    : agents.filter((item) => item.status === statusFilter);
  return (
    <div className="agent-studio">
      <div className="agent-hero agent-hero-animated">
        <Typography.Title level={1}>创建你的 AI 助手</Typography.Title>
        <Typography.Paragraph type="secondary">
          从一个想法开始，搭建你的专属智能体。
        </Typography.Paragraph>
        <div className="agent-composer">
          <label className="agent-create-label">Agent 名称 <span>*</span></label>
          <Input
            value={agentName}
            onChange={(event) => setAgentName(event.target.value)}
            placeholder={namePlaceholder}
            maxLength={100}
          />
          <label className="agent-create-label">功能描述</label>
          <Input.TextArea
            value={description}
            onChange={(event) => setDescription(event.target.value)}
            autoSize={{ minRows: 3, maxRows: 5 }}
            placeholder="描述这个智能体能帮助用户完成什么任务，例如：根据企业知识库回答关于公司制度的问题。"
            maxLength={500}
          />
          <div className="composer-footer">
            <Typography.Text type="secondary">创建后可以继续配置模型、Prompt、知识库和工作流 ✨</Typography.Text>
            <Button
              type="primary"
              shape="round"
              disabled={!agentName.trim()}
              loading={loading}
              onClick={() => void createFromPrompt()}
            >
              创建 Agent →
            </Button>
          </div>
        </div>
      </div>
      <div className="agent-recent">
        <div className="section-title">
          <Typography.Title level={4}>最近创建的 Agent</Typography.Title>
          <Space>
            <Segmented
              className="agent-status-filter"
              size="small"
              value={statusFilter}
              onChange={(value) => setStatusFilter(value as 'ALL' | 'PUBLISHED' | 'DRAFT')}
              options={[
                { label: '全部', value: 'ALL' },
                { label: '已发布', value: 'PUBLISHED' },
                { label: '草稿', value: 'DRAFT' }
              ]}
            />
            <Button type="link" onClick={() => void load()}>刷新</Button>
          </Space>
        </div>
        <List
          grid={{ gutter: 16, xs: 1, sm: 2, lg: 3 }}
          dataSource={filteredAgents}
          locale={{ emptyText: statusFilter === 'ALL' ? '还没有 Agent，先从上面的对话开始' : '没有符合条件的 Agent' }}
          renderItem={(item) => (
            <List.Item>
              <Card hoverable onClick={() => navigate(`/app/agents/${item.id}/edit`)}>
                <Space direction="vertical" size={4}>
                  <Typography.Text strong>{item.name}</Typography.Text>
                  <Typography.Text type="secondary" ellipsis>
                    {item.description || '暂无描述'}
                  </Typography.Text>
                  <Space style={{ width: '100%', justifyContent: 'space-between' }}>
                    <Tag color={item.status === 'PUBLISHED' ? 'green' : 'blue'}>{item.status}</Tag>
                    <span onClick={(event) => event.stopPropagation()}>
                      <Popconfirm title="确定删除这个 Agent 吗？" onConfirm={() => void removeAgent(item.id)}>
                        <Tooltip title="删除 Agent">
                          <Button type="text" danger icon={<DeleteOutlined />} aria-label="删除 Agent" />
                        </Tooltip>
                      </Popconfirm>
                    </span>
                  </Space>
                </Space>
              </Card>
            </List.Item>
          )}
        />
      </div>
    </div>
  );
}

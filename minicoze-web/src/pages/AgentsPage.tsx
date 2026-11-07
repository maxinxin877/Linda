import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button, Card, Input, List, Modal, Popover, Popconfirm, Space, Tag, Tooltip, Typography, message } from 'antd';
import { DeleteOutlined } from '@ant-design/icons';
import { createAgent, deleteAgent, getAgents, type AgentItem } from '../api/agents';

export default function AgentsPage() {
  const [agents, setAgents] = useState<AgentItem[]>([]);
  const [prompt, setPrompt] = useState('');
  const [loading, setLoading] = useState(false);
  const [open, setOpen] = useState(false);
  const [name, setName] = useState('');
  const [resourceOpen, setResourceOpen] = useState(false);
  const navigate = useNavigate();
  const placeholderText = '例如：帮我做一个公司制度问答助手，回答要简洁并引用相关条款';
  const [placeholder, setPlaceholder] = useState('');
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
    if (prompt) {
      setPlaceholder('');
      return;
    }
    let index = 0;
    let interval: number | undefined;
    let restart: number | undefined;
    const startTyping = () => {
      setPlaceholder('');
      index = 0;
      interval = window.setInterval(() => {
        index += 1;
        setPlaceholder(placeholderText.slice(0, index));
        if (index >= placeholderText.length) {
          window.clearInterval(interval);
          restart = window.setTimeout(startTyping, 5000);
        }
      }, 70);
    };
    startTyping();
    return () => {
      if (interval !== undefined) window.clearInterval(interval);
      if (restart !== undefined) window.clearTimeout(restart);
    };
  }, [prompt]);
  const createFromPrompt = async () => {
    const text = prompt.trim();
    if (!text) return;
    setLoading(true);
    try {
      const created = await createAgent({
        name: name.trim() || text.slice(0, 24),
        description: text
      });
      message.success('Agent 已创建，可以继续配置');
      setPrompt('');
      setName('');
      setOpen(false);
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
  const resourceContent = (
    <div className="resource-picker">
      <Typography.Text strong>选择要添加的资源</Typography.Text>
      <Typography.Paragraph type="secondary">创建 Agent 后可继续配置绑定</Typography.Paragraph>
      <Space direction="vertical" style={{ width: '100%' }}>
        <Button
          block
          onClick={() => {
            setResourceOpen(false);
            message.info('请先创建 Agent，再添加知识库');
          }}
        >
          知识库
        </Button>
        <Button
          block
          onClick={() => {
            setResourceOpen(false);
            message.info('请先创建 Agent，再添加插件');
          }}
        >
          插件
        </Button>
        <Button
          block
          onClick={() => {
            setResourceOpen(false);
            message.info('请先创建 Agent，再添加工作流');
          }}
        >
          工作流
        </Button>
      </Space>
    </div>
  );
  return (
    <div className="agent-studio">
      <div className="agent-hero">
        <Typography.Title level={1}>创建你的 AI 助手</Typography.Title>
        <Typography.Paragraph type="secondary">
          用一句话描述你想要的 Agent，之后再配置模型、知识库和工作流。
        </Typography.Paragraph>
        <div className="agent-composer">
          <div className="composer-label">Agent</div>
          <Input.TextArea
            value={prompt}
            onChange={(e) => setPrompt(e.target.value)}
            autoSize={{ minRows: 3, maxRows: 7 }}
            variant="borderless"
            placeholder={placeholder}
          />
          <div className="composer-footer">
            <Space>
              <Popover
                content={resourceContent}
                trigger="click"
                open={resourceOpen}
                onOpenChange={setResourceOpen}
                placement="bottomLeft"
              >
                <Button shape="round">＋ 添加资源</Button>
              </Popover>
              <Button
                shape="round"
                onClick={() => message.info('创建 Agent 后可在配置页设置模型参数')}
              >
                模型参数
              </Button>
            </Space>
            <Button
              type="primary"
              shape="round"
              disabled={!prompt.trim()}
              loading={loading}
              onClick={() => setOpen(true)}
            >
              创建 Agent
            </Button>
          </div>
        </div>
        <div className="agent-suggestions">
          <Tag onClick={() => setPrompt('帮我做一个公司制度问答助手')}>智能体</Tag>
          <Tag onClick={() => setPrompt('帮我设计一个自动化工作流助手')}>工作流</Tag>
          <Tag onClick={() => setPrompt('帮我做一个知识库检索助手')}>知识库</Tag>
        </div>
      </div>
      <div className="agent-recent">
        <div className="section-title">
          <Typography.Title level={4}>最近创建的 Agent</Typography.Title>
          <Button type="link" onClick={() => void load()}>
            刷新
          </Button>
        </div>
        <List
          grid={{ gutter: 16, xs: 1, sm: 2, lg: 3 }}
          dataSource={agents}
          locale={{ emptyText: '还没有 Agent，先从上面的对话开始' }}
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
      <Modal
        className="agent-create-modal"
        title="准备好创建了吗？"
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => void createFromPrompt()}
        okText="创建 Agent"
        cancelText="继续编辑"
        confirmLoading={loading}
      >
        <Typography.Paragraph type="secondary">
          我们会先创建基础配置，之后你可以继续完善模型和能力。
        </Typography.Paragraph>
        <Input
          value={name}
          onChange={(e) => setName(e.target.value)}
          placeholder="给 Agent 起个名字（可选）"
          maxLength={100}
        />
      </Modal>
    </div>
  );
}

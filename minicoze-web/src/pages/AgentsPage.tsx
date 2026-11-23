import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button, Card, Input, Popconfirm, Tag, Tooltip, Typography, message } from 'antd';
import { AppstoreOutlined, ArrowRightOutlined, DeleteOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { createAgent, deleteAgent, getAgents, type AgentItem } from '../api/agents';

export default function AgentsPage() {
  const [agents, setAgents] = useState<AgentItem[]>([]);
  const [agentName, setAgentName] = useState('');
  const [description, setDescription] = useState('');
  const [namePlaceholder, setNamePlaceholder] = useState('公司制度问答助手');
  const [loading, setLoading] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [searchInput, setSearchInput] = useState('');
  const [searchKeyword, setSearchKeyword] = useState('');
  const searchTimerRef = useRef<number>();
  const isComposingRef = useRef(false);
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'PUBLISHED' | 'DRAFT'>('ALL');
  const filterRef = useRef<HTMLDivElement>(null);
  const tabRefs = useRef<Record<string, HTMLButtonElement | null>>({});
  const [indicator, setIndicator] = useState({ left: 0, width: 0 });
  const navigate = useNavigate();
  const load = async () => {
    setRefreshing(true);
    try {
      const data = await getAgents({ page: 1, pageSize: 20 });
      setAgents(data.items ?? []);
    } catch {
      /* interceptor displays errors */
    } finally {
      setRefreshing(false);
    }
  };
  useEffect(() => {
    void load();
  }, []);
  useEffect(() => () => {
    if (searchTimerRef.current !== undefined) window.clearTimeout(searchTimerRef.current);
  }, []);
  const applySearch = (value: string) => {
    const keyword = value.trim();
    if (searchTimerRef.current !== undefined) window.clearTimeout(searchTimerRef.current);
    setSearchKeyword(keyword);
  };
  const scheduleSearch = (value: string) => {
    if (searchTimerRef.current !== undefined) window.clearTimeout(searchTimerRef.current);
    const keyword = value.trim();
    if (!keyword) {
      setSearchKeyword('');
      return;
    }
    searchTimerRef.current = window.setTimeout(() => {
      setSearchKeyword(keyword);
      searchTimerRef.current = undefined;
    }, 300);
  };
  useLayoutEffect(() => {
    const updateIndicator = () => {
      const container = filterRef.current;
      const tab = tabRefs.current[statusFilter];
      if (!container || !tab) return;
      const containerRect = container.getBoundingClientRect();
      const tabRect = tab.getBoundingClientRect();
      setIndicator({ left: tabRect.left - containerRect.left, width: tabRect.width });
    };
    updateIndicator();
    const observer = new ResizeObserver(updateIndicator);
    if (filterRef.current) observer.observe(filterRef.current);
    return () => observer.disconnect();
  }, [statusFilter]);
  useEffect(() => {
    if (agentName) return;
    const examples = ['公司制度问答助手', '客服回复助手', '知识库检索助手', '自动化工作流助手'];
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
  const filteredAgents = useMemo(() => {
    const keyword = searchKeyword.toLocaleLowerCase();
    return agents.filter((item) => {
      const matchesStatus = statusFilter === 'ALL' || item.status === statusFilter;
      const matchesName = !keyword || (item.name ?? '').toLocaleLowerCase().includes(keyword);
      return matchesStatus && matchesName;
    });
  }, [agents, searchKeyword, statusFilter]);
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
            <Typography.Text type="secondary">创建后可以继续配置模型、Prompt、知识库和工作流</Typography.Text>
            <Button
              type="primary"
              shape="round"
              disabled={!agentName.trim()}
              loading={loading}
              onClick={() => void createFromPrompt()}
            >
              创建 Agent <span className="agent-create-arrow" aria-hidden="true">→</span>
            </Button>
          </div>
        </div>
      </div>
      <div className="agent-recent">
        <div className="section-title">
          <Typography.Title level={4}>最近创建的 Agent</Typography.Title>
          <div className="agent-recent-tools">
            <Input
              className="agent-search-field"
              allowClear
              prefix={<SearchOutlined />}
              value={searchInput}
              onChange={(event) => {
                const value = event.target.value;
                setSearchInput(value);
                if (!isComposingRef.current) scheduleSearch(value);
              }}
              onCompositionStart={() => {
                isComposingRef.current = true;
                if (searchTimerRef.current !== undefined) window.clearTimeout(searchTimerRef.current);
              }}
              onCompositionEnd={(event) => {
                isComposingRef.current = false;
                const value = event.currentTarget.value;
                setSearchInput(value);
                scheduleSearch(value);
              }}
              onPressEnter={(event) => {
                const nativeEvent = event.nativeEvent as KeyboardEvent;
                if (isComposingRef.current || nativeEvent.isComposing || nativeEvent.keyCode === 229) return;
                applySearch(searchInput);
              }}
              onClear={() => {
                setSearchInput('');
                applySearch('');
              }}
              placeholder="搜索 Agent 名称"
              aria-label="按 Agent 名称搜索"
            />
            <div className="agent-status-tabs" ref={filterRef} role="tablist" aria-label="Agent 状态筛选">
              {[
                { label: '全部', value: 'ALL' as const },
                { label: '已发布', value: 'PUBLISHED' as const },
                { label: '草稿', value: 'DRAFT' as const }
              ].map((tab) => (
                <button
                  key={tab.value}
                  ref={(node) => { tabRefs.current[tab.value] = node; }}
                  className={`agent-status-tab${statusFilter === tab.value ? ' is-active' : ''}`}
                  type="button"
                  role="tab"
                  aria-selected={statusFilter === tab.value}
                  onClick={() => setStatusFilter(tab.value)}
                >
                  {tab.label}
                </button>
              ))}
              <span className="agent-status-indicator" style={{ transform: `translateX(${indicator.left}px)`, width: indicator.width }} />
            </div>
            <Tooltip title="刷新列表">
              <Button className={`agent-refresh-button${refreshing ? ' is-refreshing' : ''}`} type="text" icon={<ReloadOutlined />} loading={refreshing} onClick={() => void load()} aria-label="刷新列表" />
            </Tooltip>
          </div>
        </div>
        {filteredAgents.length > 0 ? (
          <div className="agent-card-grid">
            {filteredAgents.map((item) => (
              <Card className="agent-card" hoverable key={item.id} onClick={() => navigate(`/app/agents/${item.id}/edit`)}>
                <div className="agent-card-main">
                  <div className="agent-card-title-row">
                    <span className="agent-card-icon"><AppstoreOutlined /></span>
                    <Tooltip title={item.name}>
                      <Typography.Text className="agent-card-name" ellipsis>{item.name}</Typography.Text>
                    </Tooltip>
                    <ArrowRightOutlined className="agent-card-open-icon" aria-hidden="true" />
                  </div>
                  <Typography.Paragraph className="agent-card-description">
                    {item.description || '暂无描述'}
                  </Typography.Paragraph>
                  <div className="agent-card-footer">
                    <Tag className={`agent-card-status agent-card-status-${item.status.toLowerCase()}`}>
                      {item.status === 'PUBLISHED' ? '已发布' : '草稿'}
                    </Tag>
                    <span onClick={(event) => event.stopPropagation()}>
                      <Popconfirm title="确定删除这个 Agent 吗？" onConfirm={() => void removeAgent(item.id)}>
                        <Tooltip title="删除 Agent">
                          <Button className="agent-card-delete" type="text" icon={<DeleteOutlined />} aria-label="删除 Agent" />
                        </Tooltip>
                      </Popconfirm>
                    </span>
                  </div>
                </div>
              </Card>
            ))}
          </div>
        ) : agents.length === 0 ? (
            <div className="agent-list-empty">
              {statusFilter === 'ALL' ? '还没有 Agent，先从上面的创建区域开始' : '没有符合条件的 Agent'}
            </div>
        ) : (
          <div className="agent-list-empty agent-search-empty">
            <SearchOutlined />
            <strong>没有找到符合条件的 Agent</strong>
            <span>请尝试修改名称关键词或切换状态筛选。</span>
          </div>
        )}
      </div>
    </div>
  );
}

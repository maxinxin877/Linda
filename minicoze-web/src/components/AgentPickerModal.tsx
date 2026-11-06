import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, Button, Empty, Input, Modal, Spin } from 'antd';
import { getAgents, type AgentItem } from '../api/agents';

type AgentPickerModalProps = {
  open: boolean;
  mockAgents?: readonly AgentItem[];
  onCancel: () => void;
  onConfirm: (agent: AgentItem) => void;
};

export default function AgentPickerModal({
  open,
  mockAgents,
  onCancel,
  onConfirm
}: AgentPickerModalProps) {
  const [agents, setAgents] = useState<AgentItem[]>([]);
  const [query, setQuery] = useState('');
  const [selectedAgentId, setSelectedAgentId] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const loadedForOpenRef = useRef(false);
  const normalizedQuery = query.trim().toLowerCase();
  const filteredAgents = agents.filter((agent) =>
    agent.name.toLowerCase().includes(normalizedQuery)
  );
  const selectedAgent = agents.find((agent) => agent.id === selectedAgentId) ?? null;

  const loadAgents = useCallback(async (): Promise<void> => {
    if (mockAgents) {
      setAgents([...mockAgents]);
      setLoadError(null);
      setLoading(false);
      return;
    }

    setLoading(true);
    setLoadError(null);

    try {
      const response = await getAgents();
      setAgents(response.items);
    } catch (requestError) {
      setAgents([]);
      setLoadError(requestError instanceof Error ? requestError.message : 'Agent 列表加载失败');
    } finally {
      setLoading(false);
    }
  }, [mockAgents]);

  useEffect(() => {
    if (!open) {
      loadedForOpenRef.current = false;
      return;
    }

    if (loadedForOpenRef.current) return;

    loadedForOpenRef.current = true;
    setQuery('');
    setSelectedAgentId(null);
    void loadAgents();
  }, [loadAgents, open]);

  const resetPicker = (): void => {
    setQuery('');
    setSelectedAgentId(null);
  };

  const handleCancel = (): void => {
    resetPicker();
    onCancel();
  };

  const handleConfirm = (): void => {
    if (!selectedAgent) return;

    onConfirm(selectedAgent);
    resetPicker();
  };

  return (
    <Modal
      className="agent-picker-modal"
      title="选择智能体"
      open={open}
      centered
      width={560}
      onCancel={handleCancel}
      footer={[
        <Button key="cancel" onClick={handleCancel}>
          取消
        </Button>,
        <Button
          key="confirm"
          type="primary"
          className="agent-picker__confirm"
          disabled={!selectedAgent || loading || Boolean(loadError)}
          onClick={handleConfirm}
        >
          开始对话
        </Button>
      ]}
    >
      <div className="agent-picker">
        <Input
          className="agent-picker__search"
          value={query}
          allowClear
          autoFocus
          aria-label="按 Agent 名称搜索"
          placeholder="按 Agent 名称搜索"
          onChange={(event) => setQuery(event.target.value)}
        />

        <div className="agent-picker__list" role="listbox" aria-label="可选择的 Agent">
          {loading ? (
            <div className="agent-picker__state">
              <Spin size="small" />
              <span>正在加载 Agent...</span>
            </div>
          ) : loadError ? (
            <Alert
              type="error"
              showIcon
              message="Agent 列表加载失败"
              description={loadError}
              action={
                <Button size="small" onClick={() => void loadAgents()}>
                  重试
                </Button>
              }
            />
          ) : agents.length === 0 ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无已发布的 Agent" />
          ) : filteredAgents.length === 0 ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有匹配的 Agent" />
          ) : (
            filteredAgents.map((agent) => {
              const selected = agent.id === selectedAgentId;
              const description = agent.description?.trim();

              return (
                <button
                  key={agent.id}
                  type="button"
                  role="option"
                  aria-selected={selected}
                  className={`agent-picker__item ${selected ? 'agent-picker__item--selected' : ''}`}
                  onClick={() => setSelectedAgentId(agent.id)}
                >
                  <span className="agent-picker__content">
                    <strong>{agent.name}</strong>
                    {description ? <span>{description}</span> : null}
                  </span>
                  <span className="agent-picker__check" aria-hidden="true">
                    {selected ? '✓' : ''}
                  </span>
                </button>
              );
            })
          )}
        </div>
      </div>
    </Modal>
  );
}

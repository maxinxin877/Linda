import { useEffect, useMemo, useState } from "react";
import {
  ApartmentOutlined,
  ArrowRightOutlined,
  PlusOutlined,
} from "@ant-design/icons";
import { Button, Card, Input, Modal, Space, Tag, Typography } from "antd";
import { createWorkflow, listWorkflows } from "../../api/workflow";
import EmptyState from "../status/EmptyState";
import ErrorState from "../status/ErrorState";
import ErrorToast from "../status/ErrorToast";
import LoadingState from "../status/LoadingState";
import type {
  WorkflowDefinition,
  WorkflowNodeType,
  WorkflowSummary,
} from "../../types/workflow";
import {
  createDefaultWorkflowDefinition,
  generateWorkflowCode,
} from "../../utils/workflowSerializer";
import "../../styles/workflow/list.css";

type WorkflowListProps = {
  onOpenWorkflow: (workflowId: string) => void;
  standalone?: boolean;
};

const { Paragraph, Title } = Typography;

/** 工作流描述的最大长度：输入、粘贴、历史数据统一截断到 500 */
const WORKFLOW_DESCRIPTION_MAX = 500;

const nodeLabels: Record<WorkflowNodeType, string> = {
  start: "开始",
  llm: "大模型",
  knowledge: "知识库",
  plugin: "插件",
  condition: "条件判断",
  http: "HTTP",
  assign: "变量赋值",
  loop: "循环",
  end: "结束",
};

function getNodeStats(definition?: WorkflowDefinition) {
  if (!definition) {
    return [];
  }

  const counts = definition.nodes.reduce<
    Partial<Record<WorkflowNodeType, number>>
  >(
    (current, node) => ({
      ...current,
      [node.type]: (current[node.type] ?? 0) + 1,
    }),
    {},
  );

  return (Object.keys(counts) as WorkflowNodeType[]).map((type) => ({
    type,
    label: nodeLabels[type],
    count: counts[type] ?? 0,
  }));
}

export default function WorkflowList({
  onOpenWorkflow,
  standalone = false,
}: WorkflowListProps) {
  const [workflows, setWorkflows] = useState<WorkflowSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [reloadKey, setReloadKey] = useState(0);
  const [createOpen, setCreateOpen] = useState(false);
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [creating, setCreating] = useState(false);
  const [createError, setCreateError] = useState("");
  const [search, setSearch] = useState("");

  useEffect(() => {
    let active = true;

    setLoading(true);
    setError("");

    listWorkflows()
      .then((data) => {
        if (active) {
          setWorkflows(data.list);
        }
      })
      .catch((requestError: unknown) => {
        if (active) {
          setError(
            requestError instanceof Error
              ? requestError.message
              : "工作流列表加载失败",
          );
        }
      })
      .finally(() => {
        if (active) {
          setLoading(false);
        }
      });

    return () => {
      active = false;
    };
  }, [reloadKey]);

  const closeCreateDialog = () => {
    if (creating) {
      return;
    }

    setCreateOpen(false);
    setCreateError("");
  };

  const filteredWorkflows = useMemo(() => {
    const keyword = search.trim().toLowerCase();
    if (!keyword) return workflows;
    return workflows.filter((workflow) =>
      workflow.name.toLowerCase().includes(keyword),
    );
  }, [search, workflows]);

  const handleCreate = async () => {
    if (creating) {
      return;
    }

    const normalizedName = name.trim();

    if (!normalizedName) {
      setCreateError("请输入工作流名称");
      return;
    }

    setCreating(true);
    setCreateError("");

    try {
      const workflow = await createWorkflow({
        name: normalizedName,
        code: generateWorkflowCode(),
        description: description.trim().slice(0, WORKFLOW_DESCRIPTION_MAX),
        definition: createDefaultWorkflowDefinition(),
      });

      setCreating(false);
      onOpenWorkflow(workflow.workflowId);
    } catch (requestError) {
      setCreateError(
        requestError instanceof Error ? requestError.message : "创建工作流失败",
      );
      setCreating(false);
    }
  };

  return (
    <div
      className={`workflow-list-page${
        standalone ? " workflow-list-page--standalone" : ""
      }`}
    >
      {standalone && (
        <header className="workflow-list-nav">
          <span className="workflow-list-nav__mark">M</span>
          <span className="workflow-list-nav__product">LingDa</span>
          <span className="workflow-list-nav__section">工作流</span>
        </header>
      )}

      <main className="workflow-list-main">
        <div className="workflow-list-heading">
          <div>
            <Title level={2}>工作流</Title>
            <Paragraph>
              用可视化画布把检索、模型、代码与条件判断编排成可复用的任务流
            </Paragraph>
          </div>
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => setCreateOpen(true)}
          >
            创建工作流
          </Button>
        </div>

        {!loading && !error && workflows.length > 0 && (
          <div className="workflow-list-search">
            <Input
              value={search}
              allowClear
              placeholder="搜索工作流名称"
              onChange={(event) => setSearch(event.target.value)}
            />
          </div>
        )}

        {loading && <LoadingState mode="card" />}

        {!loading && error && (
          <ErrorState
            type="network"
            title="工作流列表加载失败"
            description={error}
            onRetry={() => setReloadKey((key) => key + 1)}
          />
        )}

        {!loading && !error && workflows.length === 0 && (
          <EmptyState
            type="custom"
            title="暂无工作流"
            description="创建一个工作流开始编排任务"
            action={
              <Button
                type="primary"
                icon={<PlusOutlined />}
                onClick={() => setCreateOpen(true)}
              >
                创建工作流
              </Button>
            }
          />
        )}

        {!loading && !error && workflows.length > 0 && filteredWorkflows.length === 0 && (
          <EmptyState
            type="custom"
            title="没有匹配的工作流"
            description={`未找到名称包含“${search.trim()}”的工作流`}
          />
        )}

        {!loading && !error && filteredWorkflows.length > 0 && (
          <div className="workflow-card-list">
            {filteredWorkflows.map((workflow) => {
              const stats = getNodeStats(workflow.definition);

              return (
                <Card
                  hoverable
                  className="workflow-card"
                  key={workflow.workflowId}
                  role="button"
                  tabIndex={0}
                  onClick={() => onOpenWorkflow(workflow.workflowId)}
                  onKeyDown={(event) => {
                    if (event.key === "Enter" || event.key === " ") {
                      event.preventDefault();
                      onOpenWorkflow(workflow.workflowId);
                    }
                  }}
                >
                  <div className="workflow-card__inner">
                    <span className="workflow-card__icon" aria-hidden="true">
                      <ApartmentOutlined />
                    </span>
                    <span className="workflow-card__content">
                      <Title level={4}>{workflow.name}</Title>
                      <Paragraph>
                        {workflow.description || "暂无描述"}
                      </Paragraph>
                      {stats.length > 0 && (
                        <Space size={[6, 6]} wrap>
                          {stats.map((stat) => (
                            <Tag key={stat.type} color="blue">
                              {nodeLabels[stat.type] ?? stat.type} ×{stat.count}
                            </Tag>
                          ))}
                        </Space>
                      )}
                    </span>
                    <ArrowRightOutlined className="workflow-card__arrow" />
                  </div>
                </Card>
              );
            })}
          </div>
        )}
      </main>

      <Modal
        open={createOpen}
        title="创建工作流"
        onCancel={closeCreateDialog}
        closable={!creating}
        keyboard={!creating}
        maskClosable={!creating}
        footer={[
          <Button key="cancel" onClick={closeCreateDialog} disabled={creating}>
            取消
          </Button>,
          <Button
            key="create"
            type="primary"
            loading={creating}
            onClick={handleCreate}
          >
            创建
          </Button>,
        ]}
      >
        <div className="workflow-create-form">
          <label htmlFor="workflow-name">工作流名称</label>
          <Input
            id="workflow-name"
            value={name}
            onChange={(event) => setName(event.target.value)}
            placeholder="请输入工作流名称"
            autoFocus
          />

          <label htmlFor="workflow-description">工作流描述</label>
          <Input.TextArea
            id="workflow-description"
            value={description}
            maxLength={WORKFLOW_DESCRIPTION_MAX}
            onChange={(event) => setDescription(event.target.value)}
            placeholder="可选"
            autoSize={{ minRows: 3, maxRows: 6 }}
          />
        </div>
      </Modal>

      {createError && (
        <ErrorToast
          message={createError}
          onDismiss={() => setCreateError("")}
        />
      )}
    </div>
  );
}

// minicoze-web/src/pages/agentEval/ExperimentCreatePage.tsx
import { useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Alert, Button, Form, Input, Select, Space, Spin, Tag, Tooltip, Typography } from 'antd';
import { ArrowLeftOutlined, CopyOutlined, RobotOutlined } from '@ant-design/icons';
import { getPublishedAgents } from '../../api/agents';
import type { AgentItem } from '../../api/agents';
import { getDataset, listDatasets, listEvaluators, startExperiment } from '../../api/agentEval';
import type { DatasetItemVO, DatasetVO, EvaluatorVO, StartExperimentRequest } from '../../types/agentEval';
import { ErrorState } from '../../components/status';
import { errorTextOf } from '../../utils/errorType';
import { showSuccess } from '../../utils/message';
import './ExperimentCreatePage.css';

const { Title, Text } = Typography;

interface FormValues {
  name?: string;
  datasetId: string;
  agentId: string;
  evaluatorIds: string[];
  caseId?: string;
}

const shortenId = (value: string) => value.length > 18 ? `${value.slice(0, 8)}…${value.slice(-6)}` : value;

/**
 * 发起一次评测实验：评测集 + 已发布智能体 + 至少一个评估器。
 *
 * 三条前置都由后端校验，前端先挡掉能挡的，省一次往返：
 * - 智能体只列 PUBLISHED（没发布的没有可运行版本，后端会 40400）；
 * - 评测集只列条目数 > 0 的（空集后端 40000）；
 * - 评估器至少选一个。
 */
export default function ExperimentCreatePage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const presetAgentId = searchParams.get('agentId') ?? '';
  const presetPublishedVersionId = searchParams.get('publishedVersionId') ?? '';
  const [form] = Form.useForm<FormValues>();

  const [datasets, setDatasets] = useState<DatasetVO[]>([]);
  const [agents, setAgents] = useState<AgentItem[]>([]);
  const [evaluators, setEvaluators] = useState<EvaluatorVO[]>([]);
  const [caseItems, setCaseItems] = useState<DatasetItemVO[]>([]);
  const [caseLoading, setCaseLoading] = useState(false);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<unknown>(null);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const [runScope, setRunScope] = useState<'all' | 'single'>('all');
  const selectedDatasetId = Form.useWatch('datasetId', form);
  const selectedAgentId = Form.useWatch('agentId', form);

  const presetAgent = agents.find((item) => item.id === presetAgentId);
  const selectedDataset = datasets.find((item) => item.id === selectedDatasetId);
  const selectedAgent = agents.find((item) => item.id === selectedAgentId);

  useEffect(() => {
    let ignore = false;
    Promise.all([
      listDatasets({ page: 1, pageSize: 100 }, { silent: true }),
      getPublishedAgents(),
      listEvaluators({ page: 1, pageSize: 100 }, { silent: true })
    ])
      .then(([datasetData, agentData, evaluatorData]) => {
        if (ignore) return;
        setDatasets((datasetData.list ?? []).filter((item) => item.itemCount > 0));
        setAgents(agentData.items ?? []);
        setEvaluators(evaluatorData.list ?? []);
        if (presetAgentId) form.setFieldValue('agentId', presetAgentId);
      })
      .catch((error: unknown) => {
        if (!ignore) setLoadError(error);
      })
      .finally(() => {
        if (!ignore) setLoading(false);
      });
    return () => {
      ignore = true;
    };
  }, []);

  const submit = async () => {
    const values = await form.validateFields();
    setFailure(null);
    setSubmitting(true);
    try {
      const body: StartExperimentRequest = {
        datasetId: values.datasetId,
        agentId: values.agentId,
        ...(values.agentId === presetAgentId && presetPublishedVersionId
          ? { publishedVersionId: presetPublishedVersionId }
          : {}),
        ...(runScope === 'single' && values.caseId ? { caseId: values.caseId } : {}),
        evaluatorIds: values.evaluatorIds,
        ...(values.name?.trim() ? { name: values.name.trim() } : {})
      };
      const created = await startExperiment(body);
      showSuccess('评测已开始，正在执行');
      navigate(`/app/eval/experiments/${created.experimentId}`, { replace: true });
    } catch (error: unknown) {
      setFailure(errorTextOf(error, '发起评测失败'));
    } finally {
      setSubmitting(false);
    }
  };

  let content: React.ReactNode;
  if (loading) {
    content = <Spin tip="加载可选项…" style={{ display: 'block', padding: 40, textAlign: 'center' }} />;
  } else if (loadError) {
    content = (
      <ErrorState
        type="network"
        description="选项加载失败，请确认后端服务已启动后重试"
        onRetry={() => window.location.reload()}
      />
    );
  } else {
    content = (
      <Form
        form={form}
        layout="vertical"
        className="agent-eval-create-form"
        onValuesChange={(changed) => {
          if (changed.datasetId !== undefined) {
            setCaseItems([]);
            form.setFieldValue('caseId', undefined);
          }
        }}
      >
        <div className="agent-eval-object-section">
          <Text className="agent-eval-object-label">评测对象</Text>
          {presetAgentId && presetPublishedVersionId ? (
            <div className="agent-eval-object-content">
              <RobotOutlined className="agent-eval-object-icon" />
              <div className="agent-eval-object-main">
                <Space size={8} wrap><Text className="agent-eval-object-name">{presetAgent?.name ?? '当前 Agent'}</Text><Tag color="success">已发布</Tag><Tag color="blue">已锁定</Tag></Space>
                <div className="agent-eval-version-row"><Text type="secondary" className="agent-eval-version">发布版本：{shortenId(presetPublishedVersionId)}</Text><Tooltip title={presetPublishedVersionId}><Button type="link" size="small" icon={<CopyOutlined />} onClick={() => void navigator.clipboard?.writeText(presetPublishedVersionId)}>复制 ID</Button></Tooltip></div>
                <Text type="secondary" className="agent-eval-object-note">使用固定发布版本，草稿修改不影响本次评测</Text>
              </div>
            </div>
          ) : (
            <>
              <Form.Item name="agentId" rules={[{ required: true, message: '请选择智能体' }]} noStyle>
                <Select showSearch optionFilterProp="label" placeholder="选择要评测的已发布 Agent" options={agents.map((item) => ({ value: item.id, label: item.name }))} notFoundContent="没有已发布的智能体，先去发布一个" />
              </Form.Item>
              {selectedAgent?.publishedVersionId && (
                <div className="agent-eval-object-selected-meta">
                  <RobotOutlined className="agent-eval-object-icon" />
                  <div className="agent-eval-object-main">
                    <Space size={8} wrap><Tooltip title={selectedAgent.name}><Text className="agent-eval-object-name" ellipsis>{selectedAgent.name}</Text></Tooltip><Tag color="success">已发布</Tag></Space>
                    <div className="agent-eval-version-row"><Text type="secondary" className="agent-eval-version">发布版本：{shortenId(selectedAgent.publishedVersionId)}</Text><Tooltip title={selectedAgent.publishedVersionId}><Button type="link" size="small" icon={<CopyOutlined />} onClick={() => void navigator.clipboard?.writeText(selectedAgent.publishedVersionId ?? '')}>复制 ID</Button></Tooltip></div>
                  </div>
                </div>
              )}
            </>
          )}
        </div>
        {presetAgentId && <Form.Item name="agentId" hidden rules={[{ required: true, message: '请选择智能体' }]} />}

        <Form.Item
          label="实验名称"
          name="name"
          rules={[{ max: 128, message: '名称不能超过 128 字符' }]}
        >
          <Input placeholder="例如：天气助手回归测试" maxLength={128} showCount />
        </Form.Item>

        <div className="agent-eval-dataset-scope-grid">
          <Form.Item label="评测集" name="datasetId" rules={[{ required: true, message: '请选择评测集' }]}>
            <Select showSearch optionFilterProp="label" placeholder="选择要跑的数据集" options={datasets.map((item) => ({ value: item.id, label: `${item.name}（${item.itemCount} 条）` }))} notFoundContent="没有可用的评测集，先去「评测集」页建一个并加数据" />
          </Form.Item>
          <Form.Item label="运行范围" required>
            <Select disabled={!selectedDatasetId} value={runScope} onChange={(value: 'all' | 'single') => { setRunScope(value); if (value === 'all') form.setFieldValue('caseId', undefined); }} options={[{ value: 'all', label: selectedDataset ? `全部用例（${selectedDataset.itemCount} 条）` : '请先选择评测集' }, { value: 'single', label: '指定单条用例' }]} />
          </Form.Item>
        </div>
        {runScope === 'single' && (
          <Form.Item label="选择用例" name="caseId" rules={[{ required: true, message: '请选择一条用例' }]}>
            <Select allowClear showSearch optionFilterProp="label" loading={caseLoading} placeholder="选择一条用例" options={caseItems.map((item, index) => ({ value: item.id, label: `${index + 1}. ${item.input.slice(0, 80)}` }))} onDropdownVisibleChange={(open) => {
              const datasetId = form.getFieldValue('datasetId') as string | undefined;
              if (!open || !datasetId || caseItems.length > 0) return;
              setCaseLoading(true);
              void getDataset(datasetId, { itemPage: 1, itemPageSize: 200 }, { silent: true }).then((detail) => setCaseItems(detail.items ?? [])).finally(() => setCaseLoading(false));
            }} />
          </Form.Item>
        )}

        <Form.Item
          label="评估器"
          name="evaluatorIds"
          rules={[{ required: true, type: 'array', min: 1, message: '至少选择一个评估器' }]}
        >
          <Select
            mode="multiple"
            placeholder="选择打分用的评估器"
            optionFilterProp="label"
            options={evaluators.map((item) => ({
              value: item.id,
              label: `${item.name}（${item.type === 'model' ? '模型' : '代码'}）`
            }))}
            notFoundContent="还没有评估器，先去「评估器」页建一个"
          />
        </Form.Item>

        {failure && (
          <Alert type="error" showIcon message="操作失败" description={failure} style={{ marginBottom: 16 }} />
        )}

        <div className="agent-eval-create-footer">
          <Space>
          <Button className="agent-eval-cancel-button" onClick={() => navigate('/app/eval')}>取消</Button>
          <Button className="agent-eval-submit-button" type="primary" loading={submitting} onClick={submit}>
            开始评测
          </Button>
          </Space>
        </div>
      </Form>
    );
  }

  return (
    <div className="agent-eval-create-page">
      <div style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 16 }}>
        <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate('/app/eval')}>
          返回
        </Button>
        <Title level={4} style={{ margin: 0 }}>
          新建评测
        </Title>
      </div>
      {content}
    </div>
  );
}

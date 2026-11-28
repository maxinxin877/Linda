// minicoze-web/src/pages/agentEval/ExperimentCreatePage.tsx
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Alert, Button, Card, Form, Input, Select, Space, Spin, Typography } from 'antd';
import { ArrowLeftOutlined } from '@ant-design/icons';
import { getPublishedAgents } from '../../api/agents';
import type { AgentItem } from '../../api/agents';
import { listDatasets, listEvaluators, startExperiment } from '../../api/agentEval';
import type { DatasetVO, EvaluatorVO, StartExperimentRequest } from '../../types/agentEval';
import { ErrorState } from '../../components/status';
import { errorTextOf } from '../../utils/errorType';
import { showSuccess } from '../../utils/message';

const { Title, Text } = Typography;

interface FormValues {
  name?: string;
  datasetId: string;
  agentId: string;
  evaluatorIds: string[];
}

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
  const [form] = Form.useForm<FormValues>();

  const [datasets, setDatasets] = useState<DatasetVO[]>([]);
  const [agents, setAgents] = useState<AgentItem[]>([]);
  const [evaluators, setEvaluators] = useState<EvaluatorVO[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<unknown>(null);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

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
      <Form form={form} layout="vertical" style={{ maxWidth: 640 }}>
        <Form.Item
          label="实验名称"
          name="name"
          rules={[{ max: 128, message: '名称不能超过 128 字符' }]}
          extra="留空则用评测集名称"
        >
          <Input placeholder="例如：退货助手 v3 回归" maxLength={128} showCount />
        </Form.Item>

        <Form.Item
          label="评测集"
          name="datasetId"
          rules={[{ required: true, message: '请选择评测集' }]}
          extra="只列出已有数据的评测集"
        >
          <Select
            showSearch
            optionFilterProp="label"
            placeholder="选择要跑的数据集"
            options={datasets.map((item) => ({ value: item.id, label: `${item.name}（${item.itemCount} 条）` }))}
            notFoundContent="没有可用的评测集，先去「评测集」页建一个并加数据"
          />
        </Form.Item>

        <Form.Item
          label="评测对象（智能体）"
          name="agentId"
          rules={[{ required: true, message: '请选择智能体' }]}
          extra="只列出已发布的智能体"
        >
          <Select
            showSearch
            optionFilterProp="label"
            placeholder="选择要评测的智能体"
            options={agents.map((item) => ({ value: item.id, label: item.name }))}
            notFoundContent="没有已发布的智能体，先去发布一个"
          />
        </Form.Item>

        <Form.Item
          label="评估器"
          name="evaluatorIds"
          rules={[{ required: true, type: 'array', min: 1, message: '至少选择一个评估器' }]}
          extra="可多选，每个评估器都会对每条数据独立打分"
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

        <Space>
          <Button type="primary" loading={submitting} onClick={submit}>
            开始评测
          </Button>
          <Button onClick={() => navigate('/app/eval')}>取消</Button>
        </Space>
      </Form>
    );
  }

  return (
    <div>
      <div style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 16 }}>
        <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate('/app/eval')}>
          返回
        </Button>
        <Title level={4} style={{ margin: 0 }}>
          新建评测
        </Title>
      </div>
      <Card>
        <Text type="secondary" style={{ fontSize: 12, display: 'block', marginBottom: 16 }}>
          一次评测 = 一批数据 × 一个已发布智能体 × 一组评估器。提交后异步执行，可在详情页看进度。
        </Text>
        {content}
      </Card>
    </div>
  );
}

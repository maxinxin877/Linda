// minicoze-web/src/pages/agentEval/EvalManagePage.tsx
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Button, Tabs, Typography } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import ExperimentListPane from './ExperimentListPane';
import DatasetListPane from './DatasetListPane';
import EvaluatorListPane from './EvaluatorListPane';

const { Title } = Typography;

const TABS = ['experiments', 'datasets', 'evaluators'] as const;
type TabKey = (typeof TABS)[number];

/** 页签写进 URL：刷新和分享链接都停在原来那一页，也方便从别处直接跳进「评测集」 */
function normalizeTab(value: string | null): TabKey {
  return TABS.includes(value as TabKey) ? (value as TabKey) : 'experiments';
}

export default function EvalManagePage() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const activeTab = normalizeTab(params.get('tab'));

  const createExperiment = () => navigate('/app/eval/experiments/new');

  return (
    <div>
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          gap: 12,
          marginBottom: 8
        }}
      >
        <Title level={4} style={{ margin: 0 }}>
          评测管理
        </Title>
        <Button type="primary" icon={<PlusOutlined />} onClick={createExperiment}>
          新建评测
        </Button>
      </div>

      <Tabs
        activeKey={activeTab}
        onChange={(key) => setParams(key === 'experiments' ? {} : { tab: key })}
        items={[
          { key: 'experiments', label: '评测任务', children: <ExperimentListPane onCreate={createExperiment} /> },
          { key: 'datasets', label: '评测集', children: <DatasetListPane /> },
          { key: 'evaluators', label: '评估器', children: <EvaluatorListPane /> }
        ]}
      />
    </div>
  );
}

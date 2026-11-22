import { useEffect, useState, type CSSProperties } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { Alert, Button, Spin, theme } from 'antd';
import { ArrowLeftOutlined } from '@ant-design/icons';
import { getWorkflowRunDetail, WorkflowApiError } from '../api/workflow';
import RunResultPanel from '../components/workflow/RunResultPanel';
import type { WorkflowRunResultState } from '../types/workflow';
import { getRunOutcome, summarizeWorkflowRunResult } from '../utils/workflowRunResult';
import '../styles/workflow/editor.css';

export default function WorkflowRunDetailPage() {
  const { token } = theme.useToken();
  const { runId = '' } = useParams();
  const navigate = useNavigate();
  const [result, setResult] = useState<WorkflowRunResultState | null>(null);
  const pageStyle = {
    '--workflow-primary': token.colorPrimary,
    '--workflow-primary-hover': token.colorPrimaryHover,
    '--workflow-primary-active': token.colorPrimaryActive,
    '--workflow-primary-bg': token.colorPrimaryBg,
    '--workflow-primary-border': token.colorPrimaryBorder,
    '--workflow-token-text': token.colorText,
    '--workflow-token-text-secondary': token.colorTextSecondary,
    '--workflow-token-surface': token.colorBgContainer,
    '--workflow-token-canvas': token.colorBgLayout,
    '--workflow-token-sunken': token.colorFillQuaternary,
    '--workflow-token-border': token.colorBorderSecondary,
    '--workflow-token-border-strong': token.colorBorder,
    '--workflow-success': token.colorSuccess,
    '--workflow-warning': token.colorWarning,
    '--workflow-error': token.colorError,
    '--workflow-radius': `${token.borderRadiusLG}px`,
  } as CSSProperties;

  useEffect(() => {
    let active = true;
    setResult(null);

    getWorkflowRunDetail(runId)
      .then((response) => {
        if (!active) return;
        const summary = summarizeWorkflowRunResult(response.data);
        const outcome = getRunOutcome(summary);
        if (outcome === 'failed') {
          setResult({
            status: 'error',
            error: summary.errorMessage || '工作流执行失败',
            data: response.data,
            traceId: response.traceId
          });
        } else if (outcome === 'success') {
          setResult({
            status: 'success',
            data: response.data,
            traceId: response.traceId
          });
        } else {
          setResult({
            status: 'running',
            data: response.data,
            traceId: response.traceId
          });
        }
      })
      .catch((error: unknown) => {
        if (!active) return;
        setResult({
          status: 'error',
          error: error instanceof Error ? error.message : '加载工作流运行详情失败',
          data: error instanceof WorkflowApiError ? error.data : undefined,
          traceId: error instanceof WorkflowApiError ? error.traceId : undefined
        });
      });

    return () => {
      active = false;
    };
  }, [runId]);

  return (
    <div className="workflow-run-detail-page" style={pageStyle}>
      <header>
        <Button
          type="text"
          icon={<ArrowLeftOutlined />}
          onClick={() => navigate('/app/workflow-runs')}
        >
          返回运行记录
        </Button>
        <h1>工作流运行详情</h1>
      </header>

      {!result ? (
        <div className="workflow-run-detail-page__state">
          <Spin />
          <span>正在加载运行详情…</span>
        </div>
      ) : result.status === 'error' && result.data === undefined ? (
        <Alert type="error" showIcon message="无法加载运行详情" description={result.error} />
      ) : (
        <RunResultPanel result={result} onClose={() => navigate('/app/workflow-runs')} detailMode />
      )}
    </div>
  );
}

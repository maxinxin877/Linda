// minicoze-web/src/components/pluginEval/EvalResultTable.tsx
import { Space, Table, Tag, Tooltip, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { CheckCircleFilled, CloseCircleFilled, MinusCircleOutlined } from '@ant-design/icons';
import type { EvalCaseResult, EvalScore } from '../../types/pluginEval';
import { formatDuration } from '../../utils/traceFormat';
import { scoreRuleLabel } from './assertionCatalog';
import { MONO_FONT, caseStatusMeta, detectEnvFailure, failureCauseText, scoreSummary, verdictMeta } from './formatEval';

const { Text } = Typography;

interface EvalResultTableProps {
  results: EvalCaseResult[];
  loading?: boolean;
}

/**
 * 逐条断言明细。
 *
 * 为什么要把每条断言单列出来，而不是只显示「这条用例过了没」：一次跑批真正要看的不是通过率，
 * 是**哪一条断言把这条用例卡住了**。后端 EvalScorer 给每个键都写了一句人话 detail，
 * 失败时还会把实际输出截到 200 字拼在后面 —— 那是整个结果接口里唯一能看到「实际返回了什么」的地方
 * （后端存了 output 和 traceId，但没放进 EvalCaseResultVO）。
 */
function ScoreList({ scores }: { scores: EvalScore[] }) {
  if (scores.length === 0) {
    return (
      <Text type="secondary">
        这条没有断言明细（批次被中止时未执行的用例会这样，或该批是在断言写坏的情况下跑的）
      </Text>
    );
  }
  return (
    <Space direction="vertical" size={6} style={{ width: '100%' }}>
      {scores.map((score, index) => (
        <div key={`${score.rule}-${index}`} style={{ display: 'flex', gap: 8, alignItems: 'flex-start' }}>
          {score.passed ? (
            <CheckCircleFilled style={{ color: '#52c41a', marginTop: 3 }} />
          ) : (
            <CloseCircleFilled style={{ color: '#ff4d4f', marginTop: 3 }} />
          )}
          <div style={{ flex: 1, minWidth: 0 }}>
            <Space size={6} wrap>
              <Text style={{ fontFamily: MONO_FONT, fontSize: 12 }}>{score.rule}</Text>
              <Text type="secondary" style={{ fontSize: 12 }}>
                {scoreRuleLabel(score.rule)}
              </Text>
            </Space>
            <div style={{ fontSize: 12, color: 'var(--text-secondary, #7c6f77)', whiteSpace: 'pre-wrap' }}>
              {score.detail}
            </div>
          </div>
        </div>
      ))}
    </Space>
  );
}

function EvalResultTable({ results, loading }: EvalResultTableProps) {
  const columns: ColumnsType<EvalCaseResult> = [
    {
      title: '用例',
      dataIndex: 'caseName',
      render: (_, record) => (
        <Space direction="vertical" size={0}>
          <Text>{record.caseName ?? `用例 ${record.caseId}`}</Text>
          {/* 用例被删过就没有名字了，caseId 留出来方便和用例表对照 */}
          {!record.caseName && (
            <Text type="secondary" style={{ fontSize: 11 }}>
              （用例已不在列表里，结果表用的是当时冗余的名字）
            </Text>
          )}
        </Space>
      )
    },
    {
      title: '调用',
      dataIndex: 'status',
      width: 92,
      render: (_, record) => {
        const meta = caseStatusMeta(record.status);
        return <Tag color={meta.color}>{meta.text}</Tag>;
      }
    },
    {
      title: '判定',
      dataIndex: 'passed',
      width: 84,
      render: (_, record) => {
        const meta = verdictMeta(record.passed, record.status);
        return <Tag color={meta.color}>{meta.text}</Tag>;
      }
    },
    {
      title: '耗时',
      dataIndex: 'durationMs',
      width: 88,
      align: 'right',
      render: (value: number | null) => formatDuration(value)
    },
    {
      title: '断言',
      key: 'scores',
      render: (_, record) => {
        const env = detectEnvFailure(record);
        const noCause = failureCauseText(record);
        return (
          <Space direction="vertical" size={2}>
            <Text style={{ fontSize: 12 }}>{scoreSummary(record)}</Text>
            {record.errorMessage && (
              <Text type="danger" style={{ fontSize: 12 }}>
                {record.errorMessage}
              </Text>
            )}
            {noCause && (
              <Text type="secondary" style={{ fontSize: 12 }}>
                {noCause}
              </Text>
            )}
            {env && (
              <Tooltip title={`${env.label}：${env.advice}`}>
                <Tag>环境原因</Tag>
              </Tooltip>
            )}
          </Space>
        );
      }
    }
  ];

  return (
    <Table<EvalCaseResult>
      rowKey="caseId"
      size="small"
      loading={loading}
      columns={columns}
      dataSource={results}
      pagination={false}
      scroll={{ x: 640 }}
      locale={{
        emptyText: (
          <Space direction="vertical" size={4} style={{ padding: '12px 0' }}>
            <MinusCircleOutlined style={{ color: 'var(--text-secondary, #7c6f77)' }} />
            <Text type="secondary" style={{ fontSize: 12 }}>
              还没有结果。发起一批后，每条用例跑完就会多出一行，不用等整批结束
            </Text>
          </Space>
        )
      }}
      expandable={{
        expandedRowRender: (record) => <ScoreList scores={record.scores} />,
        rowExpandable: (record) => record.scores.length > 0
      }}
    />
  );
}

export default EvalResultTable;

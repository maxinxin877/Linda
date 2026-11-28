// minicoze-web/src/pages/agentEval/ExperimentDetailPage.tsx
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import {
  Alert,
  Button,
  Card,
  Col,
  Descriptions,
  Row,
  Space,
  Table,
  Tabs,
  Tag,
  Tooltip,
  Typography
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { ArrowLeftOutlined, ReloadOutlined } from '@ant-design/icons';
import { getExperimentReport } from '../../api/agentEval';
import type {
  ExperimentDetailVO,
  ExperimentItemVO,
  ExperimentReportVO,
  ExperimentScoreVO
} from '../../types/agentEval';
import { EmptyState, ErrorState, LoadingState } from '../../components/status';
import { errorTypeOf } from '../../utils/errorType';
import { formatDateTime } from '../../utils/formatDateTime';
import ExperimentStatusTag, { ItemStatusTag } from '../../components/agentEval/StatusTag';
import { AverageScoreCell, RawScoreCell } from '../../components/agentEval/ScoreCell';
import { formatDuration, formatMs } from '../../components/agentEval/formatDuration';
import { isTerminal } from '../../components/agentEval/evalStatus';
import { useExperimentPoll } from '../../components/agentEval/useExperimentPoll';

const { Title, Text, Paragraph } = Typography;

/** 报告条目：失败 + 最差分都用它渲染，字段是后端 ItemBrief 的子集 */
type ReportItem = ExperimentReportVO['worstItems'][number];

export default function ExperimentDetailPage() {
  const navigate = useNavigate();
  const { experimentId = '' } = useParams<{ experimentId: string }>();

  // 详情 2 秒轮询到终态；这是实验页唯一的实时数据源
  const { data, loading, error } = useExperimentPoll(experimentId || null);
  const [report, setReport] = useState<ExperimentReportVO | null>(null);
  const [reportError, setReportError] = useState<unknown>(null);
  const [reloadKey, setReloadKey] = useState(0);

  // 报告只读一次：终态后后端数据不再变，没必要跟着轮询反复拉
  useEffect(() => {
    if (!experimentId || !data || !isTerminal(data.status)) {
      setReport(null);
      return;
    }
    let ignore = false;
    getExperimentReport(experimentId, { silent: true })
      .then((value) => {
        if (!ignore) {
          setReport(value);
          setReportError(null);
        }
      })
      .catch((requestError: unknown) => {
        if (!ignore) setReportError(requestError);
      });
    return () => {
      ignore = true;
    };
  }, [experimentId, data?.status, data?.finishedAt, reloadKey]);

  const scoreColumns: ColumnsType<ExperimentScoreVO> = [
    { title: '评估器', dataIndex: 'evaluatorName', width: 140 },
    {
      title: '打分',
      dataIndex: 'score',
      width: 110,
      render: (score: number | null, record) => <RawScoreCell score={score} range={record.scoreRange} />
    },
    { title: '状态', dataIndex: 'status', width: 100, render: (status: ExperimentScoreVO['status']) => <ItemStatusTag status={status} /> },
    {
      title: '理由 / 错误',
      key: 'reason',
      render: (_, record) => (
        <Text type={record.status === 'failed' ? 'danger' : 'secondary'} style={{ fontSize: 12 }}>
          {record.status === 'failed' ? (record.errorMessage ?? '评估器执行失败') : (record.reason ?? '—')}
        </Text>
      )
    }
  ];

  const renderScores = (scores: ExperimentScoreVO[]) => (
    <Table<ExperimentScoreVO>
      rowKey="evaluatorId"
      size="small"
      columns={scoreColumns}
      dataSource={scores ?? []}
      pagination={false}
      locale={{ emptyText: '无评估结果' }}
    />
  );

  const itemColumns: ColumnsType<ExperimentItemVO> = [
    {
      title: '#',
      key: 'index',
      width: 50,
      align: 'right',
      render: (_, __, index) => index + 1
    },
    {
      title: '输入',
      dataIndex: 'input',
      width: 200,
      render: (value: string) => <Paragraph style={{ margin: 0, whiteSpace: 'pre-wrap' }} ellipsis={{ rows: 3 }}>{value}</Paragraph>
    },
    {
      title: '预期输出',
      dataIndex: 'expectedOutput',
      width: 200,
      render: (value: string | null) => (value ? <Text style={{ fontSize: 12, whiteSpace: 'pre-wrap' }}>{value}</Text> : <Text type="secondary">—</Text>)
    },
    {
      title: '实际输出',
      dataIndex: 'actualOutput',
      width: 220,
      render: (value: string | null, record) => (
        value
          ? <Text style={{ fontSize: 12, whiteSpace: 'pre-wrap' }}>{value}</Text>
          : <Text type="danger" style={{ fontSize: 12 }}>{record.errorMessage ?? '—'}</Text>
      )
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      render: (status: ExperimentItemVO['status']) => <ItemStatusTag status={status} />
    },
    {
      title: '耗时 / tokens',
      key: 'cost',
      width: 120,
      render: (_, record) => (
        <Space direction="vertical" size={0}>
          <Text style={{ fontSize: 12 }}>{formatMs(record.durationMs)}</Text>
          {record.tokens !== null && <Text type="secondary" style={{ fontSize: 12 }}>{record.tokens} tokens</Text>}
        </Space>
      )
    },
    {
      title: '各评估器打分',
      key: 'scores',
      width: 420,
      render: (_, record) => renderScores(record.scores ?? [])
    }
  ];

  const reportItemColumns: ColumnsType<ReportItem> = [
    { title: '输入', dataIndex: 'input', width: 240, render: (value: string) => <Paragraph style={{ margin: 0 }} ellipsis={{ rows: 2 }}>{value}</Paragraph> },
    {
      title: '最低分（归一化）',
      dataIndex: 'minNormalizedScore',
      width: 150,
      render: (value: number | null) => (value === null ? <Text type="secondary">—</Text> : `${(value * 100).toFixed(1)}%`)
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: (status: ReportItem['status'], record) => (
        <Space direction="vertical" size={0}>
          <ItemStatusTag status={status} />
          {record.errorCode && <Text type="danger" style={{ fontSize: 11 }}>{record.errorCode}</Text>}
        </Space>
      )
    },
    {
      title: '实际输出 / 错误',
      key: 'output',
      render: (_, record) => (
        <div>
          {record.status === 'failed' && (
            <Alert type="error" showIcon message={record.errorMessage ?? '执行失败'} style={{ marginBottom: 8 }} />
          )}
          {record.actualOutput && <Text style={{ fontSize: 12, whiteSpace: 'pre-wrap' }}>{record.actualOutput}</Text>}
          <Space direction="vertical" size={2} style={{ marginTop: 6 }}>
            {record.scores.map((score, index) => (
              <Tooltip key={index} title={score.reason}>
                <Text style={{ fontSize: 12 }}>
                  {score.evaluatorName}：{score.score ?? '—'}
                  {score.scoreRangeMin !== null && score.scoreRangeMax !== null && ` / ${score.scoreRangeMax}`}
                  {score.status === 'failed' && <Text type="danger">（评估失败）</Text>}
                </Text>
              </Tooltip>
            ))}
          </Space>
        </div>
      )
    }
  ];

  const header = (
    <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap', marginBottom: 16 }}>
      <Space direction="vertical" size={2}>
        <Space size={8} align="center">
          <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate('/app/eval')}>
            返回
          </Button>
          <Title level={4} style={{ margin: 0 }}>
            {data?.name ?? '评测实验'}
          </Title>
          {data && <ExperimentStatusTag status={data.status} />}
        </Space>
        {data && (
          <Text type="secondary" style={{ fontSize: 12 }}>
            {data.datasetName} · {data.agentName} · 创建于 {formatDateTime(data.createdAt)}
          </Text>
        )}
      </Space>
      <Button icon={<ReloadOutlined />} onClick={() => setReloadKey((key) => key + 1)}>
        刷新报告
      </Button>
    </div>
  );

  let content: React.ReactNode;
  if (!experimentId) {
    content = (
      <ErrorState
        type="notfound"
        title="缺少实验参数"
        description="这个地址没有带实验 id，请从评测任务列表点进某个实验。"
        onRetry={() => navigate('/app/eval')}
      />
    );
  } else if (loading) {
    content = <LoadingState mode="page" rows={6} />;
  } else if (error && !data) {
    content = (
      <ErrorState
        type={errorTypeOf(error)}
        description="实验详情加载失败，请确认后端服务已启动后重试"
        onRetry={() => setReloadKey((key) => key + 1)}
      />
    );
  } else if (data) {
    const running = !isTerminal(data.status);
    const summary = report?.summary;

    content = (
      <>
        {running && (
          <Alert
            type="info"
            showIcon
            message="评测正在执行"
            description={`已完成 ${data.scoredItems + data.failedItems} / ${data.totalItems} 条，页面每 2 秒自动刷新。跑完后自动出报告。`}
            style={{ marginBottom: 16 }}
          />
        )}
        {data.status === 'failed' && (
          <Alert
            type="error"
            showIcon
            message="评测失败"
            description={data.errorMessage ?? '执行引擎异常，未产出有效结果'}
            style={{ marginBottom: 16 }}
          />
        )}
        {data.status === 'partial' && (
          <Alert
            type="warning"
            showIcon
            message="部分完成"
            description={`有 ${data.failedItems} 条执行失败，其余已出分，报告仍可查看。`}
            style={{ marginBottom: 16 }}
          />
        )}

        <Card size="small" style={{ marginBottom: 16 }}>
          <Descriptions size="small" column={{ xs: 1, sm: 2, md: 3 }} bordered>
            <Descriptions.Item label="状态"><ExperimentStatusTag status={data.status} /></Descriptions.Item>
            <Descriptions.Item label="平均分"><AverageScoreCell value={data.averageScore} /></Descriptions.Item>
            <Descriptions.Item label="进度">{data.scoredItems + data.failedItems} / {data.totalItems}</Descriptions.Item>
            <Descriptions.Item label="出分 / 失败">
              <Space size={4}>
                <Tag color="success">{data.scoredItems} 出分</Tag>
                {data.failedItems > 0 && <Tag color="error">{data.failedItems} 失败</Tag>}
              </Space>
            </Descriptions.Item>
            <Descriptions.Item label="开始时间">{formatDateTime(data.startedAt)}</Descriptions.Item>
            <Descriptions.Item label="耗时">{formatDuration(data.startedAt, data.finishedAt)}</Descriptions.Item>
          </Descriptions>
        </Card>

        <Tabs
          items={[
            {
              key: 'items',
              label: `逐条结果（${data.items.length}）`,
              children: (
                <Table<ExperimentItemVO>
                  rowKey="itemId"
                  size="middle"
                  columns={itemColumns}
                  dataSource={data.items ?? []}
                  scroll={{ x: 'max-content' }}
                  pagination={{ pageSize: 20, showTotal: (count) => `共 ${count} 条` }}
                  locale={{ emptyText: <EmptyState type="list" title="还没有结果" description="实验开始后会逐条产出结果" /> }}
                />
              )
            },
            {
              key: 'report',
              label: '评估报告',
              children: (
                <div>
                  {reportError !== null && (
                    <Alert type="error" showIcon message="报告加载失败" description="请刷新重试，或确认后端服务正常" style={{ marginBottom: 16 }} />
                  )}
                  {!report && !reportError && (
                    <Text type="secondary">实验未结束，报告在跑完后生成。</Text>
                  )}
                  {report && summary && (
                    <>
                      <Card size="small" title="评估器汇总" style={{ marginBottom: 16 }}>
                        <Row gutter={[16, 12]}>
                          {summary.evaluatorSummaries.map((item) => (
                            <Col xs={24} sm={12} md={8} key={item.evaluatorId}>
                              <Card size="small">
                                <Space direction="vertical" size={2}>
                                  <Text strong>{item.evaluatorName}</Text>
                                  <Text type="secondary" style={{ fontSize: 12 }}>{item.evaluatorType === 'model' ? '模型评估' : '代码评估'}</Text>
                                  <Text>平均分 <AverageScoreCell value={item.averageScore} /></Text>
                                  <Text type="secondary" style={{ fontSize: 12 }}>{item.scoredItems} 出分 / {item.failedItems} 失败</Text>
                                </Space>
                              </Card>
                            </Col>
                          ))}
                        </Row>
                      </Card>

                      <Title level={5}>执行失败的条目（{report.failedItems.length}）</Title>
                      <Table<ReportItem>
                        rowKey="itemId"
                        size="small"
                        columns={reportItemColumns}
                        dataSource={report.failedItems}
                        pagination={false}
                        scroll={{ x: 'max-content' }}
                        locale={{ emptyText: <EmptyState type="list" title="没有失败条目" description="全部条目都成功执行" /> }}
                      />

                      <Title level={5} style={{ marginTop: 24 }}>得分最低的条目（{report.worstItems.length}）</Title>
                      <Table<ReportItem>
                        rowKey="itemId"
                        size="small"
                        columns={reportItemColumns}
                        dataSource={report.worstItems}
                        pagination={{ pageSize: 10 }}
                        scroll={{ x: 'max-content' }}
                        locale={{ emptyText: <EmptyState type="list" title="暂无可评分条目" /> }}
                      />
                    </>
                  )}
                </div>
              )
            }
          ]}
        />
      </>
    );
  }

  return (
    <div>
      {header}
      {content}
    </div>
  );
}

// minicoze-web/src/pages/agentEval/ExperimentDetailPage.tsx
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import {
  Alert,
  Button,
  Card,
  Col,
  Descriptions,
  Drawer,
  Progress,
  Row,
  Space,
  Spin,
  Table,
  Tabs,
  Tag,
  Tooltip,
  Typography
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { ArrowLeftOutlined, ReloadOutlined, LinkOutlined, CopyOutlined, DownOutlined, UpOutlined } from '@ant-design/icons';
import { getExperimentReport } from '../../api/agentEval';
import type {
  ExperimentItemVO,
  ExperimentReportVO,
  ExperimentScoreVO
} from '../../types/agentEval';
import { EmptyState, ErrorState, LoadingState } from '../../components/status';
import { errorTypeOf } from '../../utils/errorType';
import { formatDateTime } from '../../utils/formatDateTime';
import ExperimentStatusTag, { ItemStatusTag } from '../../components/agentEval/StatusTag';
import { AverageScoreCell } from '../../components/agentEval/ScoreCell';
import { formatDuration, formatMs } from '../../components/agentEval/formatDuration';
import { isTerminal } from '../../components/agentEval/evalStatus';
import { useExperimentPoll } from '../../components/agentEval/useExperimentPoll';
import { MarkdownBlock } from '../../components/chat/PreviewMarkdown';
import './ExperimentDetailPage.css';

const { Title, Text, Paragraph } = Typography;

/** 报告条目：失败 + 最差分都用它渲染，字段是后端 ItemBrief 的子集 */
type ReportItem = ExperimentReportVO['worstItems'][number];

function ExpandableContent({ content, markdown = false, expanded, onToggle, className }: {
  content: string;
  markdown?: boolean;
  expanded: boolean;
  onToggle: () => void;
  className?: string;
}) {
  const contentRef = useRef<HTMLDivElement>(null);
  const [canExpand, setCanExpand] = useState(false);

  useLayoutEffect(() => {
    const element = contentRef.current;
    if (!element) return;
    const measure = () => setCanExpand(element.scrollHeight > 240);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, [content, markdown]);

  return (
    <div className={className}>
      <div ref={contentRef} style={!expanded && canExpand ? { maxHeight: 240, overflow: 'hidden' } : undefined}>
        {markdown ? <MarkdownBlock content={content} /> : <div style={{ whiteSpace: 'pre-wrap', wordBreak: 'break-word' }}>{content}</div>}
      </div>
      {canExpand && (
        <Button type="link" size="small" icon={expanded ? <UpOutlined /> : <DownOutlined />} onClick={onToggle} style={{ paddingInline: 0 }}>
          {expanded ? '收起' : '展开全文'}
        </Button>
      )}
    </div>
  );
}

function scoreLabel(score: ExperimentScoreVO) {
  if (score.score === null || score.scoreRange === null) return '—';
  return `${score.score} / ${score.scoreRange.max}`;
}

export default function ExperimentDetailPage() {
  const navigate = useNavigate();
  const { experimentId = '' } = useParams<{ experimentId: string }>();

  // 详情 2 秒轮询到终态；这是实验页唯一的实时数据源
  const { data, loading, error } = useExperimentPoll(experimentId || null);
  const [report, setReport] = useState<ExperimentReportVO | null>(null);
  const [reportError, setReportError] = useState<unknown>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const [selectedItem, setSelectedItem] = useState<ExperimentItemVO | null>(null);
  const [expandedSections, setExpandedSections] = useState<Record<string, boolean>>({});

  useEffect(() => setExpandedSections({}), [selectedItem?.itemId]);

  const toggleSection = (key: string) => {
    setExpandedSections((current) => ({ ...current, [key]: !current[key] }));
  };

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

  const renderScoreSummary = (scores: ExperimentScoreVO[]) => (
    <Space size={[4, 4]} wrap>
      {(scores ?? []).map((score) => (
        <Tag key={score.evaluatorId} color={score.status === 'failed' ? 'error' : 'blue'}>
          {score.evaluatorName}：{scoreLabel(score)}
        </Tag>
      ))}
      {(!scores || scores.length === 0) && <Text type="secondary">—</Text>}
    </Space>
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
      render: (value: string | null) => (value
        ? <Paragraph className="eval-detail-cell" style={{ margin: 0, fontSize: 12 }} ellipsis={{ rows: 3 }}>{value}</Paragraph>
        : <Text type="secondary">—</Text>)
    },
    {
      title: '实际输出',
      dataIndex: 'actualOutput',
      width: 220,
      render: (value: string | null, record) => (
        value
          ? <Paragraph className="eval-detail-cell" style={{ margin: 0, fontSize: 12 }} ellipsis={{ rows: 3 }}>{value}</Paragraph>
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
      title: '链路',
      key: 'trace',
      width: 100,
      render: (_, record) => record.traceId
        ? <Button type="link" size="small" icon={<LinkOutlined />} href={`/app/traces/${record.traceId}`} target="_blank">查看</Button>
        : <Text type="secondary">—</Text>
    },
    {
      title: '各评估器打分',
      key: 'scores',
      width: 420,
      render: (_, record) => renderScoreSummary(record.scores ?? [])
    },
    {
      title: '操作',
      key: 'action',
      fixed: 'right',
      width: 86,
      render: (_, record) => <Button type="link" size="small" onClick={() => setSelectedItem(record)}>详情</Button>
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

  // 发布版本优先显示版本号（v3），拿不到才退回版本 ID 的后 6 位。
  // 19 位雪花 ID 直接摆出来用户看不懂，而页面这行是给用户看的。
  const versionLabel = data?.publishedVersionNo != null
    ? `v${data.publishedVersionNo}`
    : data?.publishedVersionId
      ? `#${data.publishedVersionId.slice(-6)}`
      : '—';

  const header = (
    <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap', marginBottom: 16 }}>
      <Space direction="vertical" size={2}>
        <Space size={8} align="center">
          <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate('/app/eval')}>
            返回
          </Button>
          <Tooltip title={data?.name ?? '评测实验'}>
            <Title level={4} ellipsis style={{ margin: 0, maxWidth: 'min(52vw, 560px)' }}>
              {data?.name ?? '评测实验'}
            </Title>
          </Tooltip>
          {data && <ExperimentStatusTag status={data.status} />}
        </Space>
        {data && (
          <Text type="secondary" style={{ fontSize: 12 }}>
            {data.datasetName} · {data.agentName}
            {' · 发布版本 '}
            <Tooltip title={data.publishedVersionId ?? '未知版本'}>
              <span style={{ textDecoration: 'underline dotted', cursor: 'help' }}>{versionLabel}</span>
            </Tooltip>
            {' · 开始于 '}
            {data.startedAt ? formatDateTime(data.startedAt) : '—'}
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
        {running && (() => {
          const completed = data.scoredItems + data.failedItems;
          const hasProgress = data.totalItems > 0;
          const percent = hasProgress ? Math.min(100, Math.round((completed / data.totalItems) * 100)) : 0;
          return (
            <div className="eval-running-progress">
              <Space align="center" size={10}>
                <Spin size="small" />
                <Text strong>{data.status === 'queued' ? '评测排队中' : '评测正在执行'}</Text>
                <ExperimentStatusTag status={data.status} />
              </Space>
              <div className="eval-running-progress__meta">
                <Text type="secondary">已完成 {completed} / {data.totalItems} 条</Text>
                <Text type="secondary">页面每 2 秒自动更新</Text>
              </div>
              {hasProgress && <Progress percent={percent} size="small" showInfo />}
            </div>
          );
        })()}
        {running && error && data && (
          <Alert type="warning" showIcon message="进度更新暂时失败" description="系统将继续尝试获取最新结果。" style={{ marginBottom: 16 }} />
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
                  locale={{ emptyText: running
                    ? <div className="eval-running-empty"><Spin /><Text strong>{data.scoredItems + data.failedItems > 0 ? '评测结果正在生成' : '正在等待首条评测结果'}</Text><Text type="secondary">评测任务正在执行，结果将在生成后显示</Text></div>
                    : <EmptyState type="list" title="还没有结果" description="实验完成后没有可展示的结果" /> }}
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
      <Drawer
        title={selectedItem ? `第 ${(data ? data.items.findIndex((item) => item.itemId === selectedItem.itemId) : 0) + 1} 条结果` : '结果详情'}
        open={selectedItem !== null}
        onClose={() => setSelectedItem(null)}
        width={Math.min(860, window.innerWidth - 24)}
        extra={selectedItem?.traceId ? (
          <Button type="link" icon={<LinkOutlined />} href={`/app/traces/${selectedItem.traceId}`} target="_blank">查看链路</Button>
        ) : null}
        styles={{ body: { padding: '12px 24px 28px' } }}
      >
        {selectedItem && (
          <Space direction="vertical" size={20} style={{ width: '100%' }}>
            <div className="eval-detail-summary">
              <div><Text type="secondary">评测状态</Text><div><ItemStatusTag status={selectedItem.status} /></div></div>
              <div><Text type="secondary">执行耗时</Text><div><Text strong>{formatMs(selectedItem.durationMs)}</Text></div></div>
              <div><Text type="secondary">Token 消耗</Text><div><Text strong>{selectedItem.tokens ?? '—'}</Text></div></div>
            </div>
            <section className="eval-detail-section">
              <Text strong>输入问题</Text>
              <div className="eval-detail-muted-block">
                <ExpandableContent content={selectedItem.input} expanded={Boolean(expandedSections.input)} onToggle={() => toggleSection('input')} />
              </div>
            </section>
            <section className="eval-detail-section">
              <Text strong>预期输出</Text>
              {selectedItem.expectedOutput ? (
                <div className="eval-detail-muted-block">
                  <ExpandableContent content={selectedItem.expectedOutput} expanded={Boolean(expandedSections.expected)} onToggle={() => toggleSection('expected')} />
                </div>
              ) : <Text type="secondary" className="eval-detail-empty">未设置预期输出</Text>}
            </section>
            <section className="eval-detail-section">
              <Space align="center" style={{ width: '100%', justifyContent: 'space-between' }}>
                <Text strong>Agent 实际回答</Text>
                {selectedItem.actualOutput && <Button type="text" size="small" icon={<CopyOutlined />} onClick={() => void navigator.clipboard?.writeText(selectedItem.actualOutput ?? '')}>复制</Button>}
              </Space>
              <div className="eval-detail-answer">
                {selectedItem.actualOutput ? (
                  <ExpandableContent content={selectedItem.actualOutput} markdown expanded={Boolean(expandedSections.answer)} onToggle={() => toggleSection('answer')} />
                ) : <Text type="danger">{selectedItem.errorMessage ?? '—'}</Text>}
              </div>
            </section>
            {selectedItem.errorMessage && (
              <Alert type="error" showIcon message="执行错误" description={selectedItem.errorMessage} />
            )}
            <section className="eval-detail-section">
              <Text strong>评估器评分</Text>
              <Space direction="vertical" size={10} style={{ width: '100%', marginTop: 8 }}>
                {(selectedItem.scores ?? []).length === 0 && <Text type="secondary">—</Text>}
                {(selectedItem.scores ?? []).map((score) => {
                  const key = `score-${score.evaluatorId}`;
                  const reason = score.status === 'failed' ? (score.errorMessage ?? '评估器执行失败') : (score.reason ?? '—');
                  return (
                    <div className="eval-score-card" key={score.evaluatorId}>
                      <Space align="center" wrap>
                        <Text strong>{score.evaluatorName}</Text>
                        <ItemStatusTag status={score.status} />
                        <Text>{scoreLabel(score)}</Text>
                      </Space>
                      <ExpandableContent content={reason} markdown expanded={Boolean(expandedSections[key])} onToggle={() => toggleSection(key)} className="eval-score-reason" />
                    </div>
                  );
                })}
              </Space>
            </section>
          </Space>
        )}
      </Drawer>
    </div>
  );
}

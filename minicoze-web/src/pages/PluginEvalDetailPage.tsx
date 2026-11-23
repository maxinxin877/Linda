// minicoze-web/src/pages/PluginEvalDetailPage.tsx
import { useEffect, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Alert, Button, Col, Row, Space, Table, Tag, Tooltip, Typography, theme } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { ArrowLeftOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { getPluginDetail } from '../api/plugin';
import type { PluginDetailVO, PluginToolVO } from '../types/plugin';
import { deleteCase, listCases, listPluginDatasets } from '../api/pluginEval';
import type { EvalCase, EvalDataset } from '../types/pluginEval';
import { EmptyState, ErrorState, LoadingState } from '../components/status';
import { confirmDelete } from '../components/status/confirmDelete';
import { errorTypeOf } from '../utils/errorType';
import { formatDateTime } from '../utils/formatDateTime';
import { safeStringify } from '../utils/truncateText';
import EvalCaseModal from '../components/pluginEval/EvalCaseModal';
import EvalRunPanel from '../components/pluginEval/EvalRunPanel';
import { MONO_FONT, parseTags } from '../components/pluginEval/formatEval';
import { readLastRunId } from '../components/pluginEval/lastRunStore';

const { Title, Text } = Typography;

interface CaseModalState {
  open: boolean;
  /** 非空 = 编辑这一条 */
  source: EvalCase | null;
}

const CLOSED_MODAL: CaseModalState = { open: false, source: null };

function PluginEvalDetailPage() {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const [searchParams, setSearchParams] = useSearchParams();

  // 评测集 id 与批次号都走 query：后端没有批次历史接口，批次号只能靠 URL + 本地记忆留痕
  const datasetId = searchParams.get('datasetId') ?? '';
  const runParam = searchParams.get('run');

  const [dataset, setDataset] = useState<EvalDataset | null>(null);
  const [plugin, setPlugin] = useState<PluginDetailVO | null>(null);
  const [cases, setCases] = useState<EvalCase[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<unknown>(null);
  const [notFound, setNotFound] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);
  const [caseModal, setCaseModal] = useState<CaseModalState>(CLOSED_MODAL);

  useEffect(() => {
    if (!datasetId) {
      setLoading(false);
      return;
    }
    let ignore = false;
    setLoading(true);
    setLoadError(null);
    setNotFound(false);

    // 后端没有 GET /eval/datasets/{id}，只能把「我的插件评测集」整列表拉回来自己找这一条。
    // 顺带的后果：别人建的、或已软删的数据集会读成「不存在」，文案照实写，不假装是权限问题
    listPluginDatasets(undefined, { silent: true })
      .then((data) => {
        if (ignore) return;
        const found = (data.list ?? []).find((item) => item.datasetId === datasetId) ?? null;
        if (!found) {
          setNotFound(true);
          return;
        }
        setDataset(found);
        return Promise.all([
          listCases(datasetId, { silent: true }),
          // 插件详情只为拿工具的参数 schema（入参表单靠它生成）。它挂了不拦页面，
          // 用例弹窗会自动退化成「只能按 JSON 填」
          found.pluginId ? getPluginDetail(found.pluginId, { silent: true }).catch(() => null) : Promise.resolve(null)
        ]).then(([caseData, pluginData]) => {
          if (ignore) return;
          setCases(caseData.list ?? []);
          setPlugin(pluginData);
        });
      })
      .catch((err: unknown) => {
        if (!ignore) setLoadError(err);
      })
      .finally(() => {
        if (!ignore) setLoading(false);
      });

    return () => {
      ignore = true;
    };
  }, [datasetId, reloadKey]);

  const tool: PluginToolVO | null = useMemo(() => {
    if (!plugin || !dataset?.toolCode) return null;
    return plugin.tools?.find((item) => item.code === dataset.toolCode) ?? null;
  }, [plugin, dataset]);

  const runId = useMemo(() => {
    if (!datasetId) return null;
    // URL 优先：链接发给别人也能复现同一批；本地记忆只兜「直接进详情页」这一种进法
    return runParam ?? readLastRunId(datasetId);
  }, [datasetId, runParam]);

  const handleRunStarted = (evalRunId: string) => {
    const next = new URLSearchParams(searchParams);
    next.set('run', evalRunId);
    setSearchParams(next, { replace: true });
  };

  const removeCase = (item: EvalCase) =>
    confirmDelete({
      title: '删除这条用例？',
      content: '用例是物理删除，删掉之后不能恢复。已经跑过的批次结果不受影响（结果表冗余存了用例名）。',
      onOk: async () => {
        await deleteCase(datasetId, item.caseId);
        setReloadKey((key) => key + 1);
      }
    });

  const columns: ColumnsType<EvalCase> = [
    {
      title: '用例',
      dataIndex: 'name',
      width: 120,
      render: (_, record) => {
        const tags = parseTags(record.tags);
        return (
          <Space direction="vertical" size={2}>
            <Text>{record.name}</Text>
            {tags.length > 0 && (
              <Space size={4} wrap>
                {tags.map((tag) => (
                  <Tag key={tag} style={{ marginInlineEnd: 0 }}>
                    {tag}
                  </Tag>
                ))}
              </Space>
            )}
          </Space>
        );
      }
    },
    {
      title: '入参',
      dataIndex: 'input',
      render: (_, record) => {
        const json = safeStringify(record.input);
        return (
          <div
            title={json}
            style={{
              fontFamily: MONO_FONT,
              fontSize: 12,
              whiteSpace: 'pre'
            }}
          >
            {json}
          </div>
        );
      }
    },
    {
      title: '期望（断言）',
      dataIndex: 'expect',
      render: (_, record) => {
        const keys = Object.keys(record.expect ?? {});
        if (keys.length === 0) {
          // 后端建用例时要求 expect 非空，能出现这一行说明数据是手工灌进库的
          return <Text type="warning">没有任何断言，这条必判失败</Text>;
        }
        return (
          <Space size={4} wrap>
            {keys.map((key) => (
              <Tooltip key={key} title={String(safeStringify((record.expect as Record<string, unknown>)[key]))}>
                <Tag style={{ fontFamily: MONO_FONT, marginInlineEnd: 0 }}>{key}</Tag>
              </Tooltip>
            ))}
          </Space>
        );
      }
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 160,
      render: (value: string) => formatDateTime(value)
    },
    {
      title: '操作',
      key: 'actions',
      width: 120,
      render: (_, record) => (
        <Space size={4}>
          <Button size="small" onClick={() => setCaseModal({ open: true, source: record })}>
            编辑
          </Button>
          <Button size="small" danger onClick={() => removeCase(record)}>
            删除
          </Button>
        </Space>
      )
    }
  ];

  const header = (
    <div
      style={{
        display: 'flex',
        alignItems: 'flex-start',
        justifyContent: 'space-between',
        gap: token.marginSM,
        flexWrap: 'wrap',
        marginBottom: token.marginMD
      }}
    >
      <Space direction="vertical" size={2}>
        <Space size={token.marginXS} align="center" wrap>
          <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate('/app/plugin/eval')}>
            返回
          </Button>
          <Title level={4} style={{ margin: 0 }}>
            {dataset?.name ?? '评测集'}
          </Title>
          {dataset?.toolCode && <Tag color="blue">{dataset.toolCode}</Tag>}
        </Space>
        <Text type="secondary" style={{ fontSize: 12 }}>
          {dataset?.description || '目标：一个插件工具 + 一批用例'}
        </Text>
      </Space>
      <Space wrap>
        <Button icon={<ReloadOutlined />} onClick={() => setReloadKey((key) => key + 1)}>
          刷新
        </Button>
        <Button type="primary" icon={<PlusOutlined />} onClick={() => setCaseModal({ open: true, source: null })}>
          新建用例
        </Button>
      </Space>
    </div>
  );

  let content: ReactNode;
  if (!datasetId) {
    content = (
      <ErrorState
        type="notfound"
        title="缺少评测集参数"
        description="这个地址没有带 datasetId。从「插件评测」列表点进某个评测集，或返回列表重新进入。"
        onRetry={() => navigate('/app/plugin/eval')}
      />
    );
  } else if (loading) {
    content = <LoadingState mode="page" rows={6} />;
  } else if (loadError) {
    content = (
      <ErrorState
        type={errorTypeOf(loadError)}
        description="评测集加载失败，请确认后端服务已启动后重试"
        onRetry={() => setReloadKey((key) => key + 1)}
      />
    );
  } else if (notFound) {
    content = (
      <EmptyState
        type="list"
        title="找不到这个评测集"
        description="它可能已被删除，也可能不是当前账号创建的（后端列表只返回自己建的评测集）"
        action={
          <Button type="primary" onClick={() => navigate('/app/plugin/eval')}>
            返回评测集列表
          </Button>
        }
      />
    );
  } else {
    content = (
      <Row gutter={[16, 16]}>
        <Col xs={24} xl={12}>
          <Space direction="vertical" size={token.marginSM} style={{ width: '100%' }}>
            {!tool && (
              <Alert
                type="warning"
                showIcon
                message="拿不到这个工具的参数定义"
                description={
                  dataset?.pluginId
                    ? '插件详情里没有 code 完全等于该 toolCode 的工具。用例照样能建，但入参只能按 JSON 手写。'
                    : '这个评测集没有绑定插件。'
                }
              />
            )}
            <div>
              <Text type="secondary" style={{ fontSize: 12 }}>
                共 {cases.length} 条用例
                {cases.length === 0 && '，先建一条：填工具入参，再配上至少一条断言'}
              </Text>
            </div>
            <Table<EvalCase>
              rowKey="caseId"
              size="small"
              columns={columns}
              dataSource={cases}
              pagination={false}
              scroll={{ x: 'max-content' }}
              locale={{
                emptyText: (
                  <EmptyState
                    type="list"
                    title="还没有用例"
                    description="一条用例 = 工具入参 + 至少一条断言"
                    action={
                      <Button
                        type="primary"
                        icon={<PlusOutlined />}
                        onClick={() => setCaseModal({ open: true, source: null })}
                      >
                        新建用例
                      </Button>
                    }
                  />
                )
              }}
            />
          </Space>
        </Col>
        <Col xs={24} xl={12}>
          <EvalRunPanel
            datasetId={datasetId}
            caseCount={cases.length}
            runId={runId}
            onRunStarted={handleRunStarted}
          />
        </Col>
      </Row>
    );
  }

  return (
    <div>
      {header}
      {content}
      <EvalCaseModal
        open={caseModal.open}
        datasetId={datasetId}
        tool={tool}
        source={caseModal.source}
        onClose={() => setCaseModal(CLOSED_MODAL)}
        onSaved={() => {
          setCaseModal(CLOSED_MODAL);
          setReloadKey((key) => key + 1);
        }}
      />
    </div>
  );
}

export default PluginEvalDetailPage;

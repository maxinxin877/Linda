// minicoze-web/src/components/pluginEval/EvalRunPanel.tsx
import { useCallback, useEffect, useState } from 'react';
import {
  Alert,
  Button,
  Card,
  InputNumber,
  Modal,
  Progress,
  Space,
  Tag,
  Typography,
  theme
} from 'antd';
import { PlayCircleOutlined, ReloadOutlined } from '@ant-design/icons';
import { getRun, listResults, startPluginRun } from '../../api/pluginEval';
import type { EvalCaseResult, EvalRun } from '../../types/pluginEval';
import { formatDateTime } from '../../utils/formatDateTime';
import { errorTextOf } from '../../utils/errorType';
import { message } from '../../utils/message';
import { writeLastRunId } from './lastRunStore';
import EvalResultTable from './EvalResultTable';
import {
  countEnvFailures,
  doneCount,
  formatPassRate,
  passRateColor,
  runStatusMeta
} from './formatEval';

const { Text } = Typography;

/**
 * 轮询间隔。
 * 取 1500ms 是个折中：后端每条用例就是一次真实工具调用（内置工具最快也有几百毫秒），
 * 再密只是多打几个 GET；再疏的话跑一批 5 条会看着像卡住。终态后自动停，不会一直打。
 */
const POLL_INTERVAL_MS = 1500;

interface EvalRunPanelProps {
  datasetId: string;
  /** 当前用例数。为 0 时发起按钮禁用 —— 后端对空数据集直接 40000，不会建出空批次 */
  caseCount: number;
  /** 要展示的批次号。null = 这个数据集还没有批次记录 */
  runId: string | null;
  /** 新批次已发起：页面负责把它写进 URL 的 ?run= 和本地记忆 */
  onRunStarted: (evalRunId: string) => void;
}

/**
 * 跑批面板：发起批次、盯进度、看逐条结果。
 *
 * 三件必须靠界面说清楚的事，都来自后端实现：
 * 1. 汇总数（passed/failed/skipped/passRate）只在批次结束时一次性回写（EvalServiceImpl:439-453），
 *    running 期间读到的全是 0。所以进度和执行中的「通过几条」是从 results 的行数与行内容算的，
 *    那才是 running 期间唯一真实的数据。
 * 2. 没有中止批次的接口，唯一的刹车是 maxFailures，而且实现读的是**累计**失败数
 *    （:420 判 failed >= maxFailures，计数器从不清零），DTO 注释里写的「连续」与代码不符。
 * 3. 批次终态 success 只代表「跑出过结果」，一条没过也是 success（:452）。所以状态标签
 *    渲染成「已完成」，好坏只看通过率。
 */
function EvalRunPanel({ datasetId, caseCount, runId, onRunStarted }: EvalRunPanelProps) {
  const { token } = theme.useToken();

  const [maxFailures, setMaxFailures] = useState(0);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [starting, setStarting] = useState(false);

  const [run, setRun] = useState<EvalRun | null>(null);
  const [results, setResults] = useState<EvalCaseResult[]>([]);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [retryKey, setRetryKey] = useState(0);

  useEffect(() => {
    if (!runId) {
      setRun(null);
      setResults([]);
      setLoadError(null);
      return;
    }

    let stopped = false;
    let timer: number | undefined;
    setLoading(true);

    const tick = async () => {
      try {
        // silent：轮询失败不该弹 toast 吓人，错误由下面这块内联显示
        const [latestRun, latestResults] = await Promise.all([
          getRun(runId, { silent: true }),
          listResults(runId, { silent: true })
        ]);
        if (stopped) return;
        setRun(latestRun);
        setResults(latestResults.list ?? []);
        setLoadError(null);
        if (latestRun.status !== 'running') return;
      } catch (error: unknown) {
        if (stopped) return;
        // 查不到就停轮：批次号可能来自上一台机器的本地记忆，也可能是别人的数据集（40300）。
        // 继续轮只会把一条错误反复刷新，改成内联报错 + 手动重试
        setLoadError(errorTextOf(error, '批次状态查询失败'));
        return;
      }
      timer = window.setTimeout(tick, POLL_INTERVAL_MS);
    };

    void tick().finally(() => {
      if (!stopped) setLoading(false);
    });

    return () => {
      stopped = true;
      if (timer) window.clearTimeout(timer);
    };
  }, [runId, datasetId, retryKey]);

  const start = async () => {
    setStarting(true);
    try {
      const created = await startPluginRun(datasetId, { maxFailures });
      writeLastRunId(datasetId, created.evalRunId);
      setConfirmOpen(false);
      message.success('批次已提交，正在执行');
      onRunStarted(created.evalRunId);
    } catch {
      // toast 已由请求层弹过，这里保持弹窗打开让人改 maxFailures
    } finally {
      setStarting(false);
    }
  };

  const restart = useCallback(() => {
    setLoadError(null);
    setLoading(true);
    setRetryKey((key) => key + 1);
  }, []);

  const running = run?.status === 'running';
  const done = run ? doneCount(run, results) : 0;
  const livePassed = results.filter((item) => item.passed).length;
  const envFailures = countEnvFailures(results);
  const statusMeta = run ? runStatusMeta(run.status) : null;

  return (
    <Card
      size="small"
      title="跑批"
      extra={
        <Space size={token.marginXS}>
          <Text type="secondary" style={{ fontSize: 12 }}>
            累计失败
          </Text>
          <InputNumber
            size="small"
            min={0}
            precision={0}
            value={maxFailures}
            onChange={(value) => setMaxFailures(typeof value === 'number' ? value : 0)}
            style={{ width: 72 }}
          />
          <Text type="secondary" style={{ fontSize: 12 }}>
            条后中止
          </Text>
          <Button
            size="small"
            icon={<ReloadOutlined />}
            disabled={!runId}
            onClick={restart}
            title="重新查询这个批次的状态与结果"
          >
            刷新
          </Button>
          <Button
            size="small"
            type="primary"
            icon={<PlayCircleOutlined />}
            disabled={caseCount === 0}
            title={caseCount === 0 ? '先建至少一条用例' : undefined}
            onClick={() => setConfirmOpen(true)}
          >
            发起跑批
          </Button>
        </Space>
      }
    >
      {!runId && (
        <Text type="secondary">
          {caseCount === 0
            ? '这个评测集还没有用例，所以「发起跑批」是灰的（后端对空评测集直接返回参数错误）。先在左边建至少一条用例。'
            : '这个评测集还没有批次记录。发起一批后，这里会显示进度和逐条结果。'}
          后端没有批次历史接口，面板只跟着「最近一次批次」走。
        </Text>
      )}

      {runId && loadError && (
        <Alert
          type="error"
          showIcon
          message="批次状态查询失败"
          description={`${loadError}。批次号 ${runId} —— 如果这是换过浏览器或换过账号带来的本地记录，重新发起一批即可。`}
          action={
            <Button size="small" onClick={restart}>
              重试
            </Button>
          }
        />
      )}

      {run && statusMeta && (
        <Space direction="vertical" size={token.marginSM} style={{ width: '100%' }}>
          <Space size={token.marginXS} wrap>
            <Tag color={statusMeta.color}>{statusMeta.text}</Tag>
            <Text type="secondary" style={{ fontSize: 12 }}>
              批次 {run.evalRunId}
            </Text>
            <Text type="secondary" style={{ fontSize: 12 }}>
              开始 {formatDateTime(run.startedAt)}
            </Text>
            <Text type="secondary" style={{ fontSize: 12 }}>
              结束 {run.endedAt ? formatDateTime(run.endedAt) : '—'}
            </Text>
          </Space>

          <div>
            <Progress
              percent={run.total > 0 ? Math.round((done / run.total) * 100) : 0}
              status={running ? 'active' : 'normal'}
            />
            <Text type="secondary" style={{ fontSize: 12 }}>
              已执行 {done} / {run.total} 条
              {running && `，其中判定通过 ${livePassed} 条（按已落库的 ${results.length} 条结果统计）`}
            </Text>
          </div>

          {running ? (
            <Text type="secondary" style={{ fontSize: 12 }}>
              执行中：后端的通过/失败/通过率要等整批结束才回写，现在这三个数还是 0，上面的进度是数结果行得来的。
            </Text>
          ) : (
            <Space size={token.marginMD} wrap align="baseline">
              <Text>
                通过 <Text style={{ color: '#52c41a' }}>{run.passed}</Text>
              </Text>
              <Text>
                失败 <Text style={{ color: '#ff4d4f' }}>{run.failed}</Text>
              </Text>
              <Text>
                未执行 {run.skipped}
              </Text>
              <Text>
                通过率{' '}
                <Text strong style={{ color: passRateColor(run.passRate) }}>
                  {run.passed + run.failed === 0 ? '—' : formatPassRate(run.passRate)}
                </Text>
              </Text>
              {/* 通过率是后端算的：分母只有 passed+failed，skipped 不参与，所以「未执行」不会把数字拉低 */}
              <Text type="secondary" style={{ fontSize: 12 }}>
                （通过率 = 通过 / (通过 + 失败)，未执行不进分母）
              </Text>
            </Space>
          )}

          {run.haltedReason && (
            <Alert
              type="warning"
              showIcon
              message="批次被中止"
              description={`${run.haltedReason}。剩下的用例状态是「未执行」，不算失败。`}
            />
          )}

          {envFailures > 0 && (
            <Alert
              type="info"
              showIcon
              message={`${envFailures} 条失败看着像环境原因`}
              description={
                <Text>
                  这些行已标「环境原因」（Python 执行器不可达、自建工具未在 Python 注册、缺外部服务密钥）。
                  后端的通过率不剔除此类失败，所以这批的通过率里含着一部分与工具本身无关的失败。
                </Text>
              }
            />
          )}

          <EvalResultTable results={results} loading={loading} />
        </Space>
      )}

      <Modal
        title="发起跑批"
        open={confirmOpen}
        onCancel={() => setConfirmOpen(false)}
        onOk={start}
        okText={`确认发起（${caseCount} 条）`}
        cancelText="取消"
        confirmLoading={starting}
        width={520}
      />
    </Card>
  );
}

export default EvalRunPanel;

import { Alert, theme } from 'antd';
import { CheckCircleFilled, WarningFilled } from '@ant-design/icons';
import { useCallback, useEffect, useState } from 'react';
import { probeEmbedding, type EmbeddingProbe } from '@/api/knowledge';

interface EmbeddingProbeHintProps {
  /** 触发探活的开关：建库弹窗打开时置 true */
  active: boolean;
}

/**
 * 向量服务探活提示（建库页前置检查）。
 *
 * 为什么需要：`GET /models?modelType=embedding` 只是**读数据库**，
 * 模型配置存在 ≠ API Key 有效 ≠ 服务商可达。配置存在但 Key 失效时，
 * 用户能正常建库、上传文档，直到**向量化阶段**才失败 —— 那时已经白传了一堆文件。
 *
 * 后端 `GET /embeddings/models` 会真发一次向量化请求（打到真实服务商），
 * 所以这里显示的是真实可用性，不是「配置看起来在不在」。
 *
 * ⚠️ 探活失败也是 code=0，结论在 data.reachable 里，不能当异常抛。
 * 探活本身出错（比如网络抖动）时只提示「暂时无法检测」，不阻塞建库。
 */
function EmbeddingProbeHint({ active }: EmbeddingProbeHintProps) {
  const { token } = theme.useToken();
  const [probe, setProbe] = useState<EmbeddingProbe | null>(null);
  const [checking, setChecking] = useState(false);
  /** 探活请求本身失败（网络/鉴权）—— 与「探测到服务不可用」是两回事 */
  const [checkFailed, setCheckFailed] = useState(false);

  const runProbe = useCallback(async () => {
    setChecking(true);
    setCheckFailed(false);
    try {
      const res = await probeEmbedding();
      setProbe(res);
    } catch (error) {
      console.error('向量服务探活失败', error);
      setProbe(null);
      setCheckFailed(true);
    } finally {
      setChecking(false);
    }
  }, []);

  useEffect(() => {
    if (!active) {
      setProbe(null);
      setCheckFailed(false);
      return;
    }
    void runProbe();
  }, [active, runProbe]);

  // 探测中：不渲染任何东西，避免弹窗刚打开就闪一条红
  if (!active || checking) return null;

  // 探活请求本身失败：只提示，不阻塞建库
  if (checkFailed) {
    return (
      <Alert
        type="warning"
        showIcon
        icon={<WarningFilled style={{ color: token.colorWarning }} />}
        message="暂时无法检测向量服务状态"
        description="不影响创建知识库。若上传文档后在「向量化」阶段失败，请到「模型管理」检查模型的 API Key。"
        style={{ marginBottom: 16 }}
      />
    );
  }

  if (!probe) return null;

  if (probe.reachable) {
    return (
      <Alert
        type="success"
        showIcon
        icon={<CheckCircleFilled style={{ color: token.colorSuccess }} />}
        message="向量服务正常"
        description={`已实测连通 ${probe.availableEmbeddingCount} 个可用的向量模型配置，上传文档后可正常向量化。`}
        style={{ marginBottom: 16 }}
      />
    );
  }

  // 不可达：说清是哪个环节不通，用户才知道该去看哪里
  const reasons: string[] = [];
  if (!probe.listReachable) {
    reasons.push('向量模型列表接口不可达');
  }
  if (!probe.embedReachable) {
    reasons.push('向量化接口不可达');
  }
  if (probe.availableEmbeddingCount === 0) {
    reasons.push('没有可用的向量模型配置');
  }

  return (
    <Alert
      type="error"
      showIcon
      icon={<WarningFilled style={{ color: token.colorError }} />}
      message="向量服务当前不可用"
      description={
        <div>
          <div>{reasons.join('；')}。</div>
          <div style={{ marginTop: 4 }}>
            现在仍可创建知识库，但上传的文档会在「向量化」阶段失败。
            请先到「模型管理」确认向量模型已启用、API Key 有效且服务商可达。
          </div>
        </div>
      }
      style={{ marginBottom: 16 }}
    />
  );
}

export default EmbeddingProbeHint;

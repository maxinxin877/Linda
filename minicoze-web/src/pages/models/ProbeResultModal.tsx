// minicoze-web/src/pages/models/ProbeResultModal.tsx
import { Alert, Button, Descriptions, Modal, Tag } from 'antd';
import { PROBE_REASON_LABEL, MODEL_TYPE_LABEL, MODEL_TYPE_TAG_COLOR, type ModelConfig, type ModelProbeResult } from '@/types/model';

interface Props {
  open: boolean;
  target: ModelConfig | null;
  result: ModelProbeResult | null;
  onClose: () => void;
}

function formatTime(value?: string | null): string {
  if (!value) {
    return '-';
  }
  return value.replace('T', ' ').slice(0, 19);
}

/**
 * 连通性测试结果。
 *
 * <p>探活失败也是 `code=0`，结论看 `ok` / `reason`：
 * `ok=true + reason=MODEL_DISABLED` 读作「Key 和地址都对，只是模型被停用了」。
 */
export default function ProbeResultModal({ open, target, result, onClose }: Props) {
  if (!result) {
    return null;
  }

  const disabledOnly = result.ok && result.reason !== 'OK';
  const alertType = result.ok ? (disabledOnly ? 'warning' : 'success') : 'error';
  const reasonLabel = PROBE_REASON_LABEL[result.reason] ?? result.reason;

  return (
    <Modal
      open={open}
      title="连通性测试"
      width={520}
      onCancel={onClose}
      footer={
        <Button type="primary" onClick={onClose}>
          关闭
        </Button>
      }
    >
      <Alert
        type={alertType}
        showIcon
        message={reasonLabel}
        description={result.message}
        style={{ marginBottom: 16 }}
      />
      <Descriptions column={1} size="small" bordered>
        <Descriptions.Item label="模型">{target?.name ?? result.modelName}</Descriptions.Item>
        <Descriptions.Item label="模型标识">{result.modelName}</Descriptions.Item>
        <Descriptions.Item label="类型">
          <Tag color={MODEL_TYPE_TAG_COLOR[result.modelType]}>
            {MODEL_TYPE_LABEL[result.modelType] ?? result.modelType}
          </Tag>
        </Descriptions.Item>
        <Descriptions.Item label="耗时">{result.latencyMs} ms</Descriptions.Item>
        <Descriptions.Item label="上游状态">
          {result.httpStatus ?? '-'}
        </Descriptions.Item>
        <Descriptions.Item label="原因码">{result.reason}</Descriptions.Item>
        <Descriptions.Item label="检测时间">{formatTime(result.checkedAt)}</Descriptions.Item>
      </Descriptions>
    </Modal>
  );
}

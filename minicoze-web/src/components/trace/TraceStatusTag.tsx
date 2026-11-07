import { Tag } from 'antd';
import {
  CheckCircleOutlined,
  ClockCircleOutlined,
  CloseCircleOutlined,
  ExclamationCircleOutlined,
  MinusCircleOutlined,
  SyncOutlined,
} from '@ant-design/icons';

import { statusMeta } from '../../utils/traceFormat';

interface TraceStatusTagProps {
  status?: string | null;
}

const ICONS: Record<string, React.ReactNode> = {
  RUNNING: <SyncOutlined spin />,
  SUCCEEDED: <CheckCircleOutlined />,
  FAILED: <CloseCircleOutlined />,
  ABORTED: <MinusCircleOutlined />,
  TIMEOUT: <ExclamationCircleOutlined />,
};

/** 统一的状态标签：同一状态在列表页、详情页、工作流节点里长得一样，避免各自配色 */
export default function TraceStatusTag({ status }: TraceStatusTagProps) {
  const meta = statusMeta(status);
  const icon = status ? ICONS[status] : undefined;
  return (
    <Tag color={meta.color} icon={icon ?? (status ? <ClockCircleOutlined /> : undefined)}>
      {meta.text}
    </Tag>
  );
}
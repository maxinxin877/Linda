// minicoze-web/src/components/agentEval/StatusTag.tsx
import { Tag } from 'antd';
import type { ExperimentStatus, ItemStatus } from '../../types/agentEval';
import { EXPERIMENT_COLOR, EXPERIMENT_TEXT, ITEM_COLOR, ITEM_TEXT } from './evalStatus';

export default function ExperimentStatusTag({ status }: { status: ExperimentStatus }) {
  return <Tag color={EXPERIMENT_COLOR[status]}>{EXPERIMENT_TEXT[status]}</Tag>;
}

export function ItemStatusTag({ status }: { status: ItemStatus }) {
  return <Tag color={ITEM_COLOR[status]}>{ITEM_TEXT[status]}</Tag>;
}

export function EvaluatorTypeTag({ type }: { type: 'model' | 'code' }) {
  return type === 'model' ? <Tag color="blue">模型评估</Tag> : <Tag color="purple">代码评估</Tag>;
}

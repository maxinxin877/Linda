// minicoze-web/src/components/agentEval/ScoreCell.tsx
import { Progress, Space, Typography } from 'antd';
import type { ScoreRange } from '../../types/agentEval';

const { Text } = Typography;

/**
 * 实验级平均分。averageScore 后端已经按各评估器分数区间归一化到 0–1（文档 §5.14），
 * 所以这里只做百分比换算，绝不能再除以 100。
 * null 表示一条都没出分，显示「—」而不是 0 分 —— 0 分是「跑完且很差」，两者不能混。
 */
export function AverageScoreCell({ value }: { value: number | null }) {
  if (value === null || value === undefined) return <Text type="secondary">—</Text>;
  const percent = Math.round(value * 1000) / 10;
  return (
    <Space direction="vertical" size={0} style={{ width: 120 }}>
      <Text>{percent.toFixed(1)}%</Text>
      <Progress
        percent={percent}
        showInfo={false}
        size="small"
        strokeColor={percent >= 80 ? '#52c41a' : percent >= 50 ? '#faad14' : '#ff4d4f'}
      />
    </Space>
  );
}

/**
 * 单个评估器的原始分。量纲由它自己的 scoreRange 决定：
 * 模型评估默认 0–100、代码评估默认 0–1，直接显示 90 会被读成 90%，必须带上分母。
 */
export function RawScoreCell({ score, range }: { score: number | null; range: ScoreRange }) {
  if (score === null || score === undefined) return <Text type="danger">无</Text>;
  return (
    <Text>
      {score}
      <Text type="secondary" style={{ fontSize: 12 }}>
        {' / '}{range.max}
      </Text>
    </Text>
  );
}

export function ScoreRangeText({ range }: { range: ScoreRange }) {
  return <Text type="secondary" style={{ fontSize: 12 }}>{range.min} – {range.max}</Text>;
}

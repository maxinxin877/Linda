// minicoze-web/src/components/agentEval/ScoreRangeFields.tsx
import { Form, InputNumber } from 'antd';
import type { EvaluatorType } from '../../types/agentEval';

/** 后端缺省值：模型评估 0–100，代码评估 0–1 */
export const DEFAULT_SCORE_RANGE: Record<EvaluatorType, { min: number; max: number }> = {
  model: { min: 0, max: 100 },
  code: { min: 0, max: 1 }
};

/**
 * 分数区间。挂在 config 下面，因为后端就是把它放在 config 里。
 *
 * 只校验 max > min：文档 §5.8 里 scoreRange 是可选字段，留空由后端补默认值，
 * 前端不替它填，否则 PATCH 改代码评估器时会顺手把区间写死。
 */
export default function ScoreRangeFields({ namePrefix }: { namePrefix: (string | number)[] }) {
  // validator 的第一个参数是 rule 对象，拿不到 getFieldValue；要用 useFormInstance
  const form = Form.useFormInstance();
  return (
    <Form.Item label="分数区间" style={{ marginBottom: 0 }}>
      <div style={{ display: 'flex', gap: 8, alignItems: 'baseline' }}>
        <Form.Item name={[...namePrefix, 'min']} style={{ marginBottom: 8 }}>
          <InputNumber min={0} placeholder="0" style={{ width: 100 }} />
        </Form.Item>
        <span>–</span>
        <Form.Item
          name={[...namePrefix, 'max']}
          dependencies={[...namePrefix, 'min']}
          rules={[{
            validator: (_rule, value) => {
              if (value === undefined || value === null) return Promise.resolve();
              const min = form.getFieldValue([...namePrefix, 'min']);
              if (min !== undefined && min !== null && value <= min) {
                return Promise.reject(new Error('max 必须大于 min'));
              }
              return Promise.resolve();
            }
          }]}
          style={{ marginBottom: 8 }}
        >
          <InputNumber min={1} placeholder="100" style={{ width: 100 }} />
        </Form.Item>
      </div>
    </Form.Item>
  );
}

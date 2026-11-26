// minicoze-web/src/components/agentEval/CodeEvaluatorFields.tsx
import { Alert, Form, Input, Select, Typography } from 'antd';
import ScoreRangeFields from './ScoreRangeFields';

const { Text } = Typography;

/** 文档 §6.4：新建时预填可运行模板，用户改比从零写容易 */
export const CODE_TEMPLATE = [
  'def evaluate(input_text, expected_output, actual_output):',
  "    if not actual_output:",
  "        return 0, '没有返回内容'",
  "    if expected_output and expected_output in actual_output:",
  "        return 1, '命中预期输出'",
  "    return 0, '未命中预期输出'"
].join('\n');

/**
 * type = code 的 config 表单。
 *
 * 没有代码编辑器可用：依赖里只有 antd，没有 monaco / codemirror，所以就是等宽 TextArea。
 * 语法错误、函数抛异常都发生在执行阶段（该条记 failed，不影响其他条目），
 * 前端只能提前挡住「忘了定义 evaluate」这一种，它是参数错误、建的时候就 40000。
 */
export default function CodeEvaluatorFields() {
  return (
    <>
      <Form.Item
        label="语言"
        name={['config', 'language']}
        rules={[{ required: true, message: '请选择语言' }]}
      >
        <Select options={[{ value: 'python', label: 'Python' }]} />
      </Form.Item>

      <Form.Item
        label="打分函数"
        name={['config', 'code']}
        rules={[
          { required: true, whitespace: true, message: '请输入打分函数' },
          {
            validator: (_, value: string | undefined) => (
              value && value.includes('def evaluate(')
                ? Promise.resolve()
                : Promise.reject(new Error('必须定义 evaluate(input_text, expected_output, actual_output)'))
            )
          }
        ]}
      >
        <Input.TextArea
          rows={12}
          style={{ fontFamily: 'Consolas, Monaco, monospace', fontSize: 13 }}
          spellCheck={false}
        />
      </Form.Item>

      <Alert
        type="info"
        showIcon
        style={{ marginBottom: 16 }}
        message="返回值约定"
        description={
          <div style={{ fontSize: 12 }}>
            <div>入参：<Text code>input_text</Text> <Text code>expected_output</Text> <Text code>actual_output</Text></div>
            <div>返回：<Text code>(score, reason)</Text>，score 必须落在下面的分数区间内</div>
          </div>
        }
      />

      <ScoreRangeFields namePrefix={['config', 'scoreRange']} />
    </>
  );
}

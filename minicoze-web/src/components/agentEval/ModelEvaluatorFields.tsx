// minicoze-web/src/components/agentEval/ModelEvaluatorFields.tsx
import { useEffect, useState } from 'react';
import { Alert, Button, Form, Input, Select, Space, Typography } from 'antd';
import { getModelConfigs } from '../../api/agents';
import type { ModelConfig } from '../../api/agents';
import ScoreRangeFields from './ScoreRangeFields';

const { Text } = Typography;

/** 后端在执行时会把这三个占位符替换成实际内容（文档 5.8） */
const PLACEHOLDERS = ['{{input}}', '{{expectedOutput}}', '{{actualOutput}}'];

/**
 * type = model 的 config 表单。
 *
 * 模型只能选不能填：modelId 取的是模型管理里已配置的模型，手填一个不存在的 id
 * 建是能建成功（后端只校验非空），要到实验执行那一步才炸，而那时已经建了批次。
 * 所以这里给下拉，并且拉不到模型列表时明确提示，不让人对着空下拉瞎猜。
 */
export default function ModelEvaluatorFields() {
  const [models, setModels] = useState<ModelConfig[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);

  useEffect(() => {
    let ignore = false;
    getModelConfigs()
      .then((page) => {
        if (ignore) return;
        setModels(page.items ?? page.list ?? []);
      })
      .catch(() => {
        if (ignore) return;
        setModels([]);
        setLoadFailed(true);
      })
      .finally(() => {
        if (!ignore) setLoading(false);
      });
    return () => {
      ignore = true;
    };
  }, []);

  return (
    <>
      <Form.Item
        label="打分模型"
        name={['config', 'modelId']}
        rules={[{ required: true, message: '请选择打分模型' }]}
      >
        <Select
          showSearch
          optionFilterProp="label"
          loading={loading}
          placeholder="选择用于打分的模型"
          options={models.map((model) => ({
            value: model.id,
            label: model.providerName ? `${model.name}（${model.providerName}）` : model.name
          }))}
          notFoundContent={loading ? '加载中…' : '没有可选模型'}
        />
      </Form.Item>

      {loadFailed && (
        <Alert
          type="warning"
          showIcon
          message="模型列表加载失败"
          description="请确认模型管理里已配置可用模型后重试"
          style={{ marginBottom: 16 }}
        />
      )}

      <Form.Item
        label="评估提示词"
        name={['config', 'prompt']}
        rules={[
          { required: true, whitespace: true, message: '请输入评估提示词' },
          {
            validator: (_, value: string | undefined) => (
              value && value.includes('{{actualOutput}}')
                ? Promise.resolve()
                : Promise.reject(new Error('提示词必须包含 {{actualOutput}}，否则模型不知道要评什么'))
            )
          }
        ]}
      >
        <Input.TextArea rows={7} placeholder="让模型按什么标准打分" style={{ fontFamily: 'monospace' }} />
      </Form.Item>

      <Form.Item label=" " colon={false} style={{ marginTop: -12 }}>
        <Space size={4} wrap>
          <Text type="secondary" style={{ fontSize: 12 }}>
            插入占位符：
          </Text>
          {PLACEHOLDERS.map((token) => (
            <InsertPlaceholderButton key={token} token={token} />
          ))}
        </Space>
      </Form.Item>

      <ScoreRangeFields namePrefix={['config', 'scoreRange']} />
    </>
  );
}

/** 追加到提示词末尾：光标位置插入要做 ref 转发，这一期不值当 */
function InsertPlaceholderButton({ token }: { token: string }) {
  const form = Form.useFormInstance();
  return (
    <Button size="small" type="link" onClick={() => {
      const current = (form.getFieldValue(['config', 'prompt']) as string | undefined) ?? '';
      form.setFieldValue(['config', 'prompt'], current + token);
    }}>
      {token}
    </Button>
  );
}

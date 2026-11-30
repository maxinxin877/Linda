// minicoze-web/src/components/agentEval/EvaluatorFormDrawer.tsx
import { useEffect, useState } from 'react';
import { Alert, Button, Drawer, Form, Input, Radio, Space, Spin, theme } from 'antd';
import { createEvaluator, getEvaluator, updateEvaluator } from '../../api/agentEval';
import type {
  CodeEvaluatorConfig,
  EvaluatorRequest,
  EvaluatorType,
  EvaluatorVO,
  ModelEvaluatorConfig,
  UpdateEvaluatorRequest
} from '../../types/agentEval';
import { errorTextOf } from '../../utils/errorType';
import CodeEvaluatorFields, { CODE_TEMPLATE } from './CodeEvaluatorFields';
import ModelEvaluatorFields from './ModelEvaluatorFields';

interface EvaluatorFormDrawerProps {
  open: boolean;
  onClose: () => void;
  onSaved: (evaluator: EvaluatorVO) => void;
  /** 传了就是编辑；列表接口不返回 config，所以打开时要再拉一次详情 */
  editing?: EvaluatorVO | null;
}

interface FormValues {
  name: string;
  type: EvaluatorType;
  description?: string;
  config: ModelEvaluatorConfig | CodeEvaluatorConfig;
}

/** 切类型时的初始 config：文档 §6.3 要求清掉上一种类型的残留值 */
function initialConfig(type: EvaluatorType): ModelEvaluatorConfig | CodeEvaluatorConfig {
  return type === 'model'
    ? { modelId: '', prompt: '', scoreRange: { min: 0, max: 100 } }
    : { language: 'python', code: CODE_TEMPLATE, scoreRange: { min: 0, max: 1 } };
}

function EvaluatorFormDrawer({ open, onClose, onSaved, editing }: EvaluatorFormDrawerProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm<FormValues>();
  const [type, setType] = useState<EvaluatorType>('model');
  const [detailLoading, setDetailLoading] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    setFailure(null);

    if (!editing) {
      setType('model');
      form.setFieldsValue({ name: '', description: '', type: 'model', config: initialConfig('model') });
      return;
    }

    setType(editing.type);
    form.setFieldsValue({ name: editing.name, description: editing.description ?? '', type: editing.type });
    // 列表 VO 里没有 config（提示词和代码正文太长，后端不返回），要改就得拉详情
    setDetailLoading(true);
    let ignore = false;
    getEvaluator(editing.id, { silent: true })
      .then((detail) => {
        if (ignore) return;
        // 后端 EvaluatorDetailVO.config 是原样透传的裸配置（{modelId,prompt,scoreRange}
        // 或 {language,code,scoreRange}），没有外层 type/config 包装，直接填进表单即可
        form.setFieldsValue({ config: detail.config });
      })
      .catch((error: unknown) => {
        if (ignore) return;
        setFailure(errorTextOf(error, '评估器配置加载失败'));
      })
      .finally(() => {
        if (!ignore) setDetailLoading(false);
      });
    return () => {
      ignore = true;
    };
  }, [editing, form, open]);

  const submit = async () => {
    const values = await form.validateFields();
    setFailure(null);
    setSubmitting(true);
    try {
      const name = values.name.trim();
      const description = values.description?.trim();

      if (editing) {
        // 描述预填可见，用户删光就是要清空；后端 PATCH 空串=清空、不传=保持，所以空串也要传
        const body: UpdateEvaluatorRequest = { name, description: description ?? '', config: values.config };
        // PATCH 返回 Result<Void>（data=null），用原对象回填，列表随后重新拉
        await updateEvaluator(editing.id, body);
        onSaved(editing);
      } else {
        const request: EvaluatorRequest = values.type === 'model'
          ? { name, type: 'model', description, config: values.config as ModelEvaluatorConfig }
          : { name, type: 'code', description, config: values.config as CodeEvaluatorConfig };
        onSaved(await createEvaluator(request));
      }
    } catch (error: unknown) {
      setFailure(errorTextOf(error, '保存评估器失败'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Drawer
      title={editing ? '编辑评估器' : '新建评估器'}
      open={open}
      onClose={onClose}
      width={620}
      destroyOnClose
      footer={
        <Space style={{ display: 'flex', justifyContent: 'flex-end' }}>
          <Button onClick={onClose}>取消</Button>
          <Button type="primary" loading={submitting} disabled={detailLoading} onClick={submit}>
            {editing ? '保存' : '创建'}
          </Button>
        </Space>
      }
    >
      <Spin spinning={detailLoading}>
        <Form form={form} layout="vertical">
          <Form.Item
            label="名称"
            name="name"
            rules={[
              { required: true, whitespace: true, message: '请输入名称' },
              { max: 64, message: '名称不能超过 64 字符' }
            ]}
          >
            <Input placeholder="例如：准确性评估" maxLength={64} showCount />
          </Form.Item>

          {/* 编辑时锁死类型：换类型等于换整套 config 结构，历史实验的快照会解释不通 */}
          <Form.Item label="类型" name="type" rules={[{ required: true }]}>
            <Radio.Group
              disabled={!!editing}
              onChange={(event) => {
                const next = event.target.value as EvaluatorType;
                setType(next);
                form.setFieldsValue({ config: initialConfig(next) });
              }}
              options={[
                { value: 'model', label: '模型评估' },
                { value: 'code', label: '代码评估' }
              ]}
            />
          </Form.Item>

          <Form.Item
            label="说明"
            name="description"
            rules={[{ max: 500, message: '说明不能超过 500 字符' }]}
          >
            <Input.TextArea rows={2} placeholder="这个评估器判的是什么（可留空）" maxLength={500} showCount />
          </Form.Item>

          <div style={{ borderTop: `1px solid var(--line-default)`, margin: `${token.marginSM}px 0 ${token.marginMD}px` }} />

          {type === 'model' ? <ModelEvaluatorFields /> : <CodeEvaluatorFields />}
        </Form>

        {failure && <Alert type="error" showIcon message="操作失败" description={failure} />}
      </Spin>
    </Drawer>
  );
}

export default EvaluatorFormDrawer;

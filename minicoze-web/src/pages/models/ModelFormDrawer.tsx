// minicoze-web/src/pages/models/ModelFormDrawer.tsx
import { useEffect, useState } from 'react';
import { AutoComplete, Button, Drawer, Form, Input, InputNumber, Radio, Select, Space, Typography } from 'antd';
import { modelApi } from '@/api/model';
import { showSuccess } from '@/utils/message';
import type { ModelConfig, ModelProvider, ModelType } from '@/types/model';

interface Props {
  open: boolean;
  mode: 'create' | 'edit';
  record: ModelConfig | null;
  providers: ModelProvider[];
  onClose: () => void;
  onSaved: () => void;
}

interface FormValues {
  providerCode: string;
  name: string;
  modelName: string;
  modelType: ModelType;
  embeddingDim?: number;
  baseUrl?: string;
  apiKey?: string;
  remark?: string;
}

const API_KEY_RULE = {
  pattern: /^[A-Za-z0-9._-]{8,512}$/,
  message: 'Key 长度须为 8~512，且只能包含字母、数字、点、下划线、连字符'
};

/**
 * 新建 / 编辑模型（Drawer 560，复杂表单走侧边抽屉）。
 *
 * <p>编辑时：服务商、类型、维度不可改（后端只做变更检测，改则 40000）；
 * API Key 留空表示不修改（后端语义：不传即保持原值）。
 */
export default function ModelFormDrawer({ open, mode, record, providers, onClose, onSaved }: Props) {
  const [form] = Form.useForm<FormValues>();
  const [saving, setSaving] = useState(false);
  const isEdit = mode === 'edit';

  const modelType = Form.useWatch('modelType', form) ?? 'chat';
  const providerCode = Form.useWatch('providerCode', form);
  const selectedProvider = providers.find((item) => item.code === providerCode);

  useEffect(() => {
    if (!open) {
      return;
    }
    form.resetFields();
    if (isEdit && record) {
      form.setFieldsValue({
        providerCode: record.providerCode,
        name: record.name,
        modelName: record.modelName,
        modelType: record.modelType,
        embeddingDim: record.embeddingDim ?? undefined,
        baseUrl: record.baseUrl ?? undefined,
        remark: record.remark ?? undefined,
        apiKey: undefined
      });
    } else {
      form.setFieldsValue({ modelType: 'chat', providerCode: undefined });
    }
  }, [open, isEdit, record, form]);

  const submit = async () => {
    const values = await form.validateFields();
    setSaving(true);
    try {
      if (isEdit && record) {
        await modelApi.updateModel(record.id, {
          providerCode: values.providerCode,
          name: values.name.trim(),
          modelName: values.modelName.trim(),
          modelType: values.modelType,
          embeddingDim: values.modelType === 'embedding' ? values.embeddingDim : undefined,
          // 空串 = 清除模型级覆盖，回到"继承服务商默认地址"
          baseUrl: values.baseUrl?.trim() ?? '',
          apiKey: values.apiKey?.trim() ? values.apiKey.trim() : undefined,
          remark: values.remark?.trim() ?? ''
        });
        showSuccess('保存成功');
      } else {
        await modelApi.createModel({
          providerCode: values.providerCode,
          name: values.name.trim(),
          modelName: values.modelName.trim(),
          modelType: values.modelType,
          embeddingDim: values.modelType === 'embedding' ? values.embeddingDim : undefined,
          baseUrl: values.baseUrl?.trim() || undefined,
          apiKey: (values.apiKey ?? '').trim(),
          remark: values.remark?.trim() || undefined
        });
        showSuccess('创建成功');
      }
      onSaved();
    } catch {
      // 错误提示由 request 拦截器统一处理
    } finally {
      setSaving(false);
    }
  };

  return (
    <Drawer
      open={open}
      width={560}
      title={isEdit ? '编辑模型' : '新建模型'}
      onClose={onClose}
      destroyOnClose
      footer={
        <Space style={{ float: 'right' }}>
          <Button onClick={onClose}>取消</Button>
          <Button type="primary" loading={saving} onClick={() => void submit()}>
            保存
          </Button>
        </Space>
      }
    >
      <Form form={form} layout="vertical" requiredMark="optional">
        <Form.Item
          name="providerCode"
          label="服务商"
          rules={[{ required: true, message: '请选择服务商' }]}
        >
          <Select
            disabled={isEdit}
            placeholder="请选择服务商"
            options={providers.map((item) => ({
              value: item.code,
              label: item.status === 'active' ? item.name : `${item.name}（已停用）`
            }))}
          />
        </Form.Item>

        <Form.Item
          name="name"
          label="模型名称"
          rules={[{ required: true, message: '请输入模型名称' }, { max: 100, message: '最长 100 字符' }]}
        >
          <Input placeholder="请输入模型名称（同一账号下不可重复）" />
        </Form.Item>

        <Form.Item
          name="modelName"
          label="模型标识"
          extra="上游请求体里的 model 字段，如 deepseek-chat、text-embedding-v4"
          rules={[{ required: true, message: '请输入模型标识' }, { max: 100, message: '最长 100 字符' }]}
        >
          <AutoComplete
            placeholder="请输入模型标识"
            options={(selectedProvider?.suggestedModels ?? []).map((value) => ({ value }))}
            filterOption={(input, option) => String(option?.value ?? '').includes(input)}
          />
        </Form.Item>

        <Form.Item
          name="modelType"
          label="模型类型"
          extra={isEdit ? '类型与维度创建后不可修改，如需变更请删除后重建' : undefined}
          rules={[{ required: true, message: '请选择模型类型' }]}
        >
          <Radio.Group disabled={isEdit}>
            <Radio value="chat">对话</Radio>
            <Radio value="embedding">向量</Radio>
          </Radio.Group>
        </Form.Item>

        {modelType === 'embedding' ? (
          <Form.Item
            name="embeddingDim"
            label="向量维度"
            extra="必须与知识库索引维度一致（如 text-embedding-v4 为 1024）"
            rules={[{ required: true, message: '请输入向量维度' }]}
          >
            <InputNumber
              disabled={isEdit}
              min={1}
              max={8192}
              style={{ width: '100%' }}
              placeholder="请输入向量维度"
            />
          </Form.Item>
        ) : null}

        <Form.Item
          name="baseUrl"
          label="Base URL"
          extra={`只填 API 根地址，不要带 /chat/completions；留空则继承服务商${
            selectedProvider?.baseUrl ? `（${selectedProvider.baseUrl}）` : ''
          }`}
          rules={[
            { max: 255, message: '最长 255 字符' },
            {
              validator: (_, value?: string) =>
                !value || value.trim().startsWith('http')
                  ? Promise.resolve()
                  : Promise.reject(new Error('请填写以 http(s):// 开头的地址'))
            }
          ]}
        >
          <Input placeholder="https://api.deepseek.com/v1" />
        </Form.Item>

        <Form.Item
          name="apiKey"
          label="API Key"
          extra={isEdit ? '留空表示不修改；修改后旧 Key 立即失效' : '加密入库，只显示前 4 位，任何接口都不会返回明文'}
          rules={isEdit ? [API_KEY_RULE] : [{ required: true, message: '请输入 API Key' }, API_KEY_RULE]}
        >
          <Input.Password placeholder={isEdit ? '留空表示不修改' : '请输入 API Key'} autoComplete="new-password" />
        </Form.Item>

        <Form.Item name="remark" label="备注" rules={[{ max: 500, message: '最长 500 字符' }]}>
          <Input.TextArea rows={3} placeholder="选填，例如：生产环境 / 测试用" maxLength={500} showCount />
        </Form.Item>

        {isEdit ? (
          <Typography.Text type="secondary">
            当前 Key：{record?.apiKeyPrefix ?? '-'}；如需更换请直接填写新的 Key。
          </Typography.Text>
        ) : null}
      </Form>
    </Drawer>
  );
}

// minicoze-web/src/pages/models/ProviderFormModal.tsx
import { useEffect, useState } from 'react';
import { Button, Form, Input, Modal, Select } from 'antd';
import { modelApi } from '@/api/model';
import { showSuccess } from '@/utils/message';
import type { ModelProvider, ModelStatus } from '@/types/model';

interface Props {
  open: boolean;
  mode: 'create' | 'edit';
  record: ModelProvider | null;
  onClose: () => void;
  onSaved: () => void;
}

interface FormValues {
  code: string;
  name: string;
  protocol: string;
  baseUrl: string;
  icon?: string;
  description?: string;
  status?: ModelStatus;
}

/**
 * 新建 / 编辑服务商（Modal 520）。
 *
 * <p>编码与协议是跨模块契约（`agent_version.model_provider` 按 code 等值匹配），
 * 创建后不可修改；内置服务商走不到这里（后端 44008）。
 */
export default function ProviderFormModal({ open, mode, record, onClose, onSaved }: Props) {
  const [form] = Form.useForm<FormValues>();
  const [saving, setSaving] = useState(false);
  const isEdit = mode === 'edit';

  useEffect(() => {
    if (!open) {
      return;
    }
    form.resetFields();
    if (isEdit && record) {
      form.setFieldsValue({
        code: record.code,
        name: record.name,
        protocol: record.protocol,
        baseUrl: record.baseUrl,
        icon: record.icon ?? undefined,
        description: record.description ?? undefined,
        status: record.status
      });
    } else {
      form.setFieldsValue({ protocol: 'openai', status: 'active' });
    }
  }, [open, isEdit, record, form]);

  const submit = async () => {
    const values = await form.validateFields();
    setSaving(true);
    try {
      if (isEdit && record) {
        await modelApi.updateProvider(record.id, {
          code: values.code,
          protocol: values.protocol,
          name: values.name.trim(),
          baseUrl: values.baseUrl.trim(),
          icon: values.icon?.trim() || '',
          description: values.description?.trim() || '',
          status: values.status
        });
        showSuccess('保存成功');
      } else {
        await modelApi.createProvider({
          code: values.code.trim(),
          name: values.name.trim(),
          protocol: values.protocol,
          baseUrl: values.baseUrl.trim(),
          icon: values.icon?.trim() || undefined,
          description: values.description?.trim() || undefined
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
    <Modal
      open={open}
      title={isEdit ? '编辑服务商' : '新建服务商'}
      width={520}
      onCancel={onClose}
      destroyOnClose
      footer={
        <>
          <Button onClick={onClose}>取消</Button>
          <Button type="primary" loading={saving} onClick={() => void submit()}>
            确认
          </Button>
        </>
      }
    >
      <Form form={form} layout="vertical" requiredMark="optional">
        <Form.Item
          name="code"
          label="服务商编码"
          extra="小写字母开头，仅 a-z 0-9 _ -；创建后不可修改（跨模块按它匹配）"
          rules={
            isEdit
              ? []
              : [
                  { required: true, message: '请输入服务商编码' },
                  {
                    pattern: /^[a-z][a-z0-9_-]{1,49}$/,
                    message: '须以小写字母开头，长度 2~50，仅含小写字母、数字、下划线、连字符'
                  }
                ]
          }
        >
          <Input disabled={isEdit} placeholder="例如 minimax" />
        </Form.Item>

        <Form.Item
          name="name"
          label="服务商名称"
          rules={[{ required: true, message: '请输入服务商名称' }, { max: 50, message: '最长 50 字符' }]}
        >
          <Input placeholder="例如 MiniMax" />
        </Form.Item>

        <Form.Item name="protocol" label="接入协议" initialValue="openai">
          <Input disabled />
        </Form.Item>

        <Form.Item
          name="baseUrl"
          label="默认 Base URL"
          extra="只填 API 根地址，如 https://api.deepseek.com/v1"
          rules={[{ required: true, message: '请输入 Base URL' }, { max: 255, message: '最长 255 字符' }]}
        >
          <Input placeholder="https://api.example.com/v1" />
        </Form.Item>

        {isEdit ? (
          <Form.Item name="status" label="状态">
            <Select
              options={[
                { value: 'active', label: '启用' },
                { value: 'disabled', label: '停用' }
              ]}
            />
          </Form.Item>
        ) : null}

        <Form.Item name="icon" label="图标 URL" rules={[{ max: 255, message: '最长 255 字符' }]}>
          <Input placeholder="选填" />
        </Form.Item>

        <Form.Item
          name="description"
          label="描述"
          rules={[{ max: 500, message: '最长 500 字符' }]}
        >
          <Input.TextArea rows={3} placeholder="选填" maxLength={500} showCount />
        </Form.Item>
      </Form>
    </Modal>
  );
}

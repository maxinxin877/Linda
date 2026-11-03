// minicoze-web/src/pages/models/ResetKeyModal.tsx
import { useEffect, useState } from 'react';
import { Alert, Button, Form, Input, Modal, Typography } from 'antd';
import { modelApi } from '@/api/model';
import { showSuccess } from '@/utils/message';
import type { ModelConfig } from '@/types/model';

interface Props {
  open: boolean;
  record: ModelConfig | null;
  onClose: () => void;
  onSaved: () => void;
}

interface FormValues {
  apiKey: string;
}

/** 重置 API Key（Modal 520）：覆盖密文四列，旧 Key 立即失效 */
export default function ResetKeyModal({ open, record, onClose, onSaved }: Props) {
  const [form] = Form.useForm<FormValues>();
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (open) {
      form.resetFields();
    }
  }, [open, form]);

  const submit = async () => {
    const values = await form.validateFields();
    if (!record) {
      return;
    }
    setSaving(true);
    try {
      await modelApi.resetApiKey(record.id, values.apiKey.trim());
      showSuccess('重置成功');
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
      title="重置 API Key"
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
      <Alert
        type="warning"
        showIcon
        message="覆盖后旧 Key 立即失效，需到上游服务商处确认是否吊销"
        style={{ marginBottom: 16 }}
      />
      <Typography.Paragraph type="secondary">
        模型：{record?.name ?? '-'}（当前 Key：{record?.apiKeyPrefix ?? '-'}）
      </Typography.Paragraph>
      <Form form={form} layout="vertical">
        <Form.Item
          name="apiKey"
          label="新的 API Key"
          rules={[
            { required: true, message: '请输入新的 API Key' },
            {
              pattern: /^[A-Za-z0-9._-]{8,512}$/,
              message: 'Key 长度须为 8~512，且只能包含字母、数字、点、下划线、连字符'
            }
          ]}
        >
          <Input.Password placeholder="请输入新的 API Key" autoComplete="new-password" />
        </Form.Item>
      </Form>
    </Modal>
  );
}

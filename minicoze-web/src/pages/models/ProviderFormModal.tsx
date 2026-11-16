// minicoze-web/src/pages/models/ProviderFormModal.tsx
import { useEffect, useState } from 'react';
import { Button, Form, Input, Modal, Select, Space } from 'antd';
import { modelApi } from '@/api/model';
import FileUploader from '@/components/FileUploader';
import { providerIconSrc } from '@/components/ProviderLogo';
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

        <Form.Item
          name="protocol"
          label="接入协议"
          initialValue="openai"
          extra={
            isEdit
              ? '创建后不可修改（跨模块按创建时的协议解析调用方式）'
              : 'openai = OpenAI 兼容（/chat/completions）；anthropic = Anthropic Messages（/messages，x-api-key）'
          }
        >
          <Select
            disabled={isEdit}
            options={[
              { value: 'openai', label: 'openai（OpenAI 兼容）' },
              { value: 'anthropic', label: 'anthropic（Anthropic Messages）' }
            ]}
          />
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

        <Form.Item
          name="icon"
          label="图标"
          extra="上传图片作为图标（存 fileId，走 /upload/files/{id}/raw 渲染）；留空则用内置品牌图标"
        >
          <IconUploader />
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

/**
 * 图标上传（受 antd Form 控制的受控组件：由 Form.Item 注入 value / onChange）。
 *
 * <p>存的是上传接口返回的 **fileId**，不是 OSS 裸 URL —— 桶是私有的，
 * 裸 URL 在浏览器里只会 403；fileId 走 `/upload/files/{id}/raw`，由服务端带凭据读并设 inline。
 */
function IconUploader({
  value,
  onChange
}: {
  value?: string;
  onChange?: (value?: string) => void;
}) {
  const src = providerIconSrc(value);

  return (
    <Space size={12} align="center" wrap>
      {src ? (
        <img
          src={src}
          alt="图标预览"
          style={{
            width: 40,
            height: 40,
            borderRadius: 10,
            objectFit: 'cover',
            border: '1px solid var(--line-default, #edeff3)'
          }}
        />
      ) : (
        <span
          style={{
            width: 40,
            height: 40,
            borderRadius: 10,
            border: '1px dashed var(--line-default, #edeff3)',
            display: 'inline-flex',
            alignItems: 'center',
            justifyContent: 'center',
            fontSize: 12,
            color: 'var(--text-secondary, #7c6f77)'
          }}
        >
          无
        </span>
      )}

      <FileUploader
        type="image"
        maxSizeMB={2}
        buttonText={value ? '重新上传' : '上传图标'}
        onSuccess={(info) => onChange?.(info.fileId)}
      />

      {value ? (
        <Button type="link" size="small" onClick={() => onChange?.(undefined)}>
          移除
        </Button>
      ) : null}
    </Space>
  );
}

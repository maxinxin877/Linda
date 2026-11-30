// minicoze-web/src/components/plugin/CreatePluginModal.tsx
import { useState } from 'react';
import { Alert, Button, Form, Input, Modal, theme } from 'antd';
import { createPlugin } from '../../api/plugin';
import type { CreatePluginRequest, PluginDetailVO } from '../../types/plugin';
import { errorTextOf } from '../../utils/errorType';

interface CreatePluginModalProps {
  open: boolean;
  onClose: () => void;
  onCreated: (detail: PluginDetailVO) => void;
}

function CreatePluginModal({ open, onClose, onCreated }: CreatePluginModalProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm<CreatePluginRequest>();
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  const submit = async () => {
    // 校验交给 AntD，这里只管发请求
    const values = await form.validateFields();
    setFailure(null);
    setSubmitting(true);
    try {
      onCreated(await createPlugin(values));
    } catch (error: unknown) {
      // 编码重复返回 409，toast 由拦截器弹，这里补一条内联原因方便她照着改
      setFailure(errorTextOf(error, '创建插件失败'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title="新建插件"
      open={open}
      onCancel={onClose}
      destroyOnClose
      footer={[
        <Button key="cancel" onClick={onClose}>
          取消
        </Button>,
        <Button key="submit" type="primary" loading={submitting} onClick={submit}>
          创建
        </Button>
      ]}
    >
      <Form form={form} layout="vertical" style={{ marginTop: token.marginMD }}>
        <Form.Item
          label="插件名称"
          name="name"
          rules={[
            { required: true, whitespace: true, message: '请输入插件名称' },
            { max: 50, message: '名称不能超过 50 字符' }
          ]}
        >
          <Input placeholder="例如：天气查询" />
        </Form.Item>
        <Form.Item
          label="插件编码"
          name="code"
          extra="全局唯一，同时作为工具命名前缀；建议小写字母加下划线，创建后不可修改"
          rules={[
            { required: true, whitespace: true, message: '请输入插件编码' },
            { max: 64, message: '编码不能超过 64 字符' }
          ]}
        >
          <Input placeholder="例如：weather_query" />
        </Form.Item>
        <Form.Item
          label="描述"
          name="description"
          rules={[{ max: 500, message: '描述不能超过 500 字符' }]}
        >
          <Input.TextArea rows={3} placeholder="这个插件能做什么" />
        </Form.Item>
        {/* V1.6.9 之后 plugin.icon 是 TEXT 列，可放前端压缩过的 base64 data URL，不再是 VARCHAR(255) */}
        <Form.Item
          label="图标"
          name="icon"
          extra="可填外链，也可以填 base64 data URL；留空则使用内置图标"
          rules={[{ max: 100000, message: '图标内容过长' }]}
        >
          <Input placeholder="https://example.com/icon.png" />
        </Form.Item>
      </Form>

      {failure && (
        <Alert type="error" showIcon message="创建失败" description={failure} />
      )}
    </Modal>
  );
}

export default CreatePluginModal;

// minicoze-web/src/components/plugin/EditPluginModal.tsx
import { useEffect, useState } from 'react';
import { Alert, Button, Form, Input, Modal, Typography, theme } from 'antd';
import { updatePlugin } from '../../api/plugin';
import type { PluginDetailVO } from '../../types/plugin';
import { errorTextOf } from '../../utils/errorType';

const { Text } = Typography;

interface EditPluginModalProps {
  open: boolean;
  plugin: PluginDetailVO;
  onClose: () => void;
  onUpdated: (detail: PluginDetailVO) => void;
}

interface FormValues {
  name: string;
  description?: string;
  icon?: string;
}

/**
 * 编辑插件。
 *
 * 只编辑名称 / 描述 / 图标，编码作为只读信息展示：
 * plugin.code 是工具全名 {pluginCode}__{toolCode} 的前半段，Agent 绑定时
 * 已经把它下发给 Python 与工作流引擎了，改掉会让所有已绑定的 Agent
 * 在下一次对话时拼出一个执行侧不存在的工具名。要换编码只能新建一个插件。
 */
function EditPluginModal({ open, plugin, onClose, onUpdated }: EditPluginModalProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm<FormValues>();
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    setFailure(null);
    form.setFieldsValue({
      name: plugin.name,
      // null 转成空串，否则 Input 会显示成受控的 null 警告
      description: plugin.description ?? '',
      icon: plugin.icon ?? ''
    });
  }, [open, plugin, form]);

  const submit = async () => {
    const values = await form.validateFields();
    setFailure(null);
    setSubmitting(true);
    try {
      onUpdated(
        await updatePlugin(plugin.id, {
          name: values.name.trim(),
          // 后端 PUT 是全量覆盖，空串必须转成 null，否则库里会存一个空字符串描述，
          // 详情页的 `description || '暂无描述'` 虽然能兜住，但别的地方判断空值要靠 = ''
          description: values.description?.trim() ? values.description.trim() : null,
          icon: values.icon?.trim() ? values.icon.trim() : null
        })
      );
    } catch (error: unknown) {
      setFailure(errorTextOf(error, '保存插件失败'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title="编辑插件"
      open={open}
      onCancel={onClose}
      destroyOnClose
      footer={[
        <Button key="cancel" onClick={onClose}>
          取消
        </Button>,
        <Button key="submit" type="primary" loading={submitting} onClick={submit}>
          保存
        </Button>
      ]}
    >
      <Form form={form} layout="vertical" style={{ marginTop: token.marginMD }}>
        <Form.Item label="插件编码">
          <Text code>{plugin.code}</Text>
          <div>
            <Text type="secondary" style={{ fontSize: token.fontSizeSM }}>
              编码是工具名的前缀，创建后不可修改；要换编码请新建插件
            </Text>
          </div>
        </Form.Item>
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
          label="描述"
          name="description"
          rules={[{ max: 500, message: '描述不能超过 500 字符' }]}
        >
          <Input.TextArea rows={3} placeholder="这个插件能做什么" />
        </Form.Item>
        {/* V1.6.9 之后 plugin.icon 是 TEXT，可以放前端压缩过的 base64 data URL */}
        <Form.Item
          label="图标"
          name="icon"
          extra="可填外链，也可以填 base64 data URL；留空则使用内置图标"
          rules={[{ max: 100000, message: '图标内容过长' }]}
        >
          <Input.TextArea rows={2} placeholder="https://example.com/icon.png" />
        </Form.Item>
      </Form>

      {failure && <Alert type="error" showIcon message="保存失败" description={failure} />}
    </Modal>
  );
}

export default EditPluginModal;

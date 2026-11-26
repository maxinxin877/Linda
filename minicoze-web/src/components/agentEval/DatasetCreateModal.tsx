// minicoze-web/src/components/agentEval/DatasetCreateModal.tsx
import { useEffect, useState } from 'react';
import { Alert, Button, Form, Input, Modal, theme } from 'antd';
import { createDataset, updateDataset } from '../../api/agentEval';
import type { DatasetVO } from '../../types/agentEval';
import { errorTextOf } from '../../utils/errorType';

interface DatasetCreateModalProps {
  open: boolean;
  onClose: () => void;
  onSaved: (dataset: DatasetVO) => void;
  /** 传了就是改名（PATCH），不传就是新建（POST） */
  editing?: DatasetVO | null;
}

interface FormValues {
  name: string;
  description?: string;
}

/**
 * 评测集的新建与改名共用一个弹窗。
 *
 * 改名走 PATCH：只传填过的字段，没动的保持原值，所以 description 为空时不能传空串过去，
 * 得连字段一起省略 —— 传空串会被后端理解成「把描述清空」。
 */
function DatasetCreateModal({ open, onClose, onSaved, editing }: DatasetCreateModalProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm<FormValues>();
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    setFailure(null);
    form.setFieldsValue({
      name: editing?.name ?? '',
      description: editing?.description ?? ''
    });
  }, [editing, form, open]);

  const submit = async () => {
    const values = await form.validateFields();
    setFailure(null);
    setSubmitting(true);
    try {
      const name = values.name.trim();
      const description = values.description?.trim();
      if (editing) {
        // PATCH 返回 Result<Void>（data=null），拿不到 VO；用原对象回填，列表随后会重新拉
        await updateDataset(editing.id, description ? { name, description } : { name });
        onSaved(editing);
      } else {
        const saved = await createDataset(description ? { name, description } : { name });
        onSaved(saved);
      }
    } catch (error: unknown) {
      setFailure(errorTextOf(error, editing ? '保存评测集失败' : '创建评测集失败'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title={editing ? '编辑评测集' : '新建评测集'}
      open={open}
      onCancel={onClose}
      destroyOnClose
      footer={[
        <Button key="cancel" onClick={onClose}>
          取消
        </Button>,
        <Button key="submit" type="primary" loading={submitting} onClick={submit}>
          {editing ? '保存' : '创建'}
        </Button>
      ]}
    >
      <Form form={form} layout="vertical" style={{ marginTop: token.marginMD }}>
        <Form.Item
          label="名称"
          name="name"
          rules={[
            { required: true, whitespace: true, message: '请输入评测集名称' },
            { max: 64, message: '名称不能超过 64 字符' }
          ]}
        >
          <Input placeholder="例如：退货政策回归集" maxLength={64} showCount />
        </Form.Item>

        <Form.Item
          label="描述"
          name="description"
          rules={[{ max: 500, message: '描述不能超过 500 字符' }]}
        >
          <Input.TextArea rows={3} placeholder="这批数据覆盖什么场景（可留空）" maxLength={500} showCount />
        </Form.Item>
      </Form>

      {failure && (
        <Alert style={{ marginTop: token.marginSM }} type="error" showIcon message="操作失败" description={failure} />
      )}
    </Modal>
  );
}

export default DatasetCreateModal;

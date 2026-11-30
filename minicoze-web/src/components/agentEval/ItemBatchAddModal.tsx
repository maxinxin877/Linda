// minicoze-web/src/components/agentEval/ItemBatchAddModal.tsx
import { useState } from 'react';
import { Alert, Button, Form, Input, Modal, Typography, theme } from 'antd';
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import { createDatasetItems } from '../../api/agentEval';
import type { DatasetItemInput, DatasetItemVO } from '../../types/agentEval';
import { errorTextOf } from '../../utils/errorType';
import { showWarning } from '../../utils/message';

const { Text } = Typography;

/** 文档 5.6：单次最多 50 条，超出直接 40000 */
const MAX_PER_REQUEST = 50;

interface ItemBatchAddModalProps {
  open: boolean;
  datasetId: string;
  onClose: () => void;
  onAdded: (added: DatasetItemVO[]) => void;
}

interface FormValues {
  items: DatasetItemInput[];
}

/** 超过 50 条时前端切片串行发：并发发会让后端的 itemCount 更新顺序不确定 */
function chunk<T>(list: T[], size: number): T[][] {
  const result: T[][] = [];
  for (let index = 0; index < list.length; index += size) {
    result.push(list.slice(index, index + size));
  }
  return result;
}

function ItemBatchAddModal({ open, datasetId, onClose, onAdded }: ItemBatchAddModalProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm<FormValues>();
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  const submit = async () => {
    const values = await form.validateFields();
    const rows = (values.items ?? [])
      .map((row) => ({
        input: row.input.trim(),
        expectedOutput: row.expectedOutput?.trim() || undefined,
        remark: row.remark?.trim() || undefined
      }))
      .filter((row) => row.input.length > 0);

    setFailure(null);
    setSubmitting(true);
    const created: DatasetItemVO[] = [];
    try {
      for (const group of chunk(rows, MAX_PER_REQUEST)) {
        const batch = await createDatasetItems(datasetId, { items: group });
        created.push(...batch);
      }
      form.resetFields();
      onAdded(created);
    } catch (error: unknown) {
      if (created.length > 0) {
        // 前面的批次已入库：先关弹窗刷新列表让数据可见，再提示剩余批次失败，不能装作全没发生
        form.resetFields();
        onAdded(created);
        showWarning(`已添加 ${created.length} 条，其余批次失败：${errorTextOf(error, '新增条目失败')}`);
      } else {
        setFailure(errorTextOf(error, '新增条目失败'));
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title="批量新增条目"
      open={open}
      onCancel={onClose}
      destroyOnClose
      width={760}
      footer={[
        <Button key="cancel" onClick={onClose}>
          取消
        </Button>,
        <Button key="submit" type="primary" loading={submitting} onClick={submit}>
          添加
        </Button>
      ]}
    >
      <Form form={form} layout="vertical" initialValues={{ items: [{ input: '' }] }}>
        <Form.List name="items">
          {(fields, { add, remove }) => (
            <>
              {fields.map((field, index) => (
                <div
                  key={field.key}
                  style={{
                    border: '1px solid var(--line-default)',
                    borderRadius: token.borderRadius,
                    padding: token.paddingSM,
                    marginBottom: token.marginSM
                  }}
                >
                  {/* 固定宽度相加会超出弹窗可用宽度（最后一列被挤出卡片），改用 fr 按比例分配、minmax(0,…) 防止内容撑破网格 */}
                  <div
                    style={{
                      display: 'grid',
                      gridTemplateColumns: 'minmax(0, 2fr) minmax(0, 2fr) minmax(0, 1fr) auto',
                      columnGap: token.marginSM,
                      alignItems: 'start'
                    }}
                  >
                    <Form.Item
                      {...field}
                      key={`input-${field.key}`}
                      name={[field.name, 'input']}
                      label={`第 ${index + 1} 条 · 输入`}
                      rules={[
                        { required: true, whitespace: true, message: '输入不能为空' },
                        { max: 32000, message: '输入不能超过 32000 字符' }
                      ]}
                      style={{ marginBottom: token.marginXS, minWidth: 0 }}
                    >
                      <Input.TextArea rows={2} placeholder="发给智能体的一句话" style={{ width: '100%' }} />
                    </Form.Item>

                    <Form.Item
                      {...field}
                      key={`expected-${field.key}`}
                      name={[field.name, 'expectedOutput']}
                      label="预期输出"
                      rules={[{ max: 32000, message: '预期输出不能超过 32000 字符' }]}
                      style={{ marginBottom: token.marginXS, minWidth: 0 }}
                    >
                      <Input.TextArea rows={2} placeholder="可留空" style={{ width: '100%' }} />
                    </Form.Item>

                    <Form.Item
                      {...field}
                      key={`remark-${field.key}`}
                      name={[field.name, 'remark']}
                      label="备注"
                      rules={[{ max: 500, message: '备注不能超过 500 字符' }]}
                      style={{ marginBottom: token.marginXS, minWidth: 0 }}
                    >
                      <Input placeholder="可留空" style={{ width: '100%' }} />
                    </Form.Item>

                    {fields.length > 1 && (
                      <Button
                        type="text"
                        danger
                        icon={<DeleteOutlined />}
                        onClick={() => remove(field.name)}
                        aria-label="删除这一条"
                        style={{ marginTop: 30 }}
                      />
                    )}
                  </div>
                </div>
              ))}

              <Button type="dashed" block icon={<PlusOutlined />} onClick={() => add({ input: '' })}>
                加一条
              </Button>
            </>
          )}
        </Form.List>
      </Form>

      <Text type="secondary" style={{ fontSize: 12 }}>
        单次上限 {MAX_PER_REQUEST} 条，超出会自动分批提交。
      </Text>

      {failure && (
        <Alert style={{ marginTop: token.marginSM }} type="error" showIcon message="操作失败" description={failure} />
      )}
    </Modal>
  );
}

export default ItemBatchAddModal;

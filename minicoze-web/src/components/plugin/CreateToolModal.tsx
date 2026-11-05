// minicoze-web/src/components/plugin/CreateToolModal.tsx
import { useState } from 'react';
import {
  Alert,
  Button,
  Form,
  Input,
  Modal,
  Radio,
  Select,
  Space,
  Switch,
  theme
} from 'antd';
import { MinusCircleOutlined, PlusOutlined } from '@ant-design/icons';
import { createPluginTool } from '../../api/plugin';
import type { JsonSchema, PluginDetailVO } from '../../types/plugin';
import { buildSchema } from '../../utils/jsonSchemaForm';
import type { SchemaRow, SchemaType } from '../../utils/jsonSchemaForm';
import { errorTextOf } from '../../utils/errorType';

const TYPE_OPTIONS: Array<{ label: string; value: SchemaType }> = [
  { label: '字符串 string', value: 'string' },
  { label: '整数 integer', value: 'integer' },
  { label: '数字 number', value: 'number' },
  { label: '布尔 boolean', value: 'boolean' },
  { label: '数组 array', value: 'array' },
  { label: '对象 object', value: 'object' }
];

interface CreateToolModalProps {
  open: boolean;
  pluginId: string;
  pluginName: string;
  onClose: () => void;
  onCreated: (detail: PluginDetailVO) => void;
}

/** 「按字段填」一行的表单形状 */
interface ToolFormValues {
  name: string;
  code: string;
  description: string;
  rows?: SchemaRow[];
  parametersText?: string;
  outputSchemaText?: string;
}

function parseJsonObject(text?: string): JsonSchema | null {
  if (!text || !text.trim()) return null;
  const parsed = JSON.parse(text);
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
  return parsed as JsonSchema;
}

function CreateToolModal({ open, pluginId, pluginName, onClose, onCreated }: CreateToolModalProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm<ToolFormValues>();
  const [byFields, setByFields] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  const buildParameters = (values: ToolFormValues): JsonSchema => {
    if (byFields) return buildSchema(values.rows ?? []);
    const parsed = parseJsonObject(values.parametersText);
    if (!parsed) throw new Error('输入参数必须是合法 JSON 对象');
    return parsed;
  };

  const submit = async () => {
    const values = await form.validateFields();
    setFailure(null);
    setSubmitting(true);
    try {
      const rows = values.rows ?? [];
      const names = rows.map((row) => row.name.trim());
      if (byFields && new Set(names).size !== names.length) throw new Error('参数名不能重复');
      const parameters = buildParameters(values);
      let outputSchema: JsonSchema | undefined;
      try {
        outputSchema = parseJsonObject(values.outputSchemaText) ?? undefined;
      } catch {
        throw new Error('输出参数不是合法 JSON');
      }
      onCreated(
        await createPluginTool(pluginId, {
          name: values.name,
          code: values.code,
          description: values.description,
          parameters,
          outputSchema
        })
      );
    } catch (error: unknown) {
      // 本地抛的 Error 走 errorTextOf 会原样返回它的 message，和后端原因同等对待
      setFailure(errorTextOf(error, '创建工具失败'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title={`在「${pluginName}」下新建工具`}
      open={open}
      onCancel={onClose}
      width={680}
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
          label="工具名称"
          name="name"
          rules={[
            { required: true, whitespace: true, message: '请输入工具名称' },
            { max: 50, message: '名称不能超过 50 字符' }
          ]}
        >
          <Input placeholder="例如：查实时天气" />
        </Form.Item>
        <Form.Item
          label="工具编码"
          name="code"
          extra="在同一插件内唯一，Agent 侧按它发起调用"
          rules={[
            { required: true, whitespace: true, message: '请输入工具编码' },
            { max: 64, message: '编码不能超过 64 字符' }
          ]}
        >
          <Input placeholder="例如：get_weather" />
        </Form.Item>
        {/* DDL 里 description NOT NULL，且这段文字是给模型看的，不能省 */}
        <Form.Item
          label="工具描述"
          name="description"
          extra="这段文字会交给模型，决定它会不会选这个工具"
          rules={[
            { required: true, whitespace: true, message: '请输入工具描述' },
            { max: 1000, message: '描述不能超过 1000 字符' }
          ]}
        >
          <Input.TextArea rows={2} placeholder="按城市名查询当前天气，返回温度和天气状况" />
        </Form.Item>

        <Form.Item label="输入参数" extra="JSON Schema。按字段填只能生成一层结构，复杂结构请直接写 JSON">
          <Radio.Group
            value={byFields}
            onChange={(e) => setByFields(e.target.value)}
            options={[
              { label: '按字段填', value: true },
              { label: '直接写 JSON', value: false }
            ]}
            optionType="button"
          />
        </Form.Item>

        {byFields ? (
          <Form.List name="rows">
            {(listFields, { add, remove }) => (
              <>
                {listFields.map((rowField) => (
                  <Space key={rowField.key} align="baseline" style={{ display: 'flex', marginBottom: 4 }}>
                    <Form.Item
                      name={[rowField.name, 'name']}
                      rules={[{ required: true, whitespace: true, message: '参数名' }]}
                      noStyle
                    >
                      <Input placeholder="参数名" style={{ width: 140 }} />
                    </Form.Item>
                    <Form.Item name={[rowField.name, 'type']} initialValue="string" noStyle>
                      <Select style={{ width: 140 }} options={TYPE_OPTIONS} />
                    </Form.Item>
                    <Form.Item name={[rowField.name, 'description']} noStyle>
                      <Input placeholder="说明（给模型看）" style={{ width: 180 }} />
                    </Form.Item>
                    <Form.Item name={[rowField.name, 'required']} valuePropName="checked" noStyle>
                      <Switch checkedChildren="必填" unCheckedChildren="选填" />
                    </Form.Item>
                    <Button
                      type="text"
                      danger
                      icon={<MinusCircleOutlined />}
                      onClick={() => remove(rowField.name)}
                    />
                  </Space>
                ))}
                <Button
                  block
                  type="dashed"
                  icon={<PlusOutlined />}
                  onClick={() => add({ name: '', type: 'string' as SchemaType, required: false })}
                >
                  添加字段
                </Button>
              </>
            )}
          </Form.List>
        ) : (
          <Form.Item
            name="parametersText"
            rules={[
              {
                validator: (_, value: string) => {
                  if (!value || !value.trim()) return Promise.reject(new Error('输入参数不能为空'));
                  try {
                    const parsed = JSON.parse(value);
                    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
                      return Promise.reject(new Error('必须是 JSON 对象'));
                    }
                    return Promise.resolve();
                  } catch {
                    return Promise.reject(new Error('不是合法 JSON'));
                  }
                }
              }
            ]}
          >
            <Input.TextArea
              rows={6}
              placeholder={'{\n  "type": "object",\n  "properties": {\n    "city": { "type": "string", "description": "城市名" }\n  },\n  "required": ["city"]\n}'}
            />
          </Form.Item>
        )}

        <Form.Item
          label="输出参数"
          name="outputSchemaText"
          extra="可留空；后端该列允许 NULL"
          rules={[
            {
              validator: (_, value: string) => {
                if (!value || !value.trim()) return Promise.resolve();
                try {
                  parseJsonObject(value);
                  return Promise.resolve();
                } catch {
                  return Promise.reject(new Error('不是合法 JSON'));
                }
              }
            }
          ]}
        >
          <Input.TextArea rows={3} placeholder="选填，JSON 对象" />
        </Form.Item>
      </Form>

      {failure && (
        <Alert style={{ marginTop: token.marginMD }} type="error" showIcon message="创建失败" description={failure} />
      )}
    </Modal>
  );
}

export default CreateToolModal;

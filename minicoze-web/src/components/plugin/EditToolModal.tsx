// minicoze-web/src/components/plugin/EditToolModal.tsx
import { useEffect, useState } from 'react';
import {
  Alert,
  Button,
  Form,
  Input,
  InputNumber,
  Modal,
  Select,
  Space,
  Typography,
  theme
} from 'antd';
import { updatePluginTool } from '../../api/plugin';
import type {
  HttpConfig,
  HttpMethod,
  JsonSchema,
  PluginDetailVO,
  PluginToolVO
} from '../../types/plugin';
import { errorTextOf } from '../../utils/errorType';

const { Text } = Typography;

const METHOD_OPTIONS: Array<{ label: string; value: HttpMethod }> = [
  { value: 'GET', label: 'GET' },
  { value: 'POST', label: 'POST' },
  { value: 'PUT', label: 'PUT' },
  { value: 'PATCH', label: 'PATCH' },
  { value: 'DELETE', label: 'DELETE' }
];

interface EditToolModalProps {
  open: boolean;
  pluginId: string;
  tool: PluginToolVO;
  onClose: () => void;
  onUpdated: (detail: PluginDetailVO) => void;
}

interface HeaderRowForm {
  name: string;
  value?: string;
}

interface FormValues {
  name: string;
  description: string;
  parametersText: string;
  outputSchemaText?: string;
  httpConfig?: {
    url?: string;
    method?: HttpMethod;
    timeoutMs?: number | null;
    queryParamsText?: string;
    bodyParamsText?: string;
  };
  headerRows?: HeaderRowForm[];
}

function toPrettyJson(value: JsonSchema | null | undefined): string {
  if (!value) return '';
  return JSON.stringify(value, null, 2);
}

function parseJsonObject(text?: string): JsonSchema | null {
  if (!text || !text.trim()) return null;
  const parsed = JSON.parse(text);
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
  return parsed as JsonSchema;
}

function parseNameList(text?: string): string[] | null {
  if (!text || !text.trim()) return null;
  const names = text
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean);
  return names.length > 0 ? Array.from(new Set(names)) : null;
}

/**
 * 编辑工具。
 *
 * 编码与类型都是只读：编码被 eval_dataset.tool_code、工作流节点定义按字符串引用，
 * 类型决定走内置实现还是走 HTTP 配置，两者改了都等于换了一个工具。
 *
 * 参数编辑只提供「直接写 JSON」这一种方式：反向把已有 Schema 拆成一行行表单，
 * 遇到嵌套结构只能丢弃，用户会以为改成功了而实际丢字段。
 */
function EditToolModal({ open, pluginId, tool, onClose, onUpdated }: EditToolModalProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm<FormValues>();
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  const isHttp = tool.type === 'http';
  const httpConfig = tool.httpConfig;

  useEffect(() => {
    if (!open) return;
    setFailure(null);
    form.setFieldsValue({
      name: tool.name,
      description: tool.description,
      parametersText: toPrettyJson(tool.parameters),
      outputSchemaText: toPrettyJson(tool.outputSchema),
      httpConfig: {
        url: httpConfig?.url ?? '',
        method: httpConfig?.method ?? 'GET',
        timeoutMs: httpConfig?.timeoutMs ?? null,
        queryParamsText: (httpConfig?.queryParams ?? []).join(','),
        bodyParamsText: (httpConfig?.bodyParams ?? []).join(',')
      },
      // 只回填请求头名，值一律留空：详情接口给的是掩码，回填 ****** 会被当成新密钥存进去。
      // 后端约定「值为空 = 保留库里原值」。
      headerRows: Object.keys(httpConfig?.headers ?? {}).map((name) => ({ name, value: '' }))
    });
  }, [open, tool, httpConfig, form]);

  const submit = async () => {
    const values = await form.validateFields();
    setFailure(null);
    setSubmitting(true);
    try {
      let parameters: JsonSchema;
      try {
        const parsed = parseJsonObject(values.parametersText);
        if (!parsed) throw new Error('必须是 JSON 对象');
        parameters = parsed;
      } catch {
        throw new Error('输入参数不是合法 JSON 对象');
      }

      let outputSchema: JsonSchema | null = null;
      try {
        outputSchema = parseJsonObject(values.outputSchemaText);
      } catch {
        throw new Error('输出参数不是合法 JSON');
      }

      let nextConfig: HttpConfig | undefined;
      if (isHttp) {
        const headers: Record<string, string> = {};
        for (const row of values.headerRows ?? []) {
          const name = row?.name?.trim();
          if (!name) continue;
          headers[name] = row.value ?? '';
        }
        const source = values.httpConfig ?? {};
        nextConfig = {
          url: (source.url ?? '').trim(),
          method: source.method ?? 'GET',
          headers: Object.keys(headers).length > 0 ? headers : null,
          timeoutMs: source.timeoutMs ?? null,
          queryParams: parseNameList(source.queryParamsText),
          bodyParams: parseNameList(source.bodyParamsText)
        };
      }

      onUpdated(
        await updatePluginTool(pluginId, tool.id, {
          name: values.name.trim(),
          description: values.description,
          parameters,
          outputSchema,
          httpConfig: nextConfig
        })
      );
    } catch (error: unknown) {
      setFailure(errorTextOf(error, '保存工具失败'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title={`编辑「${tool.name}」`}
      open={open}
      onCancel={onClose}
      width={720}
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
        <Form.Item label="工具编码 / 类型">
          <Space size={token.marginXS}>
            <Text code>{tool.code}</Text>
            <Text type="secondary">
              {isHttp ? '自定义 HTTP（按配置真实发请求）' : '内置实现（平台已实现）'}
            </Text>
          </Space>
          <div>
            <Text type="secondary" style={{ fontSize: token.fontSizeSM }}>
              编码与类型不可修改：编码被评测数据集与工作流按字符串引用，改了会全部失效
            </Text>
          </div>
        </Form.Item>

        <Form.Item
          label="工具名称"
          name="name"
          rules={[
            { required: true, whitespace: true, message: '请输入工具名称' },
            { max: 50, message: '名称不能超过 50 字符' }
          ]}
        >
          <Input />
        </Form.Item>

        <Form.Item
          label="工具描述"
          name="description"
          extra="这段文字会交给模型，决定它会不会选这个工具"
          rules={[
            { required: true, whitespace: true, message: '请输入工具描述' },
            { max: 1000, message: '描述不能超过 1000 字符' }
          ]}
        >
          <Input.TextArea rows={3} />
        </Form.Item>

        {isHttp && (
          <>
            <Form.Item
              label="请求地址"
              name={['httpConfig', 'url']}
              extra="路径里可以用 {参数名} 占位；后端会重新校验是否指向内网"
              rules={[
                {
                  validator: (_, value: string) => {
                    const text = (value ?? '').trim();
                    if (!text) return Promise.reject(new Error('请填写请求地址'));
                    if (!/^https?:\/\//i.test(text)) {
                      return Promise.reject(new Error('必须以 http:// 或 https:// 开头'));
                    }
                    return Promise.resolve();
                  }
                }
              ]}
            >
              <Input />
            </Form.Item>

            <Space size={token.marginMD} align="start" style={{ display: 'flex', flexWrap: 'wrap' }}>
              <Form.Item label="请求方法" name={['httpConfig', 'method']} style={{ minWidth: 140 }}>
                <Select options={METHOD_OPTIONS} />
              </Form.Item>
              <Form.Item label="超时（毫秒）" name={['httpConfig', 'timeoutMs']} style={{ minWidth: 180 }}>
                <InputNumber min={1000} max={20000} step={1000} style={{ width: '100%' }} placeholder="10000" />
              </Form.Item>
            </Space>

            <Form.Item label="参数去哪儿" extra="填入参数名（逗号分隔）；两处都空时按请求方法推断">
              <Space direction="vertical" style={{ display: 'flex' }}>
                <Form.Item name={['httpConfig', 'queryParamsText']} noStyle>
                  <Input placeholder="走 URL 查询串的参数" />
                </Form.Item>
                <Form.Item name={['httpConfig', 'bodyParamsText']} noStyle>
                  <Input placeholder="走请求体的参数" />
                </Form.Item>
              </Space>
            </Form.Item>

            <Form.Item
              label="请求头"
              extra="值留空表示沿用原来的密钥；要删除某个请求头，删掉整行即可"
            >
              <Form.List name="headerRows">
                {(listFields, { add, remove }) => (
                  <>
                    {listFields.map((rowField) => (
                      <Space key={rowField.key} align="baseline" style={{ display: 'flex', marginBottom: 4 }}>
                        <Form.Item
                          name={[rowField.name, 'name']}
                          rules={[{ required: true, whitespace: true, message: '请求头名' }]}
                          noStyle
                        >
                          <Input placeholder="请求头名" style={{ width: 220 }} />
                        </Form.Item>
                        <Form.Item name={[rowField.name, 'value']} noStyle>
                          <Input.Password placeholder="留空沿用原值" style={{ width: 260 }} />
                        </Form.Item>
                        <Button
                          type="text"
                          danger
                          onClick={() => remove(rowField.name)}
                        >
                          删除
                        </Button>
                      </Space>
                    ))}
                    <Button block type="dashed" onClick={() => add({ name: '', value: '' })}>
                      添加请求头
                    </Button>
                  </>
                )}
              </Form.List>
            </Form.Item>
          </>
        )}

        <Form.Item
          label="输入参数（JSON Schema）"
          name="parametersText"
          rules={[
            {
              validator: (_, value: string) => {
                try {
                  const parsed = parseJsonObject(value);
                  if (!parsed) return Promise.reject(new Error('必须是 JSON 对象'));
                  return Promise.resolve();
                } catch {
                  return Promise.reject(new Error('不是合法 JSON'));
                }
              }
            }
          ]}
        >
          <Input.TextArea rows={8} />
        </Form.Item>

        <Form.Item
          label="输出参数（JSON Schema）"
          name="outputSchemaText"
          extra="留空表示不声明输出结构"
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
          <Input.TextArea rows={4} />
        </Form.Item>
      </Form>

      {failure && <Alert type="error" showIcon message="保存失败" description={failure} />}
    </Modal>
  );
}

export default EditToolModal;

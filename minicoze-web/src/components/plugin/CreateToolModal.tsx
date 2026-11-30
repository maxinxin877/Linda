// minicoze-web/src/components/plugin/CreateToolModal.tsx
import { useState } from 'react';
import {
  Alert,
  Button,
  Form,
  Input,
  InputNumber,
  Modal,
  Radio,
  Select,
  Space,
  Switch,
  Typography,
  theme
} from 'antd';
import { MinusCircleOutlined, PlusOutlined } from '@ant-design/icons';
import { createPluginTool } from '../../api/plugin';
import type {
  CreatePluginToolRequest,
  HttpMethod,
  JsonSchema,
  PluginDetailVO,
  ToolType
} from '../../types/plugin';
import { buildSchema } from '../../utils/jsonSchemaForm';
import type { SchemaRow, SchemaType } from '../../utils/jsonSchemaForm';
import { errorTextOf } from '../../utils/errorType';

const { Text } = Typography;

const TYPE_OPTIONS: Array<{ label: string; value: SchemaType }> = [
  { label: '字符串 string', value: 'string' },
  { label: '整数 integer', value: 'integer' },
  { label: '数字 number', value: 'number' },
  { label: '布尔 boolean', value: 'boolean' },
  { label: '数组 array', value: 'array' },
  { label: '对象 object', value: 'object' }
];

/**
 * 内置工具的 code 清单，必须与后端 PluginServiceImpl.BUILT_IN_TOOLS 逐字一致。
 *
 * 为什么改成下拉而不是让用户手填：手填时只有提交后才知道填错，
 * 报错是「暂不支持自定义工具」，用户完全看不出到底哪些名字是允许的。
 * 下拉把"允许的集合"直接摆在眼前，从源头上消掉这一类错误。
 *
 * 这份清单和 Python 侧 AVAILABLE_TOOLS 也是同一批名字，三处任何一处增删，
 * 另外两处必须同步，否则会出现"能建但调不通"或"能调但建不出来"。
 */
const BUILTIN_TOOL_OPTIONS = [
  { value: 'get_current_time', label: '当前时间 · get_current_time' },
  { value: 'echo_text', label: '文本回显 · echo_text' },
  { value: 'get_weather', label: '实时天气 · get_weather' },
  { value: 'web_search', label: '联网搜索 · web_search' },
  { value: 'request', label: 'HTTP 请求 · request' },
  { value: 'calculator', label: '四则运算 · calculator' }
];

const METHOD_OPTIONS: Array<{ label: string; value: HttpMethod }> = [
  { value: 'GET', label: 'GET' },
  { value: 'POST', label: 'POST' },
  { value: 'PUT', label: 'PUT' },
  { value: 'PATCH', label: 'PATCH' },
  { value: 'DELETE', label: 'DELETE' }
];

interface CreateToolModalProps {
  open: boolean;
  pluginId: string;
  pluginName: string;
  onClose: () => void;
  onCreated: (detail: PluginDetailVO) => void;
}

/** 「按字段填」一行的表单形状 */
interface SchemaRowForm {
  name: string;
  type: SchemaType;
  description?: string;
  required?: boolean;
}

/** 请求头一行 */
interface HeaderRowForm {
  name: string;
  value?: string;
}

/** 「按字段填」一行的表单形状 */
interface ToolFormValues {
  toolType: ToolType;
  name: string;
  code: string;
  description: string;
  rows?: SchemaRowForm[];
  parametersText?: string;
  outputSchemaText?: string;
  httpConfig?: {
    url?: string;
    method?: HttpMethod;
    timeoutMs?: number | null;
    /** 逗号分隔的入参名，后端接收的是字符串数组 */
    queryParamsText?: string;
    bodyParamsText?: string;
  };
  headerRows?: HeaderRowForm[];
}

function parseJsonObject(text?: string): JsonSchema | null {
  if (!text || !text.trim()) return null;
  const parsed = JSON.parse(text);
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
  return parsed as JsonSchema;
}

/** 逗号分隔串 → 去重去空的数组；全空时返回 null，让后端走"按方法推断"的默认策略 */
function parseNameList(text?: string): string[] | null {
  if (!text || !text.trim()) return null;
  const names = text
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean);
  return names.length > 0 ? Array.from(new Set(names)) : null;
}

function CreateToolModal({ open, pluginId, pluginName, onClose, onCreated }: CreateToolModalProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm<ToolFormValues>();
  const [byFields, setByFields] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  // 用 Form.useWatch 而不是自己存 state：Radio 切换后要立即联动下面的字段显隐，
  // 手动同步 state 容易在"取消后重新打开"时残留上一次的选择
  const toolType = Form.useWatch('toolType', form) ?? 'builtin';
  const isHttp = toolType === 'http';

  const buildParameters = (values: ToolFormValues): JsonSchema => {
    if (byFields) {
      const schema = buildSchema((values.rows ?? []) as unknown as SchemaRow[]);
      // 后端 @NotNull，一个字段都不填时也必须给出合法的最小 schema
      return schema ?? { type: 'object', properties: {} };
    }
    const parsed = parseJsonObject(values.parametersText);
    if (!parsed) throw new Error('输入参数必须是合法 JSON 对象');
    return parsed;
  };

  const buildHttpConfig = (values: ToolFormValues): CreatePluginToolRequest['httpConfig'] => {
    const source = values.httpConfig ?? {};
    const headers: Record<string, string> = {};
    for (const row of values.headerRows ?? []) {
      const name = row?.name?.trim();
      if (!name) continue;
      headers[name] = row.value ?? '';
    }
    return {
      url: (source.url ?? '').trim(),
      method: source.method ?? 'GET',
      headers: Object.keys(headers).length > 0 ? headers : null,
      timeoutMs: source.timeoutMs ?? null,
      queryParams: parseNameList(source.queryParamsText),
      bodyParams: parseNameList(source.bodyParamsText)
    };
  };

  const submit = async () => {
    const values = await form.validateFields();
    setFailure(null);
    setSubmitting(true);
    try {
      const rows = values.rows ?? [];
      const names = rows.map((row) => row.name?.trim() ?? '');
      if (byFields && new Set(names).size !== names.length) throw new Error('参数名不能重复');

      const parameters = buildParameters(values);
      let outputSchema: JsonSchema | undefined;
      try {
        outputSchema = parseJsonObject(values.outputSchemaText) ?? undefined;
      } catch {
        throw new Error('输出参数不是合法 JSON');
      }

      const payload: CreatePluginToolRequest = {
        name: values.name,
        code: values.code,
        description: values.description,
        parameters,
        outputSchema,
        type: values.toolType ?? 'builtin'
      };
      if (payload.type === 'http') {
        const httpConfig = buildHttpConfig(values);
        const headerCount = Object.keys(httpConfig?.headers ?? {}).length;
        if (headerCount > 20) throw new Error('请求头最多 20 个');
        payload.httpConfig = httpConfig;
      }

      onCreated(await createPluginTool(pluginId, payload));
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
      width={720}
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
      <Form form={form} layout="vertical" style={{ marginTop: token.marginMD }} initialValues={{ toolType: 'builtin' }}>
        {/*
          类型放在最上面：它决定了下面整块表单的形态。
          内置工具的 code 受平台白名单约束，自定义工具则要求填请求地址，
          两者填错后的报错信息完全不同，先选类型能把错误挡在提交之前。
        */}
        <Form.Item
          label="工具类型"
          name="toolType"
          extra="内置工具由平台实现，选完即可用；自定义 HTTP 用来接入你自己的接口"
        >
          <Radio.Group
            optionType="button"
            options={[
              { label: '内置工具', value: 'builtin' },
              { label: '自定义 HTTP', value: 'http' }
            ]}
          />
        </Form.Item>

        <Form.Item
          label="工具名称"
          name="name"
          rules={[
            { required: true, whitespace: true, message: '请输入工具名称' },
            { max: 50, message: '名称不能超过 50 字符' }
          ]}
        >
          <Input placeholder={isHttp ? '例如：查询订单状态' : '例如：查实时天气'} />
        </Form.Item>

        <Form.Item
          label="工具编码"
          name="code"
          extra={
            isHttp
              ? '同一插件内唯一，Agent 侧按它发起调用；不能与内置工具重名'
              : '只能选平台已实现的内置工具'
          }
          rules={[
            { required: true, whitespace: true, message: isHttp ? '请输入工具编码' : '请选择内置工具' },
            { max: 64, message: '编码不能超过 64 字符' },
            {
              // 后端允许的字符集没有显式限制，但编码会参与工具名拼接与 URL 路径，
              // 含斜杠、空格、中文会在这里不报错、调用时才炸，所以前端先收窄
              pattern: /^[A-Za-z][A-Za-z0-9_]*$/,
              message: '只能以字母开头，可包含字母、数字、下划线'
            }
          ]}
        >
          {isHttp ? (
            <Input placeholder="例如：query_order_status" />
          ) : (
            <Select placeholder="选择一个内置工具" options={BUILTIN_TOOL_OPTIONS} showSearch optionFilterProp="label" />
          )}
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
          <Input.TextArea
            rows={2}
            placeholder={
              isHttp
                ? '按订单号查询订单的当前状态与物流信息，用户问"我的订单到哪了"时使用'
                : '按城市名查询当前天气，返回温度和天气状况'
            }
          />
        </Form.Item>

        {isHttp && (
          <>
            <Form.Item
              label="请求地址"
              name={['httpConfig', 'url']}
              extra="路径里可以用 {参数名} 占位，例如 https://api.example.com/orders/{orderId}；后端会拒绝内网与本机地址"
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
              <Input placeholder="https://api.example.com/weather/{city}" />
            </Form.Item>

            <Space size={token.marginMD} align="start" style={{ display: 'flex', flexWrap: 'wrap' }}>
              <Form.Item label="请求方法" name={['httpConfig', 'method']} initialValue="GET" style={{ minWidth: 140 }}>
                <Select options={METHOD_OPTIONS} />
              </Form.Item>
              <Form.Item
                label="超时（毫秒）"
                name={['httpConfig', 'timeoutMs']}
                extra="不填默认 10000，最大 20000"
                style={{ minWidth: 180 }}
              >
                <InputNumber min={1000} max={20000} step={1000} style={{ width: '100%' }} placeholder="10000" />
              </Form.Item>
            </Space>

            <Form.Item
              label="参数去哪儿"
              extra="填入参数名（逗号分隔）。两处都留空时：GET/DELETE 走查询串，POST/PUT/PATCH 走请求体"
            >
              <Space direction="vertical" style={{ display: 'flex' }}>
                <Form.Item name={['httpConfig', 'queryParamsText']} noStyle>
                  <Input placeholder="走 URL 查询串的参数，例如：city,unit" />
                </Form.Item>
                <Form.Item name={['httpConfig', 'bodyParamsText']} noStyle>
                  <Input placeholder="走请求体的参数，例如：orderId,remark" />
                </Form.Item>
              </Space>
            </Form.Item>

            <Form.Item label="请求头" extra="值会在落库前加密，创建后不再回显明文；通常用来放 API Key">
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
                          <Input.Password placeholder="值，例如 Bearer xxx" style={{ width: 260 }} />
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
                      onClick={() => add({ name: '', value: '' })}
                    >
                      添加请求头
                    </Button>
                  </>
                )}
              </Form.List>
            </Form.Item>
          </>
        )}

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

      {isHttp && (
        <Text type="secondary" style={{ fontSize: 12 }}>
          自定义工具会用你在上面填的地址真实发起请求，参数由模型在对话中填写。
        </Text>
      )}

      {failure && (
        <Alert style={{ marginTop: token.marginMD }} type="error" showIcon message="创建失败" description={failure} />
      )}
    </Modal>
  );
}

export default CreateToolModal;

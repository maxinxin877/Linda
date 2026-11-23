// minicoze-web/src/components/pluginEval/EvalCaseModal.tsx
import { useEffect, useMemo, useState } from 'react';
import { Alert, Button, Form, Input, Modal, Segmented, Select, Space, Typography, theme } from 'antd';
import type { PluginToolVO, ToolArgs } from '../../types/plugin';
import { createCase, deleteCase } from '../../api/pluginEval';
import type { CreateEvalCaseRequest, EvalCase } from '../../types/pluginEval';
import { buildExample, parseSchema, toArgs, type SchemaField } from '../../utils/jsonSchemaForm';
import SchemaFieldList from '../plugin/SchemaFieldList';
import { errorTextOf } from '../../utils/errorType';
import { message } from '../../utils/message';
import EvalAssertionEditor from './EvalAssertionEditor';
import { expectToRows, rowsToExpect, type AssertionRow } from './assertionCatalog';
import { parseTags, tagsToString } from './formatEval';

const { Text } = Typography;
const { TextArea } = Input;

type ArgsMode = '按字段填' | '以 JSON 填';

interface EvalCaseModalProps {
  open: boolean;
  datasetId: string;
  /** 该评测集绑定的工具。为 null 说明插件详情里已经找不到它了（工具被删/改名） */
  tool: PluginToolVO | null;
  /** 非空 = 编辑：用它预填入参与断言 */
  source?: EvalCase | null;
  onClose: () => void;
  onSaved: () => void;
}

/**
 * 新建 / 编辑一条插件评测用例。
 *
 * 入参这一栏为什么要有两种填法：后端对 input 只要求「是个 JSON 对象」，形状由工具自己的
 * parameters 决定。大多数内置工具是两三个平铺字段，用 schema 生成的表单填又快又不会拼错 key；
 * 但 properties 缺失、或字段是嵌套对象/array 的工具（schemaForm 会降级成文本域）就不如直接粘 JSON。
 * 两条路的产物都是同一个 input，切模式时把当前值带过去。
 *
 * 编辑是「先建新、再删旧」：后端 EvalController 里根本没有 PUT /cases/{caseId}。
 * 顺序不能反 —— 先删后建的话，中间那一次校验失败就真把用例弄丢了。
 * 代价是 caseId 会变，已跑过的批次结果不受影响（结果表冗余存了 case_name）。
 */
function EvalCaseModal({ open, datasetId, tool, source, onClose, onSaved }: EvalCaseModalProps) {
  const { token } = theme.useToken();
  const isEdit = Boolean(source);

  const [form] = Form.useForm<{ name: string; tags: string[] }>();
  const [argsMode, setArgsMode] = useState<ArgsMode>('按字段填');
  const [rawText, setRawText] = useState('{\n\n}');
  const [rows, setRows] = useState<AssertionRow[]>([]);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  const { fields, wholeFallback } = useMemo(() => parseSchema(tool?.parameters), [tool]);
  /** schema 画不出控件时，JSON 那一档是唯一可行的入口 */
  const onlyJson = Boolean(wholeFallback) || fields.length === 0;

  // 每次打开都从 source 重新灌一遍：组件实例在两次打开之间是复用的
  useEffect(() => {
    if (!open) return;
    setFailure(null);
    setRows(source ? expectToRows(source.expect) : []);
    const input = source?.input ?? {};
    setRawText(JSON.stringify(input, null, 2));
    form.setFieldsValue({
      name: source?.name ?? '',
      tags: parseTags(source?.tags ?? null)
    });
    if (fields.length) {
      form.setFieldsValue(pickFormValues(fields, input));
    }
    setArgsMode(onlyJson ? '以 JSON 填' : '按字段填');
    // 依赖只到 open / source：fields 由 tool 派生，重复触发会把用户正在填的表单冲掉
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, source, tool?.id]);

  const fillExample = () => {
    const example = buildExample(fields);
    form.setFieldsValue(example);
    setRawText(JSON.stringify(example, null, 2));
  };

  const switchMode = (next: ArgsMode) => {
    // 把当前那一档的值搬到另一档，切回来不至于清空
    if (next === '以 JSON 填') {
      const built = toArgs(fields, form.getFieldsValue(true));
      if (built.ok) setRawText(JSON.stringify(built.args, null, 2));
    } else if (fields.length) {
      try {
        form.setFieldsValue(pickFormValues(fields, JSON.parse(rawText) as ToolArgs));
      } catch {
        // JSON 还没写对，切过去就用现有表单值，不拦这次切换
      }
    }
    setArgsMode(next);
  };

  const collectInput = (): { ok: true; value: ToolArgs } | { ok: false; reason: string } => {
    if (argsMode === '以 JSON 填' || onlyJson) {
      let parsed: unknown;
      try {
        parsed = JSON.parse(rawText);
      } catch {
        return { ok: false, reason: '入参不是合法 JSON' };
      }
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        // 后端 validateCase 判的就是 isObject()，数组和字符串一样会被 40000 拒掉
        return { ok: false, reason: '入参必须是一个 JSON 对象' };
      }
      return { ok: true, value: parsed as ToolArgs };
    }
    const built = toArgs(fields, form.getFieldsValue(true));
    if (!built.ok) return { ok: false, reason: built.errors.join('；') };
    return { ok: true, value: built.args };
  };

  const submit = async () => {
    setFailure(null);
    let meta: { name: string; tags: string[] };
    try {
      meta = await form.validateFields(['name', 'tags']);
    } catch {
      return;
    }

    const collected = collectInput();
    if (!collected.ok) {
      setFailure(`入参：${collected.reason}`);
      return;
    }

    const built = rowsToExpect(rows);
    if (!built.ok || !built.expect) {
      setFailure(`期望：${built.errors.join('；')}`);
      return;
    }

    const payload: CreateEvalCaseRequest = {
      name: meta.name.trim(),
      input: collected.value,
      expect: built.expect,
      tags: tagsToString(meta.tags)
    };

    setSubmitting(true);
    try {
      await createCase(datasetId, payload);
      if (source) await deleteCase(datasetId, source.caseId);
      message.success(source ? '用例已保存（生成了一条新用例）' : '用例已创建');
      onSaved();
    } catch (error: unknown) {
      // 建成功但删失败会走到这里：列表里会多出一条，比丢用例好，所以提示里明说
      setFailure(errorTextOf(error, isEdit ? '保存失败，原用例仍在' : '创建用例失败'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title={isEdit ? '编辑用例' : '新建用例'}
      open={open}
      onCancel={onClose}
      width={720}
      destroyOnClose
      footer={[
        <Button key="cancel" onClick={onClose}>
          取消
        </Button>,
        <Button key="submit" type="primary" loading={submitting} onClick={submit}>
          {isEdit ? '保存' : '创建'}
        </Button>
      ]}
    >
      {isEdit && (
        <Alert
          style={{ marginBottom: token.marginMD }}
          type="warning"
          showIcon
          message="后端没有改用例的接口"
          description="保存 = 新建一条改好的用例，再把这条旧的删掉。旧用例的历史批次结果不受影响，但用例编号会变。"
        />
      )}

      {tool ? (
        <Text type="secondary">
          工具：<code>{tool.code}</code>（{tool.name}）
        </Text>
      ) : (
        <Alert
          style={{ marginBottom: token.marginMD }}
          type="error"
          showIcon
          message="插件详情里已经找不到这个工具"
          description="用例的入参要靠它的参数定义生成。工具可能已被删除或改名，新建评测集重选一次工具。"
        />
      )}

      <Form form={form} layout="vertical" style={{ marginTop: token.marginSM }}>
        <Form.Item
          label="用例名称"
          name="name"
          rules={[
            { required: true, whitespace: true, message: '请输入用例名称' },
            { max: 100, message: '名称不能超过 100 字符' }
          ]}
        >
          <Input placeholder="例如：北京天气应返回温度字段" />
        </Form.Item>

        <Form.Item
          label="标签"
          name="tags"
          extra="后端存的是一个逗号分隔的字符串，不参与任何判定，只用来自己归类"
          rules={[
            {
              validator: (_, value: string[] | undefined) => {
                const joined = (value ?? []).join(',');
                return joined.length > 200
                  ? Promise.reject(new Error('标签合起来不能超过 200 字符'))
                  : Promise.resolve();
              }
            }
          ]}
        >
          <Select mode="tags" allowClear tokenSeparators={[',']} placeholder="输入后回车，可加多个" />
        </Form.Item>

        <Form.Item
          label="入参（工具参数对象本身）"
          extra={!onlyJson && argsMode === '按字段填' ? undefined : '这份 JSON 会原样作为工具入参发出去'}
        >
          <Space direction="vertical" size={token.marginXS} style={{ width: '100%' }}>
            {!onlyJson && (
              <Space wrap>
                <Segmented
                  size="small"
                  value={argsMode}
                  onChange={(value) => switchMode(value as ArgsMode)}
                  options={['按字段填', '以 JSON 填']}
                />
                <Button size="small" onClick={fillExample}>
                  填充示例
                </Button>
              </Space>
            )}
            {onlyJson ? (
              <>
                {wholeFallback && (
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    该工具的参数定义无法生成表单（{wholeFallback}），只能按 JSON 填。
                  </Text>
                )}
                <TextArea rows={6} value={rawText} onChange={(event) => setRawText(event.target.value)} />
              </>
            ) : argsMode === '以 JSON 填' ? (
              <TextArea rows={6} value={rawText} onChange={(event) => setRawText(event.target.value)} />
            ) : (
              <SchemaFieldList fields={fields} />
            )}
          </Space>
        </Form.Item>
      </Form>

      <div style={{ marginBottom: token.marginXXS }}>
        <Text strong>期望（断言）</Text>
        <Text type="secondary" style={{ fontSize: 12, marginLeft: token.marginXS }}>
          至少配一条。一条断言都没配的用例，后端会直接判失败而不是判通过
        </Text>
      </div>
      <EvalAssertionEditor rows={rows} onChange={setRows} />

      {failure && (
        <Alert style={{ marginTop: token.marginMD }} type="error" showIcon message="没有发送请求" description={failure} />
      )}
    </Modal>
  );
}

/**
 * 用例里存的 input -> 表单值。
 *
 * 只处理两种和 toArgs 对称的情况：降级成文本域的字段要把对象/数组还原成 JSON 字符串，
 * 其余原样放进对应的嵌套路径。字段本身在 input 里不存在时不写值，让 required 规则去提示。
 */
function pickFormValues(fields: SchemaField[], input: ToolArgs): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const field of fields) {
    let cursor: unknown = input;
    for (const key of field.path) {
      if (!cursor || typeof cursor !== 'object' || Array.isArray(cursor)) {
        cursor = undefined;
        break;
      }
      cursor = (cursor as Record<string, unknown>)[key];
      if (cursor === undefined) break;
    }
    if (cursor === undefined) continue;

    const value = field.degrade && typeof cursor !== 'string' ? JSON.stringify(cursor, null, 2) : cursor;
    let target = out;
    for (let i = 0; i < field.path.length - 1; i += 1) {
      const key = field.path[i];
      if (!target[key] || typeof target[key] !== 'object') target[key] = {};
      target = target[key] as Record<string, unknown>;
    }
    target[field.path[field.path.length - 1]] = value;
  }
  return out;
}

export default EvalCaseModal;

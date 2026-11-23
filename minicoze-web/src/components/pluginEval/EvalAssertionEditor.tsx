// minicoze-web/src/components/pluginEval/EvalAssertionEditor.tsx
import { useState } from 'react';
import { Button, Input, InputNumber, Select, Space, Typography, theme } from 'antd';
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import type { EvalJsonSchema, JsonSchemaType } from '../../types/pluginEval';
import {
  ASSERTION_OPTIONS,
  JSON_SCHEMA_TYPES,
  STATUS_OPTIONS,
  assertionMeta,
  emptyRow,
  rowForKey,
  type AssertionRow
} from './assertionCatalog';
import { MONO_FONT } from './formatEval';

const { Text } = Typography;

interface EvalAssertionEditorProps {
  rows: AssertionRow[];
  onChange: (rows: AssertionRow[]) => void;
}

/**
 * 断言编辑器：一行一条断言，左边选键、右边填值。
 *
 * 为什么做成「选键 + 选值」而不是一整块 JSON 文本框：expect 的键名写错后端**不报错**，
 * 而是直接判这条用例失败（EvalScorer:101），失败原因里才会带「未识别的断言」。
 * 让人在 JSON 里手打键名，等于把拼写错误留到跑批之后才发现。键名从下拉里选就不可能拼错。
 *
 * 值这边只保证形状对（数字框、状态下拉、必填字段标签），内容对不对不判断 ——
 * 「contains 填的词是否合理」这种事只有写用例的人自己知道。
 */
function EvalAssertionEditor({ rows, onChange }: EvalAssertionEditorProps) {
  const { token } = theme.useToken();

  const update = (id: string, value: unknown) =>
    onChange(rows.map((row) => (row.id === id ? { ...row, value } : row)));

  const replaceKey = (id: string, key: string) =>
    onChange(rows.map((row) => (row.id === id ? { ...row, key, value: rowForKey(key).value } : row)));

  const remove = (id: string) => onChange(rows.filter((row) => row.id !== id));

  const usedKeys = new Set(rows.map((row) => row.key));

  return (
    <Space direction="vertical" size={token.marginXS} style={{ width: '100%' }}>
      {rows.map((row, index) => {
        const meta = assertionMeta(row.key);
        return (
          <div
            key={row.id}
            style={{
              border: `1px solid var(--line-default, #edeff3)`,
              borderRadius: token.borderRadius,
              padding: token.paddingXS
            }}
          >
            <Space align="start" style={{ width: '100%' }} wrap>
              <Text type="secondary" style={{ fontSize: 12 }}>
                {index + 1}
              </Text>
              <Select
                style={{ width: 220 }}
                value={meta ? row.key : undefined}
                placeholder={meta ? undefined : `不认识的断言：${row.key}`}
                status={meta ? undefined : 'error'}
                onChange={(key: string) => replaceKey(row.id, key)}
                options={ASSERTION_OPTIONS.map((group) => ({
                  label: group.label,
                  options: group.options.map((option) => ({
                    ...option,
                    // 同一个键配两次后端只会留一个（JSON 对象重复键被后者覆盖），
                    // 直接把用过的键置灰，省得出现「配了两条 contains，实际只生效一条」
                    disabled: option.value !== row.key && usedKeys.has(option.value)
                  }))
                }))}
              />
              <div style={{ minWidth: 240, flex: 1 }}>
                <ValueControl row={row} onChange={(value) => update(row.id, value)} />
              </div>
              <Button type="text" danger icon={<DeleteOutlined />} onClick={() => remove(row.id)} />
            </Space>
            {meta ? (
              <Text type="secondary" style={{ fontSize: 12, display: 'block', marginTop: 4 }}>
                {meta.hint}
              </Text>
            ) : (
              <Text type="danger" style={{ fontSize: 12, display: 'block', marginTop: 4 }}>
                后端不认识这个断言名，这条用例会直接判失败
              </Text>
            )}
          </div>
        );
      })}

      <Button
        type="dashed"
        block
        icon={<PlusOutlined />}
        onClick={() => onChange([...rows, emptyRow()])}
        disabled={usedKeys.size >= ASSERTION_OPTIONS.reduce((sum, group) => sum + group.options.length, 0)}
      >
        添加断言（全部通过才算这条用例通过）
      </Button>
    </Space>
  );
}

function ValueControl({ row, onChange }: { row: AssertionRow; onChange: (value: unknown) => void }) {
  const meta = assertionMeta(row.key);
  if (!meta) {
    return <Input value={undefined} placeholder="键名无法识别，请重选" disabled />;
  }

  switch (meta.control) {
    case 'status':
      return (
        <Select
          style={{ width: '100%' }}
          value={typeof row.value === 'string' ? row.value : undefined}
          placeholder={meta.placeholder}
          options={STATUS_OPTIONS}
          onChange={onChange}
        />
      );
    case 'duration':
      return (
        <InputNumber
          style={{ width: '100%' }}
          min={1}
          precision={0}
          value={typeof row.value === 'number' ? row.value : undefined}
          placeholder={meta.placeholder}
          addonAfter="ms"
          onChange={(value) => onChange(typeof value === 'number' ? value : undefined)}
        />
      );
    case 'regex':
      return (
        <Input
          value={typeof row.value === 'string' ? row.value : ''}
          placeholder={meta.placeholder}
          style={{ fontFamily: MONO_FONT }}
          onChange={(event) => onChange(event.target.value)}
        />
      );
    case 'jsonSchema':
      return <JsonSchemaValue value={row.value as EvalJsonSchema} onChange={onChange} />;
    default:
      return (
        <Input
          value={typeof row.value === 'string' ? row.value : ''}
          placeholder={meta.placeholder}
          onChange={(event) => onChange(event.target.value)}
        />
      );
  }
}

/**
 * jsonSchema 的子集编辑器。
 *
 * 后端 EvalScorer.scoreJsonSchema 只读两样东西：required 数组里每个字段必须存在、
 * properties 里声明了 type 的字段类型必须对得上。别的关键字（minLength、enum、format…）
 * 一概不看，所以这里也不给入口 —— 给了就是让人写一个不生效的约束。
 */
function JsonSchemaValue({
  value,
  onChange
}: {
  value: EvalJsonSchema;
  onChange: (value: EvalJsonSchema) => void;
}) {
  const { token } = theme.useToken();
  const schema: EvalJsonSchema = value ?? { required: [], properties: {} };
  const required = Array.isArray(schema.required) ? schema.required : [];
  const properties = schema.properties && typeof schema.properties === 'object' ? schema.properties : {};
  const entries = Object.entries(properties);

  const emit = (nextRequired: string[], nextProperties: Record<string, { type?: JsonSchemaType }>) =>
    onChange({ required: nextRequired, properties: nextProperties });

  return (
    <Space direction="vertical" size={token.marginXXS} style={{ width: '100%' }}>
      <Select
        mode="tags"
        style={{ width: '100%' }}
        placeholder="必须存在的字段名，输入后回车"
        value={required}
        tokenSeparators={[',']}
        onChange={(next: string[]) => emit(next, properties)}
      />
      {entries.map(([fieldName, node]) => (
        <Space key={fieldName} align="baseline" wrap>
          <Text style={{ fontSize: 12 }}>{fieldName}</Text>
          <Select
            size="small"
            style={{ width: 110 }}
            placeholder="类型"
            value={node?.type}
            options={JSON_SCHEMA_TYPES.map((type) => ({ label: type, value: type }))}
            onChange={(type: JsonSchemaType) => {
              emit(required, { ...properties, [fieldName]: { type } });
            }}
          />
          <Button
            type="text"
            size="small"
            danger
            icon={<DeleteOutlined />}
            onClick={() => {
              const next = { ...properties };
              delete next[fieldName];
              emit(required, next);
            }}
          />
        </Space>
      ))}
      <AddSchemaField
        existing={entries.map(([name]) => name)}
        onAdd={(fieldName) => emit(required, { ...properties, [fieldName]: {} })}
      />
    </Space>
  );
}

function AddSchemaField({ existing, onAdd }: { existing: string[]; onAdd: (fieldName: string) => void }) {
  const [pending, setPending] = useState('');
  return (
    <Space align="baseline">
      <Input
        size="small"
        style={{ width: 150 }}
        placeholder="再加一个字段类型约束"
        value={pending}
        onChange={(event) => setPending(event.target.value)}
      />
      <Button
        type="link"
        size="small"
        disabled={!pending.trim() || existing.includes(pending.trim())}
        onClick={() => {
          onAdd(pending.trim());
          setPending('');
        }}
      >
        添加
      </Button>
    </Space>
  );
}

export default EvalAssertionEditor;

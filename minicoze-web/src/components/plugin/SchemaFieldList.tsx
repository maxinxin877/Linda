// minicoze-web/src/components/plugin/SchemaFieldList.tsx
import { Fragment } from 'react';
import { Divider, Form, Input, InputNumber, Select, Typography } from 'antd';
import type { SchemaField } from '../../utils/jsonSchemaForm';
import { fieldRules } from '../../utils/jsonSchemaForm';

const { Text } = Typography;
const { TextArea } = Input;

/**
 * JSON Schema 字段 -> AntD 控件。这里只保留「类型 → 控件」这一张表，
 * 解析和降级判断都在 utils/jsonSchemaForm.ts，避免两处逻辑各说各话。
 */
const BOOL_OPTIONS = [
  { label: '是', value: true },
  { label: '否', value: false }
];

function controlFor(field: SchemaField) {
  // 画不出精确控件的字段一律退化成 JSON 文本域，由 toArgs 负责 parse
  if (field.degrade) {
    return <TextArea rows={3} placeholder='{ "key": "value" }' />;
  }
  if (field.enumValues) {
    return (
      <Select
        allowClear
        placeholder="请选择"
        options={field.enumValues.map((value) => ({ label: String(value), value }))}
      />
    );
  }
  switch (field.type) {
    case 'integer':
      return <InputNumber style={{ width: '100%' }} precision={0} placeholder="请输入整数" />;
    case 'number':
      return <InputNumber style={{ width: '100%' }} placeholder="请输入数字" />;
    case 'boolean':
      return <Select allowClear placeholder="请选择" options={BOOL_OPTIONS} />;
    case 'array':
      // tags 模式产出 string[]，数字型数组在 toArgs 里再转换
      return <Select mode="tags" allowClear placeholder="输入后回车，可添加多个" tokenSeparators={[',']} />;
    default:
      return <Input allowClear placeholder={`请输入 ${field.label}`} />;
  }
}

function extraText(field: SchemaField): string | undefined {
  if (field.degrade) return `${field.degrade}，请以 JSON 文本填写`;
  return field.description;
}

function SchemaFieldList({ fields }: { fields: SchemaField[] }) {
  return (
    <>
      {fields.map((field, index) => {
        const prev = fields[index - 1];
        const showGroupDivider = Boolean(field.group) && field.group !== prev?.group;
        return (
          <Fragment key={field.path.join('.')}>
            {showGroupDivider && (
              <Divider orientation="left" plain>
                <Text type="secondary">{field.group}</Text>
              </Divider>
            )}
            <Form.Item
              name={field.path}
              label={field.label}
              extra={extraText(field)}
              rules={fieldRules(field)}
            >
              {controlFor(field)}
            </Form.Item>
          </Fragment>
        );
      })}
    </>
  );
}

export default SchemaFieldList;

// minicoze-web/src/components/plugin/SchemaDoc.tsx
import { Alert, Collapse, Table, Tag, Typography, theme } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { JsonSchema } from '../../types/plugin';
import { parseSchema } from '../../utils/jsonSchemaForm';
import type { SchemaField } from '../../utils/jsonSchemaForm';

const { Text } = Typography;

interface SchemaDocProps {
  schema: JsonSchema | null;
  /** 展示位置的名字，比如「输入参数」「输出参数」 */
  title: string;
}

/** array 类型把元素类型一起标出来，否则读者只看到 array 不知道里面装什么 */
function typeLabel(field: SchemaField): string {
  if (field.type === 'array') {
    return field.itemType ? `array<${field.itemType}>` : 'array';
  }
  return field.type;
}

const COLUMNS: ColumnsType<SchemaField> = [
  {
    title: '字段',
    key: 'name',
    render: (_, field) => <Text code>{field.path.join('.')}</Text>
  },
  {
    title: '类型',
    key: 'type',
    render: (_, field) => typeLabel(field)
  },
  {
    title: '必填',
    key: 'required',
    width: 72,
    render: (_, field) =>
      field.required ? <Tag color="error">必填</Tag> : <Tag>选填</Tag>
  },
  {
    title: '说明',
    key: 'desc',
    render: (_, field) => {
      const hints: string[] = [];
      if (field.groupRequired) hints.push(`所属 ${field.group} 整体必填`);
      if (field.enumValues) hints.push(`可选值：${field.enumValues.join(' / ')}`);
      if (field.degrade) hints.push(`结构无法展开：${field.degrade}`);
      const text = [...hints, field.description].filter(Boolean).join('；');
      if (field.degrade) return <Text type="warning">{text}</Text>;
      return <Text type={field.description ? undefined : 'secondary'}>{text || '无说明'}</Text>;
    }
  }
];

function SchemaDoc({ schema, title }: SchemaDocProps) {
  const { token } = theme.useToken();

  // 后端 output_schema 是可空列：null 表示工具作者根本没声明，
  // 和「声明了但结构解析不出来」是两回事，不能混成同一条降级提示
  if (schema === null) {
    return (
      <div style={{ marginBottom: token.marginMD }}>
        <Text strong>{title}</Text>
        <div>
          <Text type="secondary">后端未声明该结构</Text>
        </div>
      </div>
    );
  }

  const { fields, wholeFallback } = parseSchema(schema);

  // 后端参数写的是任意 JSON（无 properties）或深层嵌套，画不出表格，只能降级贴原文
  if (wholeFallback) {
    return (
      <div style={{ marginBottom: token.marginMD }}>
        <Text strong>{title}</Text>
        <Alert
          style={{ marginTop: token.marginXS }}
          type="info"
          showIcon
          message="该参数无法展开成表格"
          description={`${wholeFallback}，无法逐字段展示，可展开查看原始定义`}
        />
        <Collapse
          ghost
          items={[
            {
              key: 'raw',
              label: '查看原始 JSON Schema',
              children: (
                <pre style={{ margin: 0, whiteSpace: 'pre-wrap' }}>
                  {JSON.stringify(schema, null, 2)}
                </pre>
              )
            }
          ]}
        />
      </div>
    );
  }

  if (fields.length === 0) {
    return (
      <div style={{ marginBottom: token.marginMD }}>
        <Text strong>{title}</Text>
        <div>
          <Text type="secondary">无需入参</Text>
        </div>
      </div>
    );
  }

  return (
    <div style={{ marginBottom: token.marginMD }}>
      <Text strong>{title}</Text>
      <Table
        style={{ marginTop: token.marginXS }}
        size="small"
        pagination={false}
        rowKey={(field) => field.path.join('.')}
        columns={COLUMNS}
        dataSource={fields}
      />
    </div>
  );
}

export default SchemaDoc;

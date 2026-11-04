// minicoze-web/src/components/plugin/SchemaJsonBlock.tsx
import { useState } from 'react';
import { Button, Modal, Typography, theme } from 'antd';
import type { JsonSchema } from '../../types/plugin';
import SchemaDoc from './SchemaDoc';

const { Text } = Typography;

interface SchemaJsonBlockProps {
  /** 后端原样给的 JSON Schema。null 和 {} 是两种不同状态，见下面的分支 */
  schema: JsonSchema | null;
  /** 弹窗标题与说明用，比如「输入参数」「输出参数」 */
  title: string;
}

/**
 * 表格单元格里的 Schema 预览：一个可滚动的 JSON 原文块 + 一个「查看字段表」入口。
 *
 * 为什么单元格不直接放 SchemaDoc：SchemaDoc 内部是一张 antd Table，
 * 塞进外层 Table 的单元格会出现嵌套横向滚动容器、继承 hover/padding、
 * 列宽和外面的 scroll.x 互相打架。单元格只放纯文本块，字段表放进整行宽度的展开行或弹窗里。
 */
function SchemaJsonBlock({ schema, title }: SchemaJsonBlockProps) {
  const { token } = theme.useToken();
  const [docOpen, setDocOpen] = useState(false);

  // null：后端这一列根本没值（output_schema 是可空列）。
  // {}：列 NOT NULL、值却是空对象，说明工具作者声明了「有输出」但什么都没写。
  // 两者语义不同，不能合成一句「暂无」。
  if (schema === null) {
    return <Text type="secondary">后端未声明</Text>;
  }

  const isEmptyObject = Object.keys(schema).length === 0;

  return (
    <div>
      {isEmptyObject && (
        <Text type="secondary" style={{ display: 'block' }}>
          空对象 {'{}'}
        </Text>
      )}
      <pre
        style={{
          margin: 0,
          padding: token.paddingXS,
          maxHeight: 160,
          overflow: 'auto',
          background: token.colorFillQuaternary,
          borderRadius: token.borderRadius,
          fontSize: token.fontSizeSM,
          whiteSpace: 'pre'
        }}
      >
        {JSON.stringify(schema, null, 2)}
      </pre>
      <Button
        type="link"
        size="small"
        style={{ paddingLeft: 0, marginTop: token.marginXXS }}
        onClick={() => setDocOpen(true)}
      >
        查看字段表
      </Button>

      <Modal
        open={docOpen}
        title={`${title}字段表`}
        onCancel={() => setDocOpen(false)}
        footer={null}
        width={720}
      >
        <SchemaDoc schema={schema} title={title} />
      </Modal>
    </div>
  );
}

export default SchemaJsonBlock;

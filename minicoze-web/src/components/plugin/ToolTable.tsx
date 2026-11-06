// minicoze-web/src/components/plugin/ToolTable.tsx
import { Button, Space, Table, Tag, Typography, theme } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { JsonSchema, PluginToolVO } from '../../types/plugin';
import { toolExample } from '../../utils/jsonSchemaForm';
import SchemaDoc from './SchemaDoc';
import SchemaJsonBlock from './SchemaJsonBlock';
import { BUILTIN_OUTPUT_SCHEMAS, STATUS_LABEL } from './pluginLabels';

const { Text, Paragraph } = Typography;

interface ToolTableProps {
  tools: PluginToolVO[];
  /** 兜底声明按「插件code__工具code」查，所以要把插件 code 传进来 */
  pluginCode: string;
  onTest: (tool: PluginToolVO) => void;
}

/** 后端给了值就以后端为准，只有 null 才用前端那份兜底。{} 是「声明了输出但没写内容」，不能被兜底盖掉 */
function outputSchemaOf(tool: PluginToolVO, pluginCode: string): JsonSchema | null {
  return tool.outputSchema ?? BUILTIN_OUTPUT_SCHEMAS[`${pluginCode}__${tool.code}`] ?? null;
}

/**
 * 详情页的工具表格。
 *
 * 单元格里放的是 SchemaJsonBlock（纯文本 JSON 块）而不是 SchemaDoc：
 * SchemaDoc 内部就是一张 antd Table，套进单元格会出现嵌套横向滚动容器、
 * 继承 hover/padding、列宽跟外层 scroll.x 打架。字段表放到展开行里，那里有整行宽度。
 */
function ToolTable({ tools, pluginCode, onTest }: ToolTableProps) {
  const { token } = theme.useToken();

  const columns: ColumnsType<PluginToolVO> = [
    {
      title: '工具',
      key: 'name',
      width: 220,
      render: (_, tool) => (
        <div style={{ minWidth: 0 }}>
          <Text strong>{tool.name}</Text>
          <div>
            <Text code style={{ fontSize: token.fontSizeSM }}>
              {tool.code}
            </Text>
          </div>
        </div>
      )
    },
    {
      title: '描述',
      dataIndex: 'description',
      key: 'description',
      width: 240,
      // 描述是给模型看的，最长 1000 字，表格里折起来、展开行里看全文
      render: (description: string) => (
        <Paragraph style={{ margin: 0 }} ellipsis={{ rows: 3, expandable: true, symbol: '展开' }}>
          {description || '无描述'}
        </Paragraph>
      )
    },
    {
      title: '输入参数',
      key: 'parameters',
      width: 280,
      render: (_, tool) => <SchemaJsonBlock schema={tool.parameters} title="输入参数" />
    },
    {
      title: '输出参数',
      key: 'outputSchema',
      width: 280,
      render: (_, tool) => (
        <SchemaJsonBlock schema={outputSchemaOf(tool, pluginCode)} title="输出参数" />
      )
    },
    {
      title: '调用示例',
      key: 'example',
      width: 240,
      render: (_, tool) => {
        const example = toolExample(tool.parameters);
        return (
          <div>
            <pre
              style={{
                margin: 0,
                padding: token.paddingXS,
                maxHeight: 160,
                overflow: 'auto',
                background: token.colorFillQuaternary,
                borderRadius: token.borderRadius,
                fontSize: token.fontSizeSM
              }}
            >
              {example.json}
            </pre>
            {example.unfillable.length > 0 && (
              <Text type="warning" style={{ fontSize: token.fontSizeSM }}>
                必填字段 {example.unfillable.join('、')} 是对象/数组或无法生成示例值，
                照抄这份示例会被后端 validateArgs 判「缺少必填参数」，需手动填标量值。
              </Text>
            )}
          </div>
        );
      }
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 96,
      render: (status: PluginToolVO['status']) => {
        const label = STATUS_LABEL[status];
        return label ? <Tag bordered={false} color={label.color}>{label.text}</Tag> : '—';
      }
    },
    {
      title: '操作',
      key: 'actions',
      width: 88,
      fixed: 'right',
      render: (_, tool) => (
        <Space size={token.marginXS}>
          <Button type="link" size="small" onClick={() => onTest(tool)}>
            测试
          </Button>
          {/*
            后端只有 POST /plugins/{id}/tools（新建）和 /test、/invoke（执行），
            没有工具更新 / 删除 / 状态切换接口，所以这里只有「测试」一个动作。
            「加入 Agent」属于 Agent 资源绑定模块，本轮不做。
          */}
        </Space>
      )
    }
  ];

  return (
    <Table<PluginToolVO>
      size="small"
      rowKey="id"
      columns={columns}
      dataSource={tools}
      pagination={false}
      scroll={{ x: 'max-content' }}
      expandable={{
        expandedRowRender: (tool) => (
          <div style={{ padding: token.paddingXS }}>
            <SchemaDoc schema={tool.parameters} title="输入参数字段表" />
            <SchemaDoc schema={outputSchemaOf(tool, pluginCode)} title="输出参数字段表" />
            <Paragraph style={{ marginBottom: 0 }}>
              <Text type="secondary">
                工具 ID：{tool.id} · 插件 ID：{tool.pluginId} · 执行路径：
                POST /api/plugins/{tool.pluginId}/tools/{tool.id}/test（转发 Python 执行）
              </Text>
            </Paragraph>
          </div>
        )
      }}
    />
  );
}

export default ToolTable;

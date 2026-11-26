// minicoze-web/src/components/plugin/ToolTable.tsx
import { Button, Space, Table, Tag, Typography, theme } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { JsonSchema, PluginToolVO } from '../../types/plugin';
import { toolExample } from '../../utils/jsonSchemaForm';
import JsonViewer from './JsonViewer';
import SchemaDoc from './SchemaDoc';
import SchemaJsonBlock from './SchemaJsonBlock';
import { BUILTIN_OUTPUT_SCHEMAS, STATUS_LABEL, TOOL_TYPE_LABEL } from './pluginLabels';

const { Text, Paragraph } = Typography;

interface ToolTableProps {
  tools: PluginToolVO[];
  onTest: (tool: PluginToolVO) => void;
  onEdit: (tool: PluginToolVO) => void;
  onToggleStatus: (tool: PluginToolVO) => void;
  onDelete: (tool: PluginToolVO) => void;
}

/** 后端给了值就以后端为准，只有 null 才用前端那份兜底。{} 是「声明了输出但没写内容」，不能被兜底盖掉 */
function outputSchemaOf(tool: PluginToolVO): JsonSchema | null {
  // 兜底表只对内置工具有效：它是按 Python 侧那几个固定实现逐字段写出来的，
  // 套到用户自建工具上会把别人的返回值当成自己的，必须按 type 隔开。
  if (tool.type !== 'builtin') {
    return tool.outputSchema ?? null;
  }
  // 兜底表的 key 就是 tool.code。V1.5.8 之后库里这一列是裸名（get_weather），
  // 与 BUILTIN_OUTPUT_SCHEMAS 的键一致，不需要再拼插件前缀。
  return tool.outputSchema ?? BUILTIN_OUTPUT_SCHEMAS[tool.code] ?? null;
}

/**
 * 详情页的工具表格。
 *
 * 单元格里放的是 SchemaJsonBlock（分色可折叠的 JSON 视图）而不是 SchemaDoc：
 * SchemaDoc 内部就是一张 antd Table，套进单元格会出现嵌套横向滚动容器、
 * 继承 hover/padding、列宽跟外层 scroll.x 打架。字段表放到展开行里，那里有整行宽度。
 */
function ToolTable({ tools, onTest, onEdit, onToggleStatus, onDelete }: ToolTableProps) {
  const { token } = theme.useToken();

  /** 内置工具的实现在平台侧，停用或删除等于单方面砍掉一段能力，后端也会拒绝 */
  const isBuiltin = (tool: PluginToolVO) => tool.type === 'builtin';

  const columns: ColumnsType<PluginToolVO> = [
    {
      title: '工具',
      key: 'name',
      width: 240,
      render: (_, tool) => {
        const typeLabel = TOOL_TYPE_LABEL[tool.type];
        return (
          <div style={{ minWidth: 0 }}>
            <Space size={token.marginXS}>
              <Text strong>{tool.name}</Text>
              {typeLabel && (
                <Tag bordered={false} color={typeLabel.color}>
                  {typeLabel.text}
                </Tag>
              )}
            </Space>
            <div>
              <Text code style={{ fontSize: token.fontSizeSM }}>
                {tool.code}
              </Text>
            </div>
          </div>
        );
      }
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
        <SchemaJsonBlock schema={outputSchemaOf(tool)} title="输出参数" />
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
            <JsonViewer value={example.value} />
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
      width: 220,
      fixed: 'right',
      render: (_, tool) => (
        <Space size={token.marginXS}>
          <Button type="link" size="small" onClick={() => onTest(tool)}>
            测试
          </Button>
          <Button type="link" size="small" onClick={() => onEdit(tool)}>
            编辑
          </Button>
          {/*
            内置工具不给停用/删除入口：后端会回 40300，渲染出来只会让用户点一次撞一次墙。
            不做禁用占位 —— 灰按钮同样会让人反复去试，直接不显示更清楚。
          */}
          {!isBuiltin(tool) && (
            <>
              <Button type="link" size="small" onClick={() => onToggleStatus(tool)}>
                {tool.status === 'active' ? '停用' : '启用'}
              </Button>
              <Button type="link" size="small" danger onClick={() => onDelete(tool)}>
                删除
              </Button>
            </>
          )}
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
            <SchemaDoc schema={outputSchemaOf(tool)} title="输出参数字段表" />
            {tool.httpConfig?.url && (
              <Paragraph style={{ marginBottom: 0 }}>
                <Text type="secondary">实际请求：</Text>
                <Text code>
                  {tool.httpConfig.method || 'GET'} {tool.httpConfig.url}
                </Text>
                {/* 请求头的值后端只回 ******，这里只列名字，不假装能展示明文 */}
                {tool.httpConfig.headers && Object.keys(tool.httpConfig.headers).length > 0 && (
                  <Text type="secondary">
                    {' '}
                    · 请求头 {Object.keys(tool.httpConfig.headers).join('、')}（值已隐藏）
                  </Text>
                )}
              </Paragraph>
            )}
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

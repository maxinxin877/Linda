// minicoze-web/src/components/plugin/pluginLabels.ts
import type { JsonSchema, PluginStatus, PluginType, ToolType } from '../../types/plugin';

/** 列表卡片、详情页、新建弹窗共用一份，避免同一枚举在不同页面显示成不同中文 */
export const TYPE_LABEL: Record<PluginType, string> = {
  builtin: '内置',
  http: 'HTTP',
  // V1.6.10 之后用户自建的插件 type 是 custom；漏了这个键会让详情页渲染成「undefined插件」
  custom: '自定义'
};

/** plugin_tool.type 的中文，和插件类型不是一回事：插件的 http 表示"这个容器装 HTTP 工具"，工具的 http 表示"按配置发请求" */
export const TOOL_TYPE_LABEL: Record<ToolType, { text: string; color: string }> = {
  builtin: { text: '内置实现', color: 'blue' },
  http: { text: 'HTTP', color: 'green' }
};

export const STATUS_LABEL: Record<PluginStatus, { text: string; color: string }> = {
  active: { text: '已启用', color: 'success' },
  disabled: { text: '已停用', color: 'default' }
};

/**
 * 内置工具的输出参数兜底声明，key 就是 plugin_tool.code，
 * 与 Python 执行器 AVAILABLE_TOOLS 的注册名一一对应。
 *
 * 库里 math__calculator、http__request 两行的 output_schema 是 NULL：
 * V1.5.1 那条 INSERT 的列清单里根本没有 output_schema。后端把 NULL 原样返回，
 * 详情页就只能显示成「后端未声明」。这份只在后端给 null 时顶上，后端一有值就以后端为准，
 * 所以内容必须与 plugin_tools.py 各 invoke 的 return 逐字段保持一致；
 * 它只影响这张表的显示，后端接口返回的仍然是 null。
 */
export const BUILTIN_OUTPUT_SCHEMAS: Record<string, JsonSchema> = {
  echo_text: {
    type: 'object',
    properties: {
      echo: { type: 'string', description: '原样回显的文本' }
    },
    required: ['echo']
  },
  web_search: {
    type: 'object',
    properties: {
      query: { type: 'string', description: '搜索关键词' },
      results: {
        type: 'array',
        items: { type: 'string' },
        description: '命中结果列表，每项形如「【标题】: 摘要」'
      },
      error: { type: 'string', description: '执行失败时的错误信息' }
    },
    required: ['query', 'results']
  },
  calculator: {
    type: 'object',
    properties: {
      expression: { type: 'string', description: '原样回传的表达式，例如 1+1' },
      result: { type: 'number', description: '表达式求值结果' },
      error: { type: 'string', description: '求值失败时的错误信息，形如「计算失败: ...」' }
    },
    required: ['expression', 'result']
  },
  request: {
    type: 'object',
    properties: {
      status_code: { type: 'integer', description: 'HTTP 响应状态码，例如 200' },
      body: { type: 'string', description: '响应体正文，最多取前 500 个字符' },
      error: { type: 'string', description: '请求失败时的错误信息，形如「请求失败: ...」' }
    },
    required: ['status_code', 'body']
  }
};

// minicoze-web/src/components/plugin/pluginLabels.ts
import type { JsonSchema, PluginStatus, PluginType } from '../../types/plugin';

/** 列表卡片、详情页、新建弹窗共用一份，避免同一枚举在不同页面显示成不同中文 */
export const TYPE_LABEL: Record<PluginType, string> = {
  builtin: '内置',
  http: 'HTTP'
};

export const STATUS_LABEL: Record<PluginStatus, { text: string; color: string }> = {
  active: { text: '已启用', color: 'success' },
  disabled: { text: '已停用', color: 'default' }
};

/**
 * 内置工具的输出参数兜底声明，key 与 Python 执行器 AVAILABLE_TOOLS 的注册名一致。
 *
 * 内置工具的行是靠仓库外的 seed SQL 手工灌进库的，echo_text、web_search 两行的
 * output_schema 在库里就是 NULL。后端一旦给出值就以后端为准，这份只在 null 时顶上，
 * 所以内容必须与后端的声明逐字保持一致。
 */
export const BUILTIN_OUTPUT_SCHEMAS: Record<string, JsonSchema> = {
  system__echo_text: {
    type: 'object',
    properties: {
      echo: { type: 'string', description: '原样回显的文本' }
    },
    required: ['echo']
  },
  search__web_search: {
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
  }
};

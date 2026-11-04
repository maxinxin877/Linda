// minicoze-web/src/components/plugin/pluginLabels.ts
import type { PluginStatus, PluginType } from '../../types/plugin';

/** 列表卡片、详情页、新建弹窗共用一份，避免同一枚举在不同页面显示成不同中文 */
export const TYPE_LABEL: Record<PluginType, string> = {
  builtin: '内置',
  http: 'HTTP'
};

export const STATUS_LABEL: Record<PluginStatus, { text: string; color: string }> = {
  active: { text: '已启用', color: 'success' },
  disabled: { text: '已停用', color: 'default' }
};

// minicoze-web/src/types/plugin.ts
//
// 对齐后端 com.minicoze.server.plugin 包。可空性按 V1.5__create_plugin_tables.sql 的列约束逐条核对，
// 不是估的：NOT NULL 的列写成必填，可空的列写成 `| null`。
// 后端 application.yml 配了 `jackson.default-property-inclusion: always`，
// 所以每个字段都一定会出现在 JSON 里（值可能是 null），因此这里用 `| null` 而不是 `?:`。

/** JSON Schema 原文。后端用 Jackson JsonNode 承载，结构由业务自定义 */
export type JsonSchema = Record<string, unknown>;

/** 工具入参的实际值，形状由该工具的 parameters Schema 决定 */
export type ToolArgs = Record<string, unknown>;

/**
 * plugin.type 的 CHECK 约束（V1.6.10 起三个值）。
 * builtin 只由 V1.5.x 种子脚本写，用户在页面上新建的走 createPlugin 恒为 'custom'；
 * 前端按这一列区分「内置 / 自定义」，并且只在 'custom' 上给删除入口。
 */
export type PluginType = 'builtin' | 'custom' | 'http';

/** plugin.status 与 plugin_tool.status 的 CHECK 约束 */
export type PluginStatus = 'active' | 'disabled';

/** GET /plugins 的 list 元素，对应后端 PluginVO */
export interface PluginVO {
  /** 后端是 Long，经 @JsonSerialize(ToStringSerializer) 序列化成字符串。写成 number 会在比较时静默失效 */
  id: string;
  code: string;
  name: string;
  description: string | null;
  icon: string | null;
  type: PluginType;
  status: PluginStatus;
  /** LocalDateTime，Spring Boot 默认输出 ISO-8601 字符串，如 "2026-11-03T12:34:56" */
  createdAt: string;
}

/** 插件下的单个工具，对应后端 PluginToolVO */
export interface PluginToolVO {
  id: string;
  pluginId: string;
  code: string;
  name: string;
  description: string;
  /** NOT NULL，但后端只校验它是 JsonNode，可能是 {} 或缺 properties */
  parameters: JsonSchema;
  /** 可空列，且 inclusion=always 会显式返回 null */
  outputSchema: JsonSchema | null;
  status: PluginStatus;
}

/** GET /plugins/{id}，对应后端 PluginDetailVO（= PluginVO 全部字段 + tools） */
export interface PluginDetailVO extends PluginVO {
  tools: PluginToolVO[];
}

/** GET /plugins 的 data。注意 total 不可信，见 api/plugin.ts 的注释 */
export interface PluginListData {
  total: number;
  page: number;
  pageSize: number;
  list: PluginVO[];
}

/** POST /plugins 请求体，对应 CreatePluginRequestDTO */
export interface CreatePluginRequest {
  /** @NotBlank @Size(max = 50) */
  name: string;
  /** @NotBlank @Size(max = 64)，DDL 上 uk_plugin_code 是全表唯一，重复会报错 */
  code: string;
  /** @Size(max = 500) */
  description?: string;
  /**
   * 前端压缩后的图片本体：256×256 JPEG 的 data URL，做法与个人中心头像一致，
   * 不走上传接口、不依赖对象存储。
   * 上限 200000 字符由前端拦（CreatePluginModal 的 ICON_MAX_LENGTH），
   * 后端 CreatePluginRequestDTO 的 icon 上没有 @Size，拦不住超长串。
   * 注意 GET /plugins 会把这一列整串带回来，所以图片不能放任变大。
   */
  icon?: string;
}

/** POST /plugins/{id}/tools 请求体，对应 CreatePluginToolRequestDTO */
export interface CreatePluginToolRequest {
  /** @NotBlank @Size(max = 50) */
  name: string;
  /** @NotBlank @Size(max = 64)，DDL 上 uk_tool_plugin_code 是「同插件内」唯一 */
  code: string;
  /** @NotBlank @Size(max = 1000)，这条描述是给模型看的 */
  description: string;
  /** @NotNull */
  parameters: JsonSchema;
  outputSchema?: JsonSchema;
}

/** POST /plugins/{id}/tools/{toolId}/test 请求体，对应 TestToolRequestDTO */
export interface TestToolRequest {
  /** @NotNull */
  args: ToolArgs;
}

/**
 * 工具执行结果，对应 PluginServiceImpl.testTool 返回的那个 Map。
 * 五个字段都来自真实执行：success 由 Python 执行器给，data 是它的返回值，
 * error 只在执行失败时有值（Python 没起、工具没注册、执行抛异常），
 * durationMs 是 Java 侧从发起到拿到响应的实测耗时。
 * 判成功仍写 `result.success === true`，别用 `if (!result.success)`。
 */
export interface ToolResult {
  /** tc_test_ + 发起时刻的毫秒时间戳 */
  toolCallId: string;
  success: boolean;
  data: unknown;
  error: string | null;
  durationMs: number;
}

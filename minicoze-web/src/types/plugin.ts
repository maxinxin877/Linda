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
 * plugin.type 的 CHECK 约束有三个值（V1.6.10 加了 custom）：
 * builtin = 种子脚本维护、不可删；custom = 用户在插件市场自建、可删；http = 预留。
 *
 * 曾经这里只写了 builtin | http，于是自建插件（custom）在 TYPE_LABEL 里查不到，
 * 详情页会渲染成「undefined插件」。类型收窄到两个值不会报错，只会静默显示异常，
 * 所以必须以数据库约束为准。
 */
export type PluginType = 'builtin' | 'http' | 'custom';

/** plugin_tool.type：builtin = Python 侧已注册的实现；http = 用户自建，按 httpConfig 发请求 */
export type ToolType = 'builtin' | 'http';

/** 自定义 HTTP 工具支持的请求方法，与后端 ALLOWED_HTTP_METHODS 逐字一致 */
export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

/**
 * 自定义 HTTP 工具的请求配置，对应 plugin_tool.http_config。
 *
 * 注意 headers 的值：写入时后端会逐个加密落库，读取时一律回 '******'。
 * 也就是说这个结构只能用来展示"配了哪些请求头"，永远拿不到明文，
 * 前端不要试图回填到输入框里做"编辑"。
 */
export interface HttpConfig {
  /** 必填，http:// 或 https:// 开头；路径里可用 {参数名} 占位 */
  url: string;
  /** 不填后端按 GET 处理 */
  method?: HttpMethod;
  /** 请求头，值只用于提交；读回来时是掩码 */
  headers?: Record<string, string> | null;
  /** 1000 ~ 20000，后端不填按 10000 */
  timeoutMs?: number | null;
  /** 显式声明哪些入参走 query；与 bodyParams 都不填时按方法推断 */
  queryParams?: string[] | null;
  /** 显式声明哪些入参走请求体 */
  bodyParams?: string[] | null;
}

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
  /** V2.10.0 之前创建的存量行没有这个字段值，后端统一按 builtin 返回 */
  type: ToolType;
  /** 仅 type=http 时有值，headers 的 value 恒为掩码 */
  httpConfig: HttpConfig | null;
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
   * DTO 上没有 @Size，但 DDL 是 VARCHAR(255)。
   * 超过 255 不会得到干净的参数错误，会撞数据库列宽变成 500，所以前端必须自己限住。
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
  /** 不传后端按 builtin 处理，这样未升级的调用方行为不变 */
  type?: ToolType;
  /** type=http 时后端强制要求，且 url 不能指向内网 */
  httpConfig?: HttpConfig;
}

/** POST /plugins/{id}/tools/{toolId}/test 请求体，对应 TestToolRequestDTO */
export interface TestToolRequest {
  /** @NotNull */
  args: ToolArgs;
}

/**
 * PUT /plugins/{id} 请求体，对应 UpdatePluginRequestDTO。
 *
 * PUT 是全量覆盖：description / icon 传 null 就是清空，不是"不修改"。
 * 没有 code —— 它是工具全名的前缀，改了会让已绑定的 Agent 拼出不存在的工具名。
 */
export interface UpdatePluginRequest {
  /** @NotBlank @Size(max = 50) */
  name: string;
  /** @Size(max = 500)，传 null / 空串都会把库里的描述清掉 */
  description?: string | null;
  /** V1.6.9 之后这一列是 TEXT，可存 base64 data URL */
  icon?: string | null;
}

/**
 * PUT /plugins/{id}/tools/{toolId} 请求体，对应 UpdatePluginToolRequestDTO。
 *
 * 同样没有 code 和 type：code 被 eval_dataset、workflow 节点按字符串引用，
 * type 决定执行路径，两者改了都等于换工具。
 */
export interface UpdatePluginToolRequest {
  name: string;
  description: string;
  parameters: JsonSchema;
  outputSchema?: JsonSchema | null;
  /** 仅 http 类型工具需要；headers 的值留空表示保留库里原值 */
  httpConfig?: HttpConfig;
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

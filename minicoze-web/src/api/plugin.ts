// minicoze-web/src/api/plugin.ts
//
// 这一层唯一知道 URL。不做 try/catch、不弹提示：
// 统一响应结构的拆解和错误提示都在 utils/request.ts 的拦截器与 unwrap 里做完了，
// 页面拿到的直接就是 data。
import { http, type RequestConfig } from '../utils/request';
import type {
  PluginListData,
  PluginDetailVO,
  PluginStatus,
  CreatePluginRequest,
  CreatePluginToolRequest,
  UpdatePluginRequest,
  UpdatePluginToolRequest,
  ToolArgs,
  ToolResult
} from '../types/plugin';

/**
 * 插件列表：GET /plugins
 *
 * 后端 PluginServiceImpl.listPlugins(String keyword) 只接收 keyword，page / pageSize 压根没往下传，
 * total 塞的是 list.size()（当前页条数，不是总数），所以传 page=2 拿回来的还是同一批。
 * 结论：这里一次性取足够大的 pageSize，**分页与筛选全在前端做** —— 不是漏做，是后端还没做。
 * 等她把分页接上，把这个常量、调用处的客户端分页和注释一起改掉。
 *
 * keyword 后端只对 name 做 LIKE，不匹配 code 和 description。
 * 所以这里**不传 keyword**：把搜索框交给后端会让「搜 code 搜不到」，而且每敲一个字打一次网络。
 * 前端拿到全量自己过滤，匹配面反而比后端宽。
 */
const LIST_PAGE_SIZE = 1000;

export function listPlugins(config?: RequestConfig): Promise<PluginListData> {
  return http.get<PluginListData>('/plugins', { params: { page: 1, pageSize: LIST_PAGE_SIZE }, ...config });
}

/** 插件详情（含工具列表）：GET /plugins/{id} */
export function getPluginDetail(id: string, config?: RequestConfig): Promise<PluginDetailVO> {
  return http.get<PluginDetailVO>(`/plugins/${id}`, config);
}

/** 新建插件：POST /plugins。后端返回的是完整的 PluginDetailVO，tools 为空数组 */
export function createPlugin(data: CreatePluginRequest): Promise<PluginDetailVO> {
  return http.post<PluginDetailVO>('/plugins', data);
}

/** 在指定插件下新建工具：POST /plugins/{id}/tools */
export function createPluginTool(
  pluginId: string,
  data: CreatePluginToolRequest
): Promise<PluginDetailVO> {
  return http.post<PluginDetailVO>(`/plugins/${pluginId}/tools`, data);
}

/**
 * 修改插件：PUT /plugins/{id}
 *
 * 全量覆盖语义，description / icon 传 null 就是清空。code 不在请求体里，
 * 后端也不接受 —— 它参与工具全名拼接，改了已绑定的 Agent 会全部失效。
 */
export function updatePlugin(id: string, data: UpdatePluginRequest): Promise<PluginDetailVO> {
  return http.put<PluginDetailVO>(`/plugins/${id}`, data);
}

/**
 * 启用 / 停用插件：PATCH /plugins/{id}/status
 *
 * 停用后 GET /plugins/{id} 与列表都查不到它（后端把 disabled 当不存在），
 * 所以这里返回的详情是后端手工组装的，前端可以直接用返回值刷新页面，
 * 但下一次进详情页就会 404 —— 这是预期行为。
 */
export function updatePluginStatus(id: string, status: PluginStatus): Promise<PluginDetailVO> {
  return http.patch<PluginDetailVO>(`/plugins/${id}/status`, { status });
}

/** 删除插件：DELETE /plugins/{id}，软删并连带软删其下工具 */
export function deletePlugin(id: string): Promise<void> {
  return http.delete<void>(`/plugins/${id}`);
}

/** 修改工具：PUT /plugins/{id}/tools/{toolId}，code 与 type 不可改 */
export function updatePluginTool(
  pluginId: string,
  toolId: string,
  data: UpdatePluginToolRequest
): Promise<PluginDetailVO> {
  return http.put<PluginDetailVO>(`/plugins/${pluginId}/tools/${toolId}`, data);
}

/** 启用 / 停用工具：PATCH /plugins/{id}/tools/{toolId}/status */
export function updatePluginToolStatus(
  pluginId: string,
  toolId: string,
  status: PluginStatus
): Promise<PluginDetailVO> {
  return http.patch<PluginDetailVO>(`/plugins/${pluginId}/tools/${toolId}/status`, { status });
}

/** 删除工具：DELETE /plugins/{id}/tools/{toolId}，软删；内置工具不可删 */
export function deletePluginTool(pluginId: string, toolId: string): Promise<void> {
  return http.delete<void>(`/plugins/${pluginId}/tools/${toolId}`);
}

/**
 * 测试工具执行：POST /plugins/{id}/tools/{toolId}/test
 *
 * 真实执行：后端 PluginServiceImpl.testTool 会把 args 转发到本机 Python 执行器
 * POST http://localhost:8000/ai/tools/{toolCode}/invoke，由 Python 真的联网跑，
 * durationMs 是实测值。V1.5.8 之后 plugin_tool.code 是裸名（get_weather），
 * Python 执行器按同一个裸名注册，两侧不再需要拼接。
 *
 * Python 侧目前只注册了内置实现：get_current_time、echo_text、
 * get_weather、web_search、calculator、request。其余工具（含自建工具）会拿到 404，
 * 后端把它转成 success=false + error 文案，HTTP 仍是 200，所以走 result 分支不进 requestError。
 * Python 服务没启动时同理，是执行失败而不是请求失败。
 *
 * 缺必填参数仍会在转发之前被 validateArgs 拦下，抛 code 40000（HTTP 仍是 200）。
 * 这是插件页唯一的工具执行入口。
 */
export function testTool(
  pluginId: string,
  toolId: string,
  args: ToolArgs,
  config?: RequestConfig
): Promise<ToolResult> {
  return http.post<ToolResult>(`/plugins/${pluginId}/tools/${toolId}/test`, { args }, config);
}

/*
 * 后端还有一个 POST /tools/{pluginId}/{toolCode}/invoke（PluginServiceImpl.invokeTool），
 * 但它的 ToolInvokeRequestDTO.agentId 是 @NotBlank，调用方是核心 E/C 而不是插件管理页，
 * 前端没有 agentId 的取值来源，所以这一条不接。
 */

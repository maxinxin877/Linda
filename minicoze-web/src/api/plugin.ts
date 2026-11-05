// minicoze-web/src/api/plugin.ts
//
// 这一层唯一知道 URL。不做 try/catch、不弹提示：
// 统一响应结构的拆解和错误提示都在 utils/request.ts 的拦截器与 unwrap 里做完了，
// 页面拿到的直接就是 data。
import { http, type RequestConfig } from '../utils/request';
import type {
  PluginListData,
  PluginDetailVO,
  CreatePluginRequest,
  CreatePluginToolRequest,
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
 * 测试工具执行：POST /plugins/{id}/tools/{toolId}/test
 *
 * ⚠️ 后端 PluginServiceImpl.testTool 全程不发一次 HTTP，也不查任何执行器：
 * success 恒为 true、durationMs 恒为 85，args 里含 city 才回 {city, temp:22, condition:"晴天"}，
 * 否则回 {result:"模拟执行成功"}。界面上要照实标注，别当成真执行。
 *
 * 但它也**不是无条件成功**：造数据之前先跑 validateArgs，缺必填照样抛 code 40000
 * （HTTP 仍是 200，因为 40000 在 ErrorCode 里映射的就是 200）。
 * 所以「模拟执行」这条路也能红，红的原因是入参没过校验，不是工具没接通。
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

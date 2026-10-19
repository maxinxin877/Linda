package com.minicoze.server.common.model;

import java.util.List;
import java.util.Map;

/**
 * Java → Python 的请求体（跨进程契约）。
 *
 * <p><b>冻结契约，双方不得单方面改字段。</b>Python 侧对应
 * {@code minicoze-ai/app/agent/schema.py}（待实现），两端字段名必须完全一致。
 *
 * <p>⚠️ <b>不要加 traceId 字段</b>：trace_id 走 HTTP 头 {@code X-Trace-Id}，
 * 不进报文体——头可以被网关日志统一记录，而报文体可能整体落库（含用户输入），
 * 放头里更容易排查也不会污染业务数据。
 *
 * @param agentConfig Agent 配置（模型、systemPrompt、参数等），由核心 E 装配
 * @param messages    历史消息 + 本轮输入，按时间正序
 * @param tools       可用工具清单，由核心 E 组装后传入
 * @param variables   变量占位（如当前时间、用户昵称），供 prompt 模板引用
 * @param traceId     本次链路 id。<b>仅作日志兜底，正常走 HTTP 头</b>；
 *                    缺失时 Python 侧不会自行生成
 */
public record AgentRuntimeContext(
        AgentConfig agentConfig,
        List<AgentMessage> messages,
        List<AgentTool> tools,
        Map<String, Object> variables,
        String traceId) {

    /**
     * Agent 配置。
     *
     * @param agentId      核心 A 的 agent.id
     * @param versionId    本次使用的版本 id（对应 {@code message.agent_version_id}）
     * @param modelId      核心 D 的 model_config.id
     * @param modelName    模型名，仅供日志与展示
     * @param systemPrompt 系统提示词
     * @param temperature  采样温度
     * @param maxTokens    单次生成上限
     * @param extra        其余透传参数（如 topP）
     */
    public record AgentConfig(
            Long agentId,
            Long versionId,
            Long modelId,
            String modelName,
            String systemPrompt,
            Double temperature,
            Integer maxTokens,
            Map<String, Object> extra) {
    }

    /**
     * 一条消息。
     *
     * @param role    USER / ASSISTANT / SYSTEM / TOOL
     * @param content 已聚合的完整文本。⚠️ 本次请求里传的是完整历史，不是增量
     * @param name    工具消息时为工具名，可空
     */
    public record AgentMessage(String role, String content, String name) {
    }

    /**
     * 一个可用工具。
     *
     * <p>🔴 <b>由 Java 组装后传入，Python 不查绑定表</b> ——
     * 这样 Python 可以脱库单测，也不会因绑定表变更导致行为漂移。
     *
     * <p>工具名编码（核心 E 只做路由，不做执行）：
     * <ul>
     *   <li>插件：{@code ${plugin.code}__${tool.code}} → 路由到核心 F</li>
     *   <li>工作流：{@code __workflow__${workflowVersionId}} → 路由到核心 C</li>
     * </ul>
     *
     * @param name        编码后的工具名
     * @param description 描述，供 LLM 判断何时调用
     * @param parameters  JSON Schema 形式的参数定义
     */
    public record AgentTool(String name, String description, Map<String, Object> parameters) {
    }
}
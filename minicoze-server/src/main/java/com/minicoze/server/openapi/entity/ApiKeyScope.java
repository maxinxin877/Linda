package com.minicoze.server.openapi.entity;

import java.util.ArrayList;
import java.util.List;

/**
 * API Key 的授权范围，对应 {@code api_key.scope} 列（JSONB）。
 *
 * <p>表结构默认值：{@code {"agents": ["*"], "tools": []}}。
 * <ul>
 *   <li>{@code agents} = {@code ["*"]} 表示不限制可调用的智能体；
 *       存了具体 ID，则这把 Key 只能调对应智能体。</li>
 *   <li>{@code tools} 为工具预留，本期不校验。</li>
 * </ul>
 *
 * <p>映射用 {@code JacksonTypeHandler}，写入依赖 jdbc url 上的
 * {@code stringtype=unspecified}（否则 String 写 jsonb 列会报类型不匹配）。
 */
public class ApiKeyScope {

    /**
     * 不限制的通配符
     */
    public static final String ANY = "*";

    /**
     * 可调用的智能体 ID；{@code ["*"]} 表示不限
     */
    private List<String> agents = new ArrayList<>();

    /**
     * 可调用的工具，当前未启用
     */
    private List<String> tools = new ArrayList<>();

    public ApiKeyScope() {
    }

    /**
     * 绑定到唯一某个智能体
     */
    public static ApiKeyScope ofAgent(String agentId) {
        ApiKeyScope scope = new ApiKeyScope();
        scope.setAgents(List.of(agentId));
        return scope;
    }

    /**
     * 不限定智能体
     */
    public static ApiKeyScope anyAgent() {
        ApiKeyScope scope = new ApiKeyScope();
        scope.setAgents(List.of(ANY));
        return scope;
    }

    /**
     * 是否允许调用该智能体。
     *
     * <p>agents 为空按不限处理：早期创建的 Key 可能落的是空对象，
     * 直接判成禁止会让存量 Key 全部失效。
     */
    public boolean allows(String agentId) {
        if (agents == null || agents.isEmpty()) {
            return true;
        }
        if (agents.contains(ANY)) {
            return true;
        }
        return agentId != null && agents.contains(agentId);
    }

    /**
     * 取绑定的唯一智能体 ID。
     *
     * @return 未绑定（不限）或绑了多个时返回 null —— 这两种情况下
     *         「不带 agentId 的地址」无法确定调哪个智能体
     */
    public String boundAgentId() {
        if (agents == null || agents.isEmpty() || agents.contains(ANY)) {
            return null;
        }
        return agents.size() == 1 ? agents.get(0) : null;
    }

    public List<String> getAgents() {
        return agents;
    }

    public void setAgents(List<String> agents) {
        this.agents = agents == null ? new ArrayList<>() : agents;
    }

    public List<String> getTools() {
        return tools;
    }

    public void setTools(List<String> tools) {
        this.tools = tools == null ? new ArrayList<>() : tools;
    }
}

package com.minicoze.server.agent.service;

import java.util.List;

/**
 * Read-only access to resources enabled for an Agent.
 *
 * <p>Resource modules may inject this interface to resolve Agent bindings.
 * Binding mutations remain owned by {@link AgentService}.</p>
 */
public interface AgentResourceBindingQueryService {

    List<Long> getEnabledPluginIds(Long agentId);

    List<Long> getEnabledKnowledgeBaseIds(Long agentId);

    List<Long> getEnabledWorkflowIds(Long agentId);
}

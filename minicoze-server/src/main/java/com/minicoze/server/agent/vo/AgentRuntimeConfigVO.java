package com.minicoze.server.agent.vo;
import java.math.BigDecimal; import java.util.List;
public record AgentRuntimeConfigVO(
  String agentId,
  String createdBy,
  String versionId,
  String systemPrompt,
  String modelConfigId,
  String modelProvider,
  String modelName,
  BigDecimal temperature,
  BigDecimal topP,
  Integer maxTokens,
  Integer historyTurns,
  Integer toolCallLimit,
  List<Long> workflows,
  List<Long> kbs,
  List<Long> plugins) {
  /** 兼容旧测试和调用方；未配置时由运行时使用默认轮数。 */
  public AgentRuntimeConfigVO(String agentId, String createdBy, String versionId,
      String systemPrompt, String modelConfigId, String modelProvider, String modelName,
      BigDecimal temperature, BigDecimal topP, Integer maxTokens, Integer historyTurns,
      List<Long> workflows, List<Long> kbs, List<Long> plugins) {
    this(agentId, createdBy, versionId, systemPrompt, modelConfigId, modelProvider, modelName,
        temperature, topP, maxTokens, historyTurns, null, workflows, kbs, plugins);
  }
}

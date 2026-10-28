package com.minicoze.server.agent.vo;
import java.math.BigDecimal; import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonFormat; import java.util.Map;
public record ResourceBindingVO(String bindId,String agentId,String resourceId,Boolean enabled,Integer topK,BigDecimal scoreThreshold,Map<String,Object> configJson,@JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ssXXX") OffsetDateTime createdAt) {}

package com.minicoze.server.agent.client;
import com.fasterxml.jackson.databind.JsonNode; import com.minicoze.server.common.ErrorCode; import com.minicoze.server.common.exception.BusinessException; import org.springframework.beans.factory.annotation.Qualifier; import org.springframework.stereotype.Component; import org.springframework.web.client.RestClient;
@Component public class ModelConfigClient {
 private final RestClient client; public ModelConfigClient(@Qualifier("modelRestClient") RestClient client){this.client=client;}
 public JsonNode getActive(Long id){ JsonNode body=client.get().uri("/api/models/{id}",id).retrieve().body(JsonNode.class); if(body==null||body.path("code").asInt(-1)!=0) throw new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND); JsonNode data=body.path("data"); if(data.isMissingNode()||!"active".equalsIgnoreCase(data.path("status").asText())) throw new BusinessException(ErrorCode.MODEL_STATUS_ILLEGAL); return data; }
}

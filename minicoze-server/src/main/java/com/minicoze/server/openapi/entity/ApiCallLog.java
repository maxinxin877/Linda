package com.minicoze.server.openapi.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 调用流水实体，对应表 {@code api_call_log}（db 文档 §3.2）。
 *
 * <p>⚠️ <b>id 用 {@link IdType#ASSIGN_ID}（应用层雪花），刻意偏离 DDL 的 BIGSERIAL</b>：
 * 本表的核心用法是「流式调用先 INSERT 占位行、拿到 id、流结束时再 UPDATE 补齐」，
 * 必须<b>立刻拿到主键</b>。交给库自增要靠 PG 的 {@code getGeneratedKeys} 回填，
 * 一旦配置不生效就拿不到 id，后续 UPDATE 全部落空、日志永不落定、日配额恒为 0。
 * 显式插入雪花值完全合法（BIGSERIAL 只是给了 default），序列与实际 id 不同步但无业务依赖。
 * <br>👉 若你坚持按文档走库自增，把这里改成 {@link IdType#AUTO} 并确认 PG 能回填即可。
 *
 * <p>⚠️ <b>没有 {@code createdAt} 的自动填充</b>（工程里无 MetaObjectHandler）：
 * 保持 null 即可，MyBatis-Plus 默认 NOT_NULL 策略不会把它写进 INSERT，
 * 由数据库 {@code DEFAULT CURRENT_TIMESTAMP} 兜底。UPDATE 同理不会覆盖它。
 *
 * <p>⚠️ <b>只追加、不改</b>：唯一例外是流式占位行的落定 UPDATE，且只做一次。
 */
@TableName("api_call_log")
public class ApiCallLog implements Serializable {
    private static final long serialVersionUID = 1L;
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    //sdk诊断主键，本期未引入requestid,暂时与traceid同值
    private String requestId;
    //对外的32位hex traceId:上游不存这里，见upstreamId
    private String traceId;

    //用哪key调用的，401未通过时为null
    private Long apiKeyId;
    private Long userId;
    //调用的agent，冗余存id不建fk
    private Long agentId;
    private String endpoint;
    private String method;

    //请求体快照，超4kb截断
    private String requestBody;

    //请求体快照，超4kb截断
    private String responseBody;

    private Integer responseStatus;

    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
    private Integer durationMs;
    private String errorCode;

    private String clientIp;
    private String userAgent;

    //调用核心e时新生成的上游traceId,排故障用它才能对上e侧日志
    private String upstreamTraceId;
    private LocalDateTime createdAt;


    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public Long getApiKeyId() {
        return apiKeyId;
    }

    public void setApiKeyId(Long apiKeyId) {
        this.apiKeyId = apiKeyId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getAgentId() {
        return agentId;
    }

    public void setAgentId(Long agentId) {
        this.agentId = agentId;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getMethod() {
        return method;
    }

    public void setMethod(String method) {
        this.method = method;
    }

    public String getRequestBody() {
        return requestBody;
    }

    public void setRequestBody(String requestBody) {
        this.requestBody = requestBody;
    }

    public String getResponseBody() {
        return responseBody;
    }

    public void setResponseBody(String responseBody) {
        this.responseBody = responseBody;
    }

    public Integer getResponseStatus() {
        return responseStatus;
    }

    public void setResponseStatus(Integer responseStatus) {
        this.responseStatus = responseStatus;
    }

    public Integer getPromptTokens() {
        return promptTokens;
    }

    public void setPromptTokens(Integer promptTokens) {
        this.promptTokens = promptTokens;
    }

    public Integer getCompletionTokens() {
        return completionTokens;
    }

    public void setCompletionTokens(Integer completionTokens) {
        this.completionTokens = completionTokens;
    }

    public Integer getTotalTokens() {
        return totalTokens;
    }

    public void setTotalTokens(Integer totalTokens) {
        this.totalTokens = totalTokens;
    }

    public Integer getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(Integer durationMs) {
        this.durationMs = durationMs;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public String getUpstreamTraceId() {
        return upstreamTraceId;
    }

    public void setUpstreamTraceId(String upstreamTraceId) {
        this.upstreamTraceId = upstreamTraceId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

}

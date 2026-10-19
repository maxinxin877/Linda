package com.minicoze.server.common;

/**
 * 团队统一错误码，与 docs/错误码约束.pdf 对齐。
 * <p>编码规则：按业务域分段，HTTP 状态由 GlobalExceptionHandler 根据 code 范围映射。
 */
public enum ErrorCode {

    // ========== 通用成功 ==========
    /** 成功 */
    OK(0, "ok"),

    // ========== 4xx 业务错误（HTTP 200，由业务 code 表达具体错误） ==========
    /** 参数校验失败 */
    PARAM_INVALID(40000, "参数校验失败"),
    /** 用户名已存在 */
    USER_EXISTS(40001, "用户名已存在"),
    /** 邮箱或密码错误 */
    LOGIN_FAILED(40002, "邮箱或密码错误"),

    /** OAuth 未配置 */
    OAUTH_NOT_CONFIGURED(40010, "OAuth 未配置"),
    /** 不支持的 OAuth 提供商 */
    OAUTH_PROVIDER_NOT_SUPPORTED(40011, "不支持的 OAuth 提供商"),
    /** OAuth 授权失败 */
    OAUTH_FAILED(40012, "OAuth 授权失败"),

    // ========== 401/403/404 认证与资源 ==========
    /** 未认证或令牌无效 */
    UNAUTHORIZED(40100, "未认证或令牌无效"),
    /** API Key 无效或已撤销 */
    API_KEY_INVALID(40101, "API Key 无效或已撤销"),
    /** 无权限 */
    FORBIDDEN(40300, "无权限"),
    /** 资源不存在 */
    NOT_FOUND(40400, "资源不存在"),
    /** 模型配置不存在或已删除 */
    MODEL_CONFIG_NOT_FOUND(40401, "模型配置不存在或已删除"),

    // ========== 409 冲突 ==========
    /** 会话已软删除，不可继续对话 */
    CONVERSATION_DELETED(40900, "会话已软删除，不可继续对话"),
    /** 重复提交：相同 traceId 已有链路记录 */
    DUPLICATE_TRACE_ID(40901, "重复提交：相同 traceId 已有链路记录"),
    /** Agent 草稿版本冲突 */
    AGENT_VERSION_CONFLICT(40902, "Agent 草稿版本冲突"),
    /** Agent 尚未发布，不能正式运行 */
    AGENT_NOT_PUBLISHED(40903, "Agent 尚未发布，不能正式运行"),

    /** 请求过于频繁（限流） */
    RATE_LIMIT(42900, "请求过于频繁"),

    // ========== 44xxx RAG / 知识库 / 文件 / 模型 / 发布 ==========
    /** 知识库不存在（KB ID 无效或已删除） */
    KB_NOT_FOUND(44001, "知识库不存在（KB ID 无效或已删除）"),
    /** 文档状态非法 */
    DOCUMENT_STATUS_INVALID(44002, "文档状态非法"),
    /** 向量维度不一致 */
    VECTOR_DIMENSION_MISMATCH(44003, "向量维度不一致"),
    /** 库名已存在 */
    KB_NAME_EXISTS(44004, "库名已存在"),
    /** 文档重复（同库同 file_hash，返回原 docId） */
    DOCUMENT_DUPLICATE(44005, "文档重复（同库同 file_hash，返回原 docId）"),
    /** 模型名称已存在 */
    MODEL_NAME_EXISTS(44006, "模型名称已存在"),
    /** 模型状态不满足操作 */
    MODEL_STATUS_NOT_ALLOWED(44007, "模型状态不满足操作"),
    /** 内置服务商不可用 */
    BUILT_IN_PROVIDER_UNAVAILABLE(44008, "内置服务商不可用"),
    /** 资源被引用，禁止删除 */
    RESOURCE_REFERENCED(44009, "资源被引用，禁止删除"),
    /** 发布被阻断（绑定中存在失效知识库） */
    PUBLISH_BLOCKED_INVALID_KB(44010, "发布被阻断（绑定中存在失效知识库）"),
    /** 文件过大 */
    FILE_TOO_LARGE(44011, "文件过大"),
    /** 文件格式不支持 */
    FILE_FORMAT_NOT_SUPPORTED(44012, "文件格式不支持"),
    /** OSS 上传失败 */
    OSS_UPLOAD_FAILED(44013, "OSS 上传失败"),
    /** 文件为空 */
    FILE_EMPTY(44014, "文件为空"),
    /** 发布被阻断，绑定的插件不可用 */
    PUBLISH_BLOCKED_PLUGIN_UNAVAILABLE(44015, "发布被阻断，绑定的插件不可用"),
    /** 发布被阻断，绑定的工作流不可用 */
    PUBLISH_BLOCKED_WORKFLOW_UNAVAILABLE(44016, "发布被阻断，绑定的工作流不可用"),

    // ========== 5xx 服务器 / 下游错误 ==========
    /** 服务内部错误 */
    INTERNAL_ERROR(50000, "服务内部错误"),
    /** Agent 服务（Python）不可用 */
    AGENT_UNAVAILABLE(50201, "Agent 服务不可用"),
    /** Agent 服务超时 */
    AGENT_TIMEOUT(50401, "Agent 服务超时"),
    /** 流超长强制断流 */
    STREAM_TOO_LONG(50402, "流超长强制断流");

    private final int code;
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}

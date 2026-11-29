package com.minicoze.server.common;

/**
 * 全团队统一业务错误码。真源是飞书《团队错误码约束》表格，不得私自定义，新增须先登记。
 * HTTP 状态码统一取第 3 个参数 httpStatus（2026-10-28 方案 A），由 GlobalExceptionHandler
 * 按码逐条映射。按字段而不是按码段推断：新增码落在区间外时，区间推断会静默退成 200 且不报错，
 * 字段漏了则编译期就发现。
 * 码段分配：400xx 认证注册、401xx 未认证/API Key、403xx 权限、404xx 资源不存在、
 * 409xx 状态冲突、429xx 限流、440xx 知识库/模型/插件/工作流、5xxxx 服务端与下游。
 * 40000 与 40001 极易混淆：40000 是参数校验失败（通用），40001 是用户名已存在（仅注册模块）。
 * 参数校验一律用 40000。
 */
public enum ErrorCode {

    /** 成功 */
    OK(0, "ok", 200),

    // ===== 400xx 认证与注册（基础 A 为主） =====

    /** 参数校验失败。通用码，任何模块的入参问题都用它 */
    PARAM_INVALID(40000, "参数校验失败", 200),

    /** 用户名已存在。仅基础 A 注册模块使用 */
    USERNAME_EXISTS(40001, "用户名已存在", 200),

    /** 邮箱或密码错误。登录失败时返回，勿区分二者以免泄露账号是否存在 */
    EMAIL_OR_PASSWORD_WRONG(40002, "邮箱或密码错误", 200),

    /** OAuth 未配置：后端没有配置该 OAuth 提供商的密钥 */
    OAUTH_NOT_CONFIGURED(40010, "OAuth 未配置", 200),

    /** 不支持的 OAuth 提供商：传了 github / google 以外的 provider */
    OAUTH_PROVIDER_UNSUPPORTED(40011, "不支持的 OAuth 提供商", 200),

    /** OAuth 授权失败：换码失败、回调地址不一致等 */
    OAUTH_AUTHORIZE_FAILED(40012, "OAuth 授权失败", 200),

    // ===== 401xx 未认证 =====

    /** 未认证或令牌无效：access_token 缺失 / 过期 / 被篡改。内部通道令牌错误也复用此码 */
    UNAUTHORIZED(40100, "未认证或令牌无效", 401),

    /** API Key 无效或已撤销（SDK 接入场景） */
    API_KEY_INVALID(40101, "API Key 无效或已撤销", 401),

    // ===== 403xx 权限 =====

    /** 无权限：已认证但权限不足 */
    FORBIDDEN(40300, "无权限", 403),

    // ===== 404xx 资源不存在 =====

    /**
     * 资源不存在。
     * 对外查会话 / 消息 / 链路时，若资源不属于当前用户，同样返回此码而非 40300 ——
     * 否则「ID 存在但不属于你」会泄露资源存在性，攻击者可据此枚举他人会话 id。
     */
    NOT_FOUND(40400, "资源不存在", 404),

    /** 模型配置不存在或已删除。核心 A 调 {@code GET /api/models/{id}} 时由模型管理返回 */
    MODEL_CONFIG_NOT_FOUND(40401, "模型配置不存在或已删除", 404),

    // ===== 409xx 状态冲突 =====

    /**
     * 会话已软删除，不可继续对话。
     * 典型：用户删了会话后又发消息。trace 反查命中 {@code ABORTED}（用户中途点了停止）
     * 也复用此码——语义一致，都是「这条链路不能再往下走」。
     */
    CONVERSATION_DELETED(40900, "会话已软删除，不可继续对话", 409),

    /**
     * 重复提交：相同 traceId 已有链路记录。
     * 典型：断网后重试时复用了同一 traceId，命中 {@code agent_trace} 主键（PG 23505）。
     * trace_id 是主键，天然就是幂等键，故不再单独设计 {@code client_request_id}。
     */
    DUPLICATE_SUBMIT(40901, "重复提交：相同 traceId 已有链路记录", 409),

    /** Agent 草稿版本冲突：请求 revision 与数据库当前值不一致，拒绝覆盖草稿 */
    AGENT_DRAFT_CONFLICT(40902, "Agent 草稿版本冲突", 409),

    /** Agent 尚未发布，不能正式运行：请求正式配置但 {@code published_version_id} 为空 */
    AGENT_NOT_PUBLISHED(40903, "Agent 尚未发布，不能正式运行", 409),
    AGENT_NO_PUBLISHABLE_CHANGES(40904, "当前没有可发布的更新", 409),

    // ===== 429xx 限流 =====

    /** 请求过于频繁（限流） */
    RATE_LIMITED(42900, "请求过于频繁", 429),

    // ===== 440xx 知识库 / 模型 / 插件 / 工作流（核心 A、B、C、D、F） =====

    /** 知识库不存在：KB ID 无效或已删除。RAG 登记口、检索、发布校验时使用 */
    KNOWLEDGE_BASE_NOT_FOUND(44001, "知识库不存在", 200),

    /** 文档状态非法：查询 / 解析 / 检索时状态校验不通过 */
    DOCUMENT_STATUS_ILLEGAL(44002, "文档状态非法", 200),

    /** 向量维度不一致：文档向量写入 / 入库时与索引维度不匹配 */
    VECTOR_DIM_MISMATCH(44003, "向量维度不一致", 200),

    /** 库名已存在：创建知识库时名称重复 */
    KNOWLEDGE_BASE_NAME_EXISTS(44004, "库名已存在", 200),

    /** 文档重复：同库同 {@code file_hash}，返回原 docId */
    DOCUMENT_DUPLICATED(44005, "文档重复（返回原 docId）", 200),

    /** 模型名称已存在（基础 D） */
    MODEL_NAME_EXISTS(44006, "模型名称已存在", 200),

    /** 模型状态不满足操作：对停用 / 已删除的模型执行操作（基础 D） */
    MODEL_STATUS_ILLEGAL(44007, "模型状态不满足操作", 200),

    /** 内置服务商不可用：删除内置服务商，或修改其 code / protocol（基础 D） */
    BUILTIN_PROVIDER_IMMUTABLE(44008, "内置服务商不可用", 200),

    /** 资源被引用，禁止删除（基础 D） */
    RESOURCE_IN_USE(44009, "资源被引用，禁止删除", 200),

    /** 发布被阻断：绑定中存在失效知识库。由核心 A「保存并发布」校验时抛出，RAG 不抛 */
    PUBLISH_BLOCKED_BY_KB(44010, "发布被阻断（绑定中存在失效知识库）", 200),

    /** 文件过大：超过 10MB（基础 B） */
    FILE_TOO_LARGE(44011, "文件过大", 200),

    /** 文件格式不支持：非 pdf / doc / docx / txt / jpg / png（基础 B） */
    FILE_TYPE_UNSUPPORTED(44012, "文件格式不支持", 200),

    /** OSS 上传失败：上传到阿里云 OSS 出错（基础 B） */
    OSS_UPLOAD_FAILED(44013, "OSS上传失败", 200),

    /** 文件为空：上传文件大小为 0（基础 B） */
    FILE_EMPTY(44014, "文件为空", 200),

    /** 发布被阻断：绑定的插件不可用（核心 A 抛出） */
    PUBLISH_BLOCKED_BY_PLUGIN(44015, "发布被阻断，绑定的插件不可用", 200),

    /** 发布被阻断：绑定的工作流不可用（核心 A 抛出） */
    PUBLISH_BLOCKED_BY_WORKFLOW(44016, "发布被阻断，绑定的工作流不可用", 200),

    /** 文档解析失败：解析器内部异常（PDFBox / POI 抛错）或不支持的文件类型 */
    DOCUMENT_PARSE_FAILED(44017, "文档解析失败", 200),

    /** 文档无文本层：PDF 是扫描件 / 图片型，没有可提取的文字 */
    DOCUMENT_NO_TEXT_LAYER(44018, "文档无可提取文本", 200),

    // ===== 5xxxx 服务端与下游 =====

    /** 服务内部错误 */
    INTERNAL_ERROR(50000, "服务内部错误", 500),

    /** Agent 服务（Python）不可用：连接失败 / 流式中断 / 出站 traceId 读回比对不一致 */
    UPSTREAM_ERROR(50201, "Agent 服务不可用", 502),

    /**
     * 模型账户额度不足（上游返回 402）。
     *
     * 必须与 UPSTREAM_ERROR 分开：这一条用户自己充值或换 Key 就能解决，
     * 混成 50000「服务内部错误」会把人引向「找开发看日志」这个错误方向。
     * 2026-11-20 实际发生过：账号欠费，前端只显示「服务内部错误」，
     * 用户白白等了三天才定位到原因。
     */
    MODEL_QUOTA_EXCEEDED(50202, "模型账户额度不足，请充值或更换 API Key", 402),

    /** 模型 API Key 无效或无权限（上游返回 401 / 403）：改模型配置即可解决 */
    MODEL_AUTH_FAILED(50203, "模型 API Key 无效或无权限，请检查模型配置", 401),

    /** 模型服务商限流（上游返回 429）：可重试，退避后再试 */
    MODEL_RATE_LIMITED(50204, "模型服务商限流，请稍后重试", 429),

    /** Agent 服务超时：超过 timeoutSeconds 上限 */
    AGENT_TIMEOUT(50401, "Agent 服务超时", 504),

    /** 流超长强制断流：单次响应超过 token 上限，保护下游与前端 */
    STREAM_TOO_LONG(50402, "流超长强制断流", 504),

    /**
     * API Key 加密失败：加密服务异常 / 密钥不可用。出现此码禁止降级为明文存储，必须整体失败并回滚。
     */
    API_KEY_ENCRYPT_FAILED(50001, "API Key 加密失败", 500);

    private final int code;
    private final String message;
    private final int httpStatus;

    ErrorCode(int code, String message, int httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    /** 响应时应返回的 HTTP 状态码，由 GlobalExceptionHandler 使用 */
    public int getHttpStatus() {
        return httpStatus;
    }

    /**
     * 按业务码数值反查枚举，查不到返回 null。
     * 必须有它：BusinessException 的 (int customCode, String) 构造器不带枚举对象
     * （插件模块用了 42 处），不反查的话 new BusinessException(40400, msg) 会兜底 200，
     * 而同码用枚举构造却返回 404，一个码两种状态。
     * O(n) 扫描，n 约 40 且只在异常路径调用，可接受。
     */
    public static ErrorCode fromCode(int code) {
        for (ErrorCode value : values()) {
            if (value.code == code) {
                return value;
            }
        }
        return null;
    }
}

package com.minicoze.server.common;

/**
 * 全团队统一业务错误码。
 *
 * <p><b>事实来源</b>：飞书《团队错误码约束》表格 —— 全团队唯一真源，各模块共用，
 * <b>不得私自定义</b>。新增或修改须先在该表登记。
 *
 * <p><b>HTTP 状态码口径</b>（E1，2026-10-27 拍板）：<b>只有协议层的
 * {@link #UNAUTHORIZED} 与 {@link #FORBIDDEN} 用真状态码</b>（401 / 403），与 Filter /
 * Security 层保持一致；其余<b>一律 HTTP 200 + {@code code != 0}</b>，
 * 包括本枚举里第 3 个参数写着 404 / 409 / 504 的那些。
 *
 * <p>🔴 <b>第 3 个参数 {@code httpStatus} 目前不参与响应</b>：
 * {@code GlobalExceptionHandler} 只对 40100 / 40300 做特判，其余走 200。它保留下来仅作
 * 「团队表中该码建议的协议语义」参考，<b>不要据此判断线上行为</b>。
 * 详见 {@code GlobalExceptionHandler#handleBusinessException}。
 *
 * <p><b>码段分配</b>（由团队表约定，不要越段使用）：
 * <ul>
 *   <li>{@code 400xx} —— 认证注册（基础 A 为主）</li>
 *   <li>{@code 401xx} —— 未认证 / API Key</li>
 *   <li>{@code 403xx} —— 权限</li>
 *   <li>{@code 404xx} —— 资源不存在</li>
 *   <li>{@code 409xx} —— 状态冲突</li>
 *   <li>{@code 429xx} —— 限流</li>
 *   <li>{@code 440xx} —— 知识库 / 模型 / 插件 / 工作流（核心 A、B、C、D、F）</li>
 *   <li>{@code 5xxxx} —— 服务端与下游</li>
 * </ul>
 *
 * <p>🔴 <b>40000 与 40001 极易混淆，务必分清</b>：
 * {@code 40000} = 参数校验失败（<b>通用码，任何模块都能用</b>）；
 * {@code 40001} = <b>用户名已存在</b>，仅基础 A 注册模块专用。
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
     * <p>🔴 对外查会话 / 消息 / 链路时，若资源不属于当前用户，<b>同样返回此码而非 40300</b> ——
     * 否则「ID 存在但不属于你」会泄露资源存在性，攻击者可据此枚举他人会话 id。
     */
    NOT_FOUND(40400, "资源不存在", 404),

    /** 模型配置不存在或已删除。核心 A 调 {@code GET /api/models/{id}} 时由模型管理返回 */
    MODEL_CONFIG_NOT_FOUND(40401, "模型配置不存在或已删除", 404),

    // ===== 409xx 状态冲突 =====

    /**
     * 会话已软删除，不可继续对话。
     * <p>典型：用户删了会话后又发消息。trace 反查命中 {@code ABORTED}（用户中途点了停止）
     * 也复用此码——语义一致，都是「这条链路不能再往下走」。
     */
    CONVERSATION_DELETED(40900, "会话已软删除，不可继续对话", 409),

    /**
     * 重复提交：相同 traceId 已有链路记录。
     * <p>典型：断网后重试时复用了同一 traceId，命中 {@code agent_trace} 主键（PG 23505）。
     * trace_id 是主键，天然就是幂等键，故不再单独设计 {@code client_request_id}。
     */
    DUPLICATE_SUBMIT(40901, "重复提交：相同 traceId 已有链路记录", 409),

    /** Agent 草稿版本冲突：请求 revision 与数据库当前值不一致，拒绝覆盖草稿 */
    AGENT_DRAFT_CONFLICT(40902, "Agent 草稿版本冲突", 409),

    /** Agent 尚未发布，不能正式运行：请求正式配置但 {@code published_version_id} 为空 */
    AGENT_NOT_PUBLISHED(40903, "Agent 尚未发布，不能正式运行", 409),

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

    // ===== 5xxxx 服务端与下游 =====

    /** 服务内部错误 */
    INTERNAL_ERROR(50000, "服务内部错误", 500),

    /** Agent 服务（Python）不可用：连接失败 / 流式中断 / 出站 traceId 读回比对不一致 */
    UPSTREAM_ERROR(50201, "Agent 服务不可用", 502),

    /** Agent 服务超时：超过 timeoutSeconds 上限 */
    AGENT_TIMEOUT(50401, "Agent 服务超时", 504),

    /** 流超长强制断流：单次响应超过 token 上限，保护下游与前端 */
    STREAM_TOO_LONG(50402, "流超长强制断流", 504),

    /**
     * API Key 加密失败：加密服务异常 / 密钥不可用（基础 D）。
     * <p>🔴 出现此码时**禁止降级为明文存储**，必须整体失败并回滚事务。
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

    /**
     * 应返回的 HTTP 状态码。
     *
     * <p>🔴 <b>当前不参与响应</b>：只有 40100 / 40300 会被
     * {@code GlobalExceptionHandler} 特判成真状态码，其余一律 HTTP 200。
     * 本方法保留作「团队表中该码建议的协议语义」参考，<b>不要据此判断线上行为</b>。
     */
    public int getHttpStatus() {
        return httpStatus;
    }
}
package com.minicoze.server.conversation.service;

/**
 * 把本轮上传的文档解析成文字，按 token 预算注入对话上下文。
 *
 * 与 {@link AttachmentVisionService} 的分工：图片走视觉模型转描述（外部调用、要钱），
 * 文档走本地解析（PDFBox / POI、免费但吃上下文）。两条链路的失败语义一致 ——
 * 都是增强能力，任何一份失败都不能中断整轮对话。
 *
 * 三条硬约束（实现里逐条落实）：
 * - 必须在**非事务**阶段调用：解析 50 页 PDF 约 1~2 秒，放进持会话行锁的
 *   prepare 事务会长时间占锁。
 * - 正文只进上下文，不改库里那条用户消息：用户在历史里看到的是自己写的原文。
 * - 解析结果落库缓存（message_attachment.doc_text）：否则每轮重解析，
 *   首字延迟直接翻倍。
 */
public interface AttachmentDocumentService {

    /** 单轮最多处理的文档数，与 ChatRequestDTO 的 @Size(max=3) 对齐 */
    int MAX_DOCS = 3;

    /**
     * 单轮注入预算（估算 token）。
     *
     * 为什么是 6000：上下文压缩阈值是 12000（minicoze.context.compression.threshold-tokens），
     * 留一半给系统提示、历史消息与本轮输出。再高就会把请求顶过压缩阈值。
     */
    int INJECT_TOKEN_BUDGET = 6000;

    /**
     * 历史消息超过这个量就不注入文档。
     *
     * 关键机制：上下文压缩只判定 DB 里的 {@code message.content}，而文档正文
     * 不进 {@code message.content} —— 文档是「叠加」在历史之上的，压缩看不见它。
     * 历史已占 6000 token 时再叠 6000 文档，请求量会远超模型窗口，
     * 表现为上游 400 或莫名其妙的截断。
     */
    int HISTORY_GUARD_TOKENS = 6000;

    /**
     * 描述本轮附件中的文档。
     *
     * @param userMessageId 本轮用户消息 id（附件按 message_id 反查）
     * @param userId        附件归属校验用（复用基础 B 的可见性规则）
     * @param traceId       链路 id，仅用于日志关联
     * @param budgetTokens  本轮可用预算；≤0 表示不注入（如历史已过长），
     *                      此时会返回一句可见提示而不是空串 —— 静默忽略附件更糟
     * @return 可直接追加到用户文本后的文档块；无文档/全部失败时返回提示或空串
     */
    String describeDocuments(Long userMessageId, Long userId, String traceId, int budgetTokens);
}
package com.minicoze.server.conversation.service;

/**
 * 图片内容理解：把一张图片转成文字描述。
 *
 * 为什么需要它：主对话链路只认文本（{@code AgentMessage.content} 是字符串），
 * 而视觉模型能读懂图片。本服务是两者之间的桥 —— 图片进来，文字描述出去，
 * 之后走的就是普通文本链路，对话核心一行不用改。
 *
 * 设计取舍：
 * - 失败一律返回 null，绝不抛。视觉理解是增强能力，不能因为它把整轮对话挂掉。
 *   与 {@code ContextCompressionService} 同一口径。
 * - 只描述内容，不做问答。用户的具体问题由主模型在这段描述上继续推理，
 *   把两者混在一起会让「同一张图 + 不同问法」无法复用。
 */
public interface VisionService {

    /**
     * 描述图片内容。
     *
     * @param ctx        视觉模型凭据，由调用方按 Agent 版本解析后传入。
     *                   null 或字段不全时直接返回 null，不发起调用
     * @param imageBytes 图片原始字节
     * @param mimeType   如 image/png、image/jpeg
     * @param traceId    仅用于日志，便于把一次视觉调用与整轮链路对上
     * @return 中文描述；凭据不可用、调用失败、超时一律返回 null
     */
    String describe(VisionContext ctx, byte[] imageBytes, String mimeType, String traceId);

    /**
     * 带着具体问题看图。
     *
     * 与四参数版本的区别：通用描述是「这张图里有什么」，按提问看图是
     * 「从这张图里找 X」。后者对视觉模型的引导强得多 —— 实测同一张报表，
     * 通用描述会略过小号数字，直接问「第一行第三列是多少」能准确读出来。
     *
     * @param question 用户的具体问题；null 或空白时回落到通用描述口径
     * @return 针对问题的答案；失败一律 null（与四参数版同口径）
     */
    String describe(VisionContext ctx, byte[] imageBytes, String mimeType,
                    String traceId, String question);

    /**
     * 该凭据是否可用于调用。
     *
     * 调用方据此跳过图片处理而不用真的去调一次 —— 例如 Agent 没绑视觉模型时，
     * 传 null 进来即可，不需要先判空再调。
     */
    boolean available(VisionContext ctx);
}

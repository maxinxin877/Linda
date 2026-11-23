package com.minicoze.server.conversation.service;

/**
 * 把本轮用户上传的图片转成文字描述，供主模型理解。
 *
 * 为什么需要这一层：主模型（deepseek 等）多数不直接吃图片，而 Agent 可以
 * 单独绑一个视觉模型。这一层负责「用哪个视觉模型看图 → 得到描述 →
 * 把描述拼进本轮用户文本」，主链路拿到的仍是纯文本，Python 侧无需感知图片。
 *
 * 三条硬约束（实现里逐条落实）：
 * - 必须在**非事务**阶段调用：视觉是外部 HTTP，几百毫秒到数秒。
 *   放进持会话行锁的 prepare 事务会长时间占锁。
 * - 失败一律降级：取不到凭据、读不到文件、上游报错，都只让「图片理解」失效，
 *   不能中断整轮对话。
 * - 描述只进上下文，不改库里那条用户消息：用户在历史里看到的应是自己写的原文。
 */
public interface AttachmentVisionService {

    /**
     * 描述本轮附件中的图片（通用描述口径）。
     *
     * @param userMessageId  本轮用户消息 id（附件按 message_id 反查）
     * @param visionConfigId Agent 绑定的视觉模型配置 id；null 表示未配置，直接跳过
     * @param userId         附件归属校验用（复用基础 B 的可见性规则）
     * @param traceId        链路 id，仅用于日志关联
     * @return 可直接追加到用户文本后的描述块；无图片/未配置/全部失败时返回空串
     */
    String describeImages(Long userMessageId, Long visionConfigId, Long userId, String traceId);

    /**
     * 带着具体问题看图（工具化入口）。
     *
     * 与四参数版并存而不是替换：通用描述用于「直接把图片结论塞进上下文」，
     * 带问题的版本用于模型按需调用 —— 两者对提示词的要求不同。
     *
     * @param question   用户/模型给出的具体问题；null 时回落到通用描述
     * @param imageIndex 第几张图，从 1 开始；null 表示全部
     * @return 针对问题的答案；无图片/未配置/失败返回空串
     */
    String describeImages(Long userMessageId, Long visionConfigId, Long userId, String traceId,
                          String question, Integer imageIndex);

    /**
     * 本消息里的图片数量。
     *
     * 调用方据此决定要不要给模型暴露视觉工具：没有图片时暴露只会
     * 污染提示词、增加误调概率。
     */
    int countImages(Long userMessageId);
}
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
     * 描述本轮附件中的图片。
     *
     * @param userMessageId  本轮用户消息 id（附件按 message_id 反查）
     * @param visionConfigId Agent 绑定的视觉模型配置 id；null 表示未配置，直接跳过
     * @param userId         附件归属校验用（复用基础 B 的可见性规则）
     * @param traceId        链路 id，仅用于日志关联
     * @return 可直接追加到用户文本后的描述块；无图片/未配置/全部失败时返回空串
     */
    String describeImages(Long userMessageId, Long visionConfigId, Long userId, String traceId);
}
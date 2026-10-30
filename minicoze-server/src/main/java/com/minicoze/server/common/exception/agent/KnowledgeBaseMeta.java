package com.minicoze.server.common.exception.agent;

/**
 * 知识库元数据（核心 B 生产，核心 E 消费）。
 *
 * 知识库没有 code 字段，所以不能做成「一库一工具」——只能是一个
 * knowledge_search 工具，把有哪些库列进工具描述里。这是字段决定的，
 * 不是设计取舍。
 *
 * @param id          知识库 id，核心 E 通过 extra.kbIds 下发给 Python
 * @param name        如「规章制度库」
 * @param description 如「员工手册、考勤、请假制度」。为空时模型只能靠
 *                    name 猜内容范围，检索准确率会下降
 */
public record KnowledgeBaseMeta(
        Long id,
        String name,
        String description) {
}
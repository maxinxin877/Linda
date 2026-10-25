package com.minicoze.server.conversation.service;

import java.util.List;

import com.minicoze.server.common.model.agent.WorkflowMeta;

/**
 * 工作流元数据端口（数据来源：核心 C）。定义在本模块的理由见 {@link PluginToolPort}：
 * 我们只声明「需要可用工作流的 id / code / name / description」，由适配器满足。
 *
 * 🔴 接入方式：核心 C 代码到位后，在 {@code conversation/service/adapter/} 加适配器 Bean，
 * 把 {@code WorkflowService} 的查询结果映射成 {@link WorkflowMeta}。
 *
 * ⚠️ 已知缺口（需与核心 C 确认）：入参 schema 无权威来源——{@code workflow} 表只有
 * {@code definition}（画布 JSON），没有 {@code input_schema}。一期只能给模型空 schema
 * {@code {"type":"object","properties":{}}}，模型不知道该怎么传参。要么核心 C 补字段，
 * 要么从 {@code definition} 的 start 节点解析——两条都需先对齐，不要单方面实现。
 */
public interface WorkflowPort {

    /**
     * 批量取「可用」工作流元数据。
     *
     * 「可用」口径：只返回启用且未软删的，{@code draft} / {@code disabled} 一律不下发
     * ——模型不该看到跑不起来的工作流。
     *
     * @param workflowIds 待查 workflow.id。🔴 null 或空必须返回空列表，不能退化成查全量
     * @return 查不到时返回空列表，不返回 null
     */
    List<WorkflowMeta> listAvailable(List<Long> workflowIds);
}
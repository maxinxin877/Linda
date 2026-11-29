package com.minicoze.server.common.model.agent;

import java.util.Map;

/**
 * 工作流元数据（核心 C 生产，核心 E 消费）。
 *
 * 放 common 而不是直接 import 核心 C 的 vo：直接引 vo 会让核心 E 与
 * 核心 C 的实现细节耦合，对方改 VO 字段本模块就编译失败。
 *
 * @param id           workflow.id。它同时是 AgentTool.refId 的来源——
 *                     核心 C 的 run 接口按 id 查，工具名后缀只是 code
 * @param code         workflow.code，拼工具名 __workflow__{code}
 * @param name         展示用名称
 * @param description  给模型判断「何时该调用」。DDL 允许 NULL，空时由
 *                     消费方兜底成 name
 * @param parameters   入参 JSON Schema。一期 workflow 表无 inputSchema
 *                     字段，解析不出来时给空 schema
 */
public record WorkflowMeta(
        Long id,
        String code,
        String name,
        String description,
        Map<String, Object> parameters,
        Integer versionNo) {

    public WorkflowMeta(Long id, String code, String name, String description,
                         Map<String, Object> parameters) {
        this(id, code, name, description, parameters, null);
    }
}

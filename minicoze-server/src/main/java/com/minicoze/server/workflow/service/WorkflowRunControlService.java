package com.minicoze.server.workflow.service;

import java.util.Map;

/**
 * 工作流运行的中止操作。
 *
 * 单独一个接口而不是塞进 WorkflowRunQueryService：查询侧是只读的，
 * 混进写操作后，「只读看板能不能给只读账号用」这类问题会立刻变复杂。
 */
public interface WorkflowRunControlService {

    /**
     * 请求中止一次正在运行的工作流。
     *
     * 语义是「登记中止请求」而非「立即终止」：引擎在节点之间（循环体在轮与轮之间）
     * 检查到登记后会中断，随即由执行侧把运行记成 failed。
     * 因此本方法返回成功时运行可能还在跑，前端应继续轮询详情直到 status 不再是 running。
     *
     * @param currentUserId 当前登录用户，用于归属校验
     * @param runId         运行 ID（雪花，字符串形态避免 JS 精度丢失）
     * @return runId / status / message 三个字段，status 固定为 cancelling
     */
    Map<String, Object> cancelRun(Long currentUserId, String runId);
}

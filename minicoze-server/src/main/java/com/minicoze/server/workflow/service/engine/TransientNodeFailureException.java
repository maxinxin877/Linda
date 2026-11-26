package com.minicoze.server.workflow.service.engine;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * 「可能重试会成功」的节点失败：网络抖动、超时、上游服务临时不可用。
 *
 * 为什么要单独一个类型，而不是按错误码猜：
 * 同一个参数错误码（PARAM_INVALID）既可能是「没配模型 ID」这种永远不可能成功的错误，
 * 也可能是「请求超时」。按码重试会把必然失败的重试满，白白多烧两轮模型调用；
 * 按文案匹配中文更是脆。由抛异常的那个执行器自己声明「这是瞬时故障」最准确。
 *
 * 谁该抛：只有真正走到外部调用、且失败原因是传输层/超时的执行器
 * （HTTP 节点、LLM 节点调 Python、插件节点调 Python）。
 * 配置缺失、参数非法、业务校验失败一律继续用 BusinessException。
 */
public class TransientNodeFailureException extends BusinessException {

    public TransientNodeFailureException(String message) {
        super(ErrorCode.INTERNAL_ERROR, message);
    }

    public TransientNodeFailureException(ErrorCode code, String message) {
        super(code, message);
    }
}

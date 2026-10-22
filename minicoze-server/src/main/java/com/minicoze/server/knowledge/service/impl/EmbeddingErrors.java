package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;

/**
 * 委托端错误码 → 团队码翻译（frozen-decisions C7 / §4）。
 *
 * <p>委托端仍可能按 review/13 旧码返回（44006/44007/44008/44009/50401），
 * RAG 边界一律翻译，绝不把旧码透给前端或写入 failed_reason。
 */
final class EmbeddingErrors {

    private EmbeddingErrors() {
    }

    static BusinessException byCode(int code, String fallback) {
        return switch (code) {
            case 44003 -> new BusinessException(ErrorCode.VECTOR_DIM_MISMATCH,
                    "Embedding 返回维度与知识库冻结维度不一致");
            case 44006, 40401 -> new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND,
                    "Embedding 模型配置不存在或已删除");
            case 44007 -> new BusinessException(ErrorCode.MODEL_STATUS_ILLEGAL,
                    "Embedding 模型配置已停用");
            case 44008 -> new BusinessException(ErrorCode.PARAM_INVALID,
                    "引用的模型不是 Embedding 类型");
            case 50401, 40101 -> new BusinessException(ErrorCode.API_KEY_INVALID,
                    "Embedding 服务鉴权失败，请联系管理员更新模型 Key");
            case 44009, 50201 -> new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "Embedding 调用失败（上游超时/限流/5xx，已重试）");
            default -> new BusinessException(ErrorCode.UPSTREAM_ERROR, fallback);
        };
    }

    /** 无响应体业务码时按 HTTP 状态兜底 */
    static BusinessException byHttpStatus(int status) {
        if (status == 401) {
            return byCode(50401, "Embedding 服务鉴权失败");
        }
        if (status == 404) {
            return byCode(44006, "Embedding 模型配置不存在");
        }
        return byCode(44009, "Embedding 委托服务不可用（HTTP " + status + "）");
    }

    /**
     * 模型<b>列表</b>接口的状态码兜底，与 {@link #byHttpStatus} 分开。
     *
     * <p>列表接口的 404 只可能是「模型管理接口不存在」（基础D 未落地、base-url 配错），
     * 不可能是「某个模型配置不存在」——后者要等列表正常返回、逐条比对才有结论。
     * 401 同理：RAG 零接触 Key，报成「API Key 无效」会把排查方向带偏。
     */
    static BusinessException byListHttpStatus(int status) {
        if (status == 404) {
            return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "模型管理接口不可用（HTTP 404）：基础D 的模型列表接口尚未提供，或 base-url 配错");
        }
        if (status == 401 || status == 403) {
            return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "模型管理服务鉴权失败（HTTP " + status + "）");
        }
        return byHttpStatus(status);
    }
}
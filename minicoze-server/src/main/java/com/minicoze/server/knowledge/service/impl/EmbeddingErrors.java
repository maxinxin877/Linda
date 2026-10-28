package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;

/**
 * 模型管理（基础 D）<b>列表接口</b>的错误码 → 团队码翻译（review/15 §4 对齐口径）。
 *
 * <p>模型管理侧可能返回的码：
 * {@code 0} 成功、{@code 40000} 参数非法、{@code 40401} 模型配置不存在、
 * {@code 40400} 服务商不存在或已停用、{@code 44007} 模型已停用、{@code 50201} 上游失败。
 * RAG 边界一律翻译，绝不把对方的码透给前端或写入 failed_reason。
 *
 * <p>🔴 <b>向量化已不走本类</b>：RAG 改成直连模型服务商后，直连路径的失败翻译在
 * {@link EmbeddingHttpFailure}（按 HTTP 状态判定），本类只服务列表接口。
 *
 * <p>🔴 旧口径（review/13 阶段 0 的 44006=不存在 / 44008=非 embedding）已<b>删除</b>：
 * 这两个码在团队错误码表里归属基础 D（44006=模型名重复、44008=内置服务商不可改），
 * 语义与 RAG 侧完全不同，同码不同义是最难排查的一类坑。模型管理侧已改用 40401/40000。
 */
final class EmbeddingErrors {

    private EmbeddingErrors() {
    }

    static BusinessException byCode(int code, String fallback) {
        BusinessException known = byKnownCode(code);
        return known != null ? known : new BusinessException(ErrorCode.UPSTREAM_ERROR, fallback);
    }

    /**
     * 已识别的委托端业务码；不认识时返回 null，交由调用方按 HTTP 状态兜底。
     *
     * <p>为什么要区分「不认识」：上游 5xx 常带一个自造业务码（如 50000），
     * 若一律按未知码兜底成不可重试，上游故障就不会再触发退避重试。
     */
    static BusinessException byKnownCode(int code) {
        return switch (code) {
            case 40000 -> new BusinessException(ErrorCode.PARAM_INVALID,
                    "Embedding 请求参数非法，或引用的模型不是 Embedding 类型");
            case 40400 -> new BusinessException(ErrorCode.PARAM_INVALID,
                    "Embedding 模型服务商不存在或已停用");
            case 40401 -> new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND,
                    "Embedding 模型配置不存在或已删除");
            case 44003 -> new BusinessException(ErrorCode.VECTOR_DIM_MISMATCH,
                    "Embedding 返回维度与知识库冻结维度不一致");
            case 44007 -> new BusinessException(ErrorCode.MODEL_STATUS_ILLEGAL,
                    "Embedding 模型配置已停用");
            // 40101 是「Key/令牌失效」语义，RAG 零接触凭据 —— 报成「请更新 Key」会把排查
            // 方向带偏（Key 由基础 D 管），统一归到「内部令牌不匹配」。
            case 40101 -> new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "Embedding 服务鉴权未通过（内部令牌不匹配）");
            // 50201/50401 是上游临时故障：可重试。
            case 50201, 50401 -> new RetryableUpstreamException(
                    "Embedding 调用失败（上游超时/限流/5xx，已重试）");
            default -> null;
        };
    }

    /**
     * 列表接口的业务码翻译：一律不可重试。
     *
     * <p>列表只用于建库校验归类，不参与向量的重试链路；
     * 把它标成「可重试」会让上层误以为换个时间再试就能拿到模型列表。
     */
    static BusinessException byListCode(int code, String fallback) {
        BusinessException ex = byCode(code, fallback);
        if (ex instanceof RetryableUpstreamException) {
            return new BusinessException(ErrorCode.UPSTREAM_ERROR, ex.getMessage());
        }
        return ex;
    }

    /**
     * 模型<b>列表</b>接口的状态码兜底。
     *
     * <p>列表接口的 404 只可能是「模型管理接口不存在」（基础D 未落地、base-url 配错），
     * 不可能是「某个模型配置不存在」——后者要等列表正常返回、逐条比对才有结论。
     * 401 同理：报成「API Key 无效」会把排查方向带偏。
     *
     * <p>列表一律返回普通 BusinessException：列表失败只用于建库校验归类，
     * 不参与向量的重试语义，标成「可重试」反而会让上层误以为重试有意义。
     */
    static BusinessException byListHttpStatus(int status) {
        if (status == 404) {
            return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "模型管理接口不可用（HTTP 404）：基础D 的模型列表接口尚未提供，或 base-url 配错");
        }
        if (status == 401 || status == 403) {
            return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                    "模型管理服务鉴权未通过（内部令牌不匹配，HTTP " + status + "）");
        }
        return new BusinessException(ErrorCode.UPSTREAM_ERROR,
                "模型管理服务不可用（HTTP " + status + "）");
    }
}

package com.minicoze.server.modelmanagement.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 模型调用凭据（只经 Service 返回，无 HTTP 出口）。
 *
 * <p>🔴 <b>本 VO 含明文 API Key</b>，与其他出参的「Key 不出参」原则相反，属于**受控例外**：
 * <ul>
 *   <li>只由 {@code ModelGatewayService#credentials(Long)} 产出，调用方是同进程模块
 *       （核心 B / 核心 E）<b>注入</b>拿到，不经过任何 HTTP 接口；</li>
 *   <li>调用方拿到后直连上游，<b>不得</b>落库、打日志、回传前端或写入任何可观测存储；</li>
 *   <li>服务端不记录该字段（日志只打 modelConfigId）。</li>
 * </ul>
 *
 * <p><b>对话地址由调用方拼接</b>：{@code {baseUrl} + "/chat/completions"}（OpenAI 兼容协议固定规则）。
 * 出参刻意不返回拼好的完整 URL——基础 D 只存 API 根地址，同一根下还有 {@code /embeddings}。
 */
public record ModelCredentialsVO(

        @Schema(description = "模型配置 ID（字符串）", example = "1900000000000002001")
        String modelConfigId,

        @Schema(description = "实际调用模型标识，直接用作上游请求体的 model 字段", example = "deepseek-chat")
        String modelName,

        @Schema(description = "模型类型：chat / embedding / vision / video / rerank，供调用方防绕过校验；"
                + "历史数据可能为 null，按「未知」处理", example = "chat")
        String modelType,

        @Schema(description = "接入协议：openai = 拼 /chat/completions + Authorization: Bearer；"
                + "anthropic = 拼 /messages + x-api-key + anthropic-version。"
                + "为 null 时按 openai 兼容处理（历史数据）", example = "openai")
        String protocol,

        @Schema(description = "上游 API 根地址（模型覆盖值，为空时已回退为服务商默认地址）；"
                + "对话请拼 /chat/completions", example = "https://api.deepseek.com/v1")
        String baseUrl,

        @Schema(description = "明文 API Key，调用方用作 Authorization: Bearer", example = "sk-xxxxxxxx")
        String apiKey) {
}

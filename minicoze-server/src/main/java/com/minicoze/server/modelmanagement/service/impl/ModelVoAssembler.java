package com.minicoze.server.modelmanagement.service.impl;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;
import com.minicoze.server.modelmanagement.vo.ModelProviderVO;

/**
 * Entity → VO 的唯一出口。
 *
 * <p>🔴 <b>这里是"Key 不出参"的最后一道闸</b>：所有接口出参都必须经过本类，
 * 任何人想加密钥字段都得先改这个文件，review 时一眼能看见。
 *
 * <p>时间统一转 {@code +08:00}：DB 存的是不带时区的 {@code TIMESTAMP}（按 Asia/Shanghai 理解），
 * VO 出参按接口文档要求带偏移。中国无夏令时，固定 {@code +08:00} 安全。
 */
final class ModelVoAssembler {

    private static final ZoneOffset CN = ZoneOffset.ofHours(8);

    /** 内置服务商的常用模型名建议（仅前端提示，不参与校验；自定义服务商返回空列表） */
    private static final Map<String, List<String>> SUGGESTED_MODELS = Map.of(
            "deepseek", List.of("deepseek-chat"),
            // 飞书原文写 "kimi k3"（含空格，不是合法模型标识）→ 取 DB 文档 model_name 举例中的 moonshot-v1-8k
            "kimi", List.of("moonshot-v1-8k"),
            "qwen", List.of("qwen-plus", "text-embedding-v4"),
            // embedding 建议统一 text-embedding-v4（接口文档原写 BAAI/bge-m3，已按 Q5 更正）
            "siliconflow", List.of("text-embedding-v4"),
            // 火山方舟的模型标识形如「模型名-版本日期」，随接入点/版本变化，这里只给示例，
            // 实际以控制台「在线推理」页显示的 Model ID 为准
            "volcengine", List.of(
                    "doubao-seed-1-6-250615",
                    "doubao-seedance-1-0-pro-250528",
                    "doubao-embedding-large-text-250515"));

    private ModelVoAssembler() {
    }

    static ModelProviderVO provider(ModelProviderEntity e) {
        return new ModelProviderVO(
                String.valueOf(e.getId()),
                e.getCode(),
                e.getName(),
                e.getProtocol(),
                e.getBaseUrl(),
                e.getIcon(),
                e.getDescription(),
                e.builtin(),
                e.getStatus(),
                SUGGESTED_MODELS.getOrDefault(e.getCode(), List.of()),
                ts(e.getCreatedAt()));
    }

    static ModelConfigVO config(ModelConfigEntity e, String providerName) {
        return new ModelConfigVO(
                String.valueOf(e.getId()),
                e.getProviderCode(),
                providerName,
                e.getName(),
                e.getModelName(),
                e.getModelType(),
                e.getEmbeddingDim(),
                e.getEmbeddingDims(),
                e.getBaseUrl(),
                e.getApiKeyPrefix(),   // ← 唯一的密钥相关字段
                e.getStatus(),
                e.getRemark(),
                ts(e.getCreatedAt()),
                ts(e.getUpdatedAt()));
    }

    static OffsetDateTime ts(LocalDateTime value) {
        return value == null ? null : OffsetDateTime.of(value, CN);
    }
}

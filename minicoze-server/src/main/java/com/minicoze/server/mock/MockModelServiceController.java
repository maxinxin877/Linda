package com.minicoze.server.mock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.model.BusinessException;

/**
 * 模型管理（基础 D）的本地联调 mock。
 *
 * <p>契约严格照 review/13 §3.2：
 * <pre>
 * GET  /mock-model-service/model-configs[?type=embedding]
 *   → { code:0, message:"ok", data:{ list:[ {id,name,modelName,providerCode,embeddingDim,status,modelType} ] } }
 * POST /mock-model-service/embeddings/embed  { modelConfigId, inputs }
 *   → { code:0, message:"ok", data:{ modelConfigId, modelName, dim, vectors:[[...]] } }
 * </pre>
 *
 * <p>🔴 <b>路径前缀刻意用 {@code /mock-model-service}</b>：{@code /model-configs} 与
 * {@code /embeddings/embed} 是基础 D 的正式路径，mock 不该占位——否则基础 D 上线时
 * mock 会把它顶掉。联调时把 {@code minicoze.model.base-url} 指到
 * {@code http://localhost:8080/api/mock-model-service} 即可（RAG 客户端会在 base-url 后
 * 拼 {@code /model-configs}、{@code /embeddings/embed}）。
 *
 * <p>🔴 <b>出参不含任何 Key 字段</b>：RAG 侧零接触凭据是硬约束。
 *
 * <p>开关默认关（{@code minicoze.mock.model-service.enabled=false}），
 * 基础 D 落地后整个 {@code com.minicoze.server.mock} 包删除。
 */
@RestController
@RequestMapping("/mock-model-service")
@ConditionalOnProperty(name = "minicoze.mock.model-service.enabled", havingValue = "true")
public class MockModelServiceController {

    /**
     * 单次 embed 的最大条数。
     *
     * <p>mock 是本地联调设施，但也不该被一个超大 {@code inputs} 数组拖垮（向量是 CPU 计算，
     * 条数无上限就等于给了个无上限的 CPU 占用口子）。超限直接 40000，让调用方分批。
     */
    static final int MAX_BATCH_SIZE = 256;

    /** 列表：GET /mock-model-service/model-configs[?type=embedding] */
    @GetMapping("/model-configs")
    public Result<Map<String, Object>> listModels(@RequestParam(required = false) String type) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (MockModelCatalog.MockModel model : MockModelCatalog.list(type)) {
            list.add(toView(model));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", list);
        return Result.success(data);
    }

    /**
     * 委托 embedding：POST /mock-model-service/embeddings/embed
     *
     * <p>入参 {@code modelConfigId} 允许字符串或数字（雪花 ID 超 JS 精度，接口层一律字符串，
     * 但本地 curl 手敲数字也常见）。
     */
    @PostMapping("/embeddings/embed")
    public Result<Map<String, Object>> embed(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> request = body == null ? Map.of() : body;
        String modelConfigId = readModelConfigId(request.get("modelConfigId"));
        List<String> inputs = readInputs(request.get("inputs"));

        MockModelCatalog.MockModel model = MockModelCatalog.find(modelConfigId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND,
                        "模型配置不存在或已删除：" + modelConfigId));
        if (!"active".equalsIgnoreCase(model.status())) {
            throw new BusinessException(ErrorCode.MODEL_STATUS_ILLEGAL,
                    "模型配置已停用：" + model.id());
        }
        if (!"embedding".equalsIgnoreCase(model.modelType())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "引用的模型不是 Embedding 类型：" + model.id());
        }

        List<float[]> vectors = new ArrayList<>(inputs.size());
        for (String input : inputs) {
            vectors.add(MockEmbeddingVectors.vectorOf(input, model.embeddingDim()));
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("modelConfigId", model.id());
        data.put("modelName", model.modelName());
        data.put("dim", model.embeddingDim());
        data.put("vectors", vectors);
        return Result.success(data);
    }

    /** 行视图：字段名与 review/13 §3.2 一致，<b>无任何凭据字段</b> */
    private Map<String, Object> toView(MockModelCatalog.MockModel model) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", model.id());
        view.put("name", model.name());
        view.put("modelName", model.modelName());
        view.put("providerCode", model.providerCode());
        view.put("embeddingDim", model.embeddingDim());
        view.put("status", model.status());
        view.put("modelType", model.modelType());
        return view;
    }

    /** 读取 modelConfigId：字符串或数字都行；非法（空 / 非数字）一律 40000 */
    private String readModelConfigId(Object raw) {
        if (raw == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "modelConfigId 必填");
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "modelConfigId 必填");
        }
        try {
            Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "modelConfigId 非法：" + text);
        }
        return text;
    }

    /** 读取 inputs：必填且非空 */
    private List<String> readInputs(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "inputs 必填且非空");
        }
        if (list.size() > MAX_BATCH_SIZE) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "inputs 条数超过上限 " + MAX_BATCH_SIZE + "，请分批调用（本次 " + list.size() + " 条）");
        }
        List<String> inputs = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item == null) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "inputs 含空元素");
            }
            inputs.add(String.valueOf(item));
        }
        return inputs;
    }
}

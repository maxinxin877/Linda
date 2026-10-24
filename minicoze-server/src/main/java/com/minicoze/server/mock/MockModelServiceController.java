package com.minicoze.server.mock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
 * <p>契约严格照模型管理的<b>正式接口</b>（review/15 §2、§6 方案 B）：
 * <pre>
 * GET  /mock-model-service/models?modelType=&onlyAvailable=&amp;page=&amp;pageSize=
 *   → { code:0, message:"ok", data:{ total, page, pageSize,
 *       list:[ {id,name,modelName,providerCode,embeddingDim,status,modelType} ] } }
 * POST /mock-model-service/internal/models/{modelConfigId}/embeddings  { input:[...] }
 *   → { code:0, message:"ok", data:{ dimensions, embeddings:[[...]], promptTokens } }
 * </pre>
 *
 * <p>🔴 <b>为什么 mock 要跟着正式契约走</b>：RAG 已按方案 B 切到正式接口，
 * mock 再模拟一套「RAG 兼容层」就等于两边又回到两套契约，联调期测出来的行为不作数。
 *
 * <p>错误码与模型管理侧一致：40401 模型不存在 / 40400 服务商不可用 / 44007 模型停用 /
 * 40000 参数非法或非 embedding 类型。
 *
 * <p>🔴 <b>路径前缀刻意用 {@code /mock-model-service}</b>：{@code /models} 与
 * {@code /internal/models/{id}/embeddings} 是基础 D 的正式路径，mock 不该占位——否则基础 D 上线时
 * mock 会把它顶掉。联调时把 {@code minicoze.model-service.base-url} 指到
 * {@code http://localhost:8080/api/mock-model-service} 即可（RAG 客户端会在 base-url 后
 * 拼 {@code /models}、{@code /internal/models/{id}/embeddings}）。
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
     * <p>mock 是本地联调设施，但也不该被一个超大 {@code input} 数组拖垮（向量是 CPU 计算，
     * 条数无上限就等于给了个无上限的 CPU 占用口子）。超限直接 40000，让调用方分批。
     */
    static final int MAX_BATCH_SIZE = 256;

    /** 列表分页上限，与模型管理侧一致（pageSize max 100） */
    static final int MAX_PAGE_SIZE = 100;

    /** 列表：GET /mock-model-service/models */
    @GetMapping("/models")
    public Result<Map<String, Object>> listModels(
            @RequestParam(required = false) String modelType,
            @RequestParam(required = false, defaultValue = "false") boolean onlyAvailable,
            @RequestParam(required = false, defaultValue = "1") int page,
            @RequestParam(required = false, defaultValue = "20") int pageSize) {
        List<MockModelCatalog.MockModel> filtered = MockModelCatalog.list(modelType, onlyAvailable);
        int safePage = Math.max(page, 1);
        int safePageSize = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        int from = Math.min((safePage - 1) * safePageSize, filtered.size());
        int to = Math.min(from + safePageSize, filtered.size());

        List<Map<String, Object>> list = new ArrayList<>();
        for (MockModelCatalog.MockModel model : filtered.subList(from, to)) {
            list.add(toView(model));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", filtered.size());
        data.put("page", safePage);
        data.put("pageSize", safePageSize);
        data.put("list", list);
        return Result.success(data);
    }

    /**
     * 委托 embedding：POST /mock-model-service/internal/models/{modelConfigId}/embeddings
     *
     * <p>模型 id 走 path 变量（与正式接口一致），文本走 body 的 {@code input} 数组。
     */
    @PostMapping("/internal/models/{modelConfigId}/embeddings")
    public Result<Map<String, Object>> embed(@PathVariable String modelConfigId,
                                              @RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> request = body == null ? Map.of() : body;
        List<String> inputs = readInputs(request.get("input"));

        String id = readModelConfigId(modelConfigId);
        MockModelCatalog.MockModel model = MockModelCatalog.find(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.MODEL_CONFIG_NOT_FOUND,
                        "模型配置不存在或已删除：" + id));
        // 🔴 服务商级不可用优先于模型级停用：服务商与模型同时停用时归 40400，
        // 否则调用方会拿到 44007（"改用别的模型"），而真正的原因是服务商整体不可用。
        if (!"active".equalsIgnoreCase(model.providerStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND,
                    "模型服务商不存在或已停用：" + model.providerCode());
        }
        if (!"active".equalsIgnoreCase(model.status())) {
            throw new BusinessException(ErrorCode.MODEL_STATUS_ILLEGAL,
                    "模型配置已停用：" + model.id());
        }
        if (!"embedding".equalsIgnoreCase(model.modelType())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "引用的模型不是 Embedding 类型：" + model.id());
        }

        List<float[]> embeddings = new ArrayList<>(inputs.size());
        for (String input : inputs) {
            embeddings.add(MockEmbeddingVectors.vectorOf(input, model.embeddingDim()));
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("dimensions", model.embeddingDim());
        data.put("embeddings", embeddings);
        data.put("promptTokens", 0);
        return Result.success(data);
    }

    /** 行视图：字段名与正式列表接口一致，<b>无任何凭据字段</b> */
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

    /** 读取 modelConfigId：非法（空 / 非数字）一律 40000 */
    private String readModelConfigId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "modelConfigId 必填");
        }
        String text = raw.trim();
        try {
            Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "modelConfigId 非法：" + text);
        }
        return text;
    }

    /** 读取 input：必填且非空 */
    private List<String> readInputs(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "input 必填且非空");
        }
        if (list.size() > MAX_BATCH_SIZE) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "input 条数超过上限 " + MAX_BATCH_SIZE + "，请分批调用（本次 " + list.size() + " 条）");
        }
        List<String> inputs = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item == null) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "input 含空元素");
            }
            inputs.add(String.valueOf(item));
        }
        return inputs;
    }
}

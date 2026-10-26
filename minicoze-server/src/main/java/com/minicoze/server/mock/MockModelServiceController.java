package com.minicoze.server.mock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.Result;

/**
 * 模型管理（基础 D）的本地联调 mock —— <b>只管模型元数据</b>。
 *
 * <p>契约严格照模型管理的<b>正式列表接口</b>（review/15 §2、§6 方案 B）：
 * <pre>
 * GET  /mock-model-service/models?modelType=&amp;onlyAvailable=&amp;page=&amp;pageSize=
 *   → { code:0, message:"ok", data:{ total, page, pageSize,
 *       list:[ {id,name,modelName,providerCode,embeddingDim,status,modelType} ] } }
 * </pre>
 *
 * <p>🔴 <b>不再有向量化委托接口</b>：RAG 改成直连模型服务商后，
 * 不再调用基础 D 的 {@code POST /internal/models/{id}/embeddings}。
 * 服务商那一侧由 {@link MockEmbeddingProviderController} 模拟（OpenAI 兼容报文）。
 *
 * <p>🔴 <b>路径前缀刻意用 {@code /mock-model-service}</b>：{@code /models} 是基础 D 的正式路径，
 * mock 不该占位——否则基础 D 上线时 mock 会把它顶掉。联调时把
 * {@code minicoze.model-service.base-url} 指到
 * {@code http://localhost:8080/api/mock-model-service} 即可（RAG 客户端会在 base-url 后拼 {@code /models}）。
 *
 * <p>🔴 <b>出参不含任何 Key 字段</b>：Key 只走
 * {@link MockEmbeddingCredentialProvider} 那条凭据通道，列表接口不带出来。
 *
 * <p>开关默认关（{@code minicoze.mock.model-service.enabled=false}），
 * 基础 D 落地后整个 {@code com.minicoze.server.mock} 包删除。
 */
@RestController
@RequestMapping("/mock-model-service")
@ConditionalOnProperty(name = "minicoze.mock.model-service.enabled", havingValue = "true")
public class MockModelServiceController {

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
}

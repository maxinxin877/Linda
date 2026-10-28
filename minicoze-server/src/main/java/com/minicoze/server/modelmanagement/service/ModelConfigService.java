package com.minicoze.server.modelmanagement.service;

import com.minicoze.server.modelmanagement.dto.ApiKeyResetDTO;
import com.minicoze.server.modelmanagement.dto.ModelConfigCreateDTO;
import com.minicoze.server.modelmanagement.dto.ModelConfigUpdateDTO;
import com.minicoze.server.modelmanagement.dto.ModelStatusUpdateDTO;
import com.minicoze.server.modelmanagement.vo.ApiKeyResetVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigPageVO;
import com.minicoze.server.modelmanagement.vo.ModelConfigVO;
import com.minicoze.server.modelmanagement.vo.ModelStatusVO;

/** 模型配置业务能力 */
public interface ModelConfigService {

    /** 新增；服务商不存在/停用 40400、重名 44006、加密失败 50001 */
    ModelConfigVO create(ModelConfigCreateDTO dto, Long userId);

    /**
     * 分页列表。
     *
     * <p>本方法同时服务两类调用方：
     * <ul>
     *   <li><b>前端</b>：传当前用户 id → 只返回本人创建的 + 系统内置（{@code created_by = 0}）；</li>
     *   <li><b>服务间</b>（如核心 B 拉 embedding 列表）：{@code viewerId} 传 {@code null} →
     *       <b>不按租户过滤</b>，返回平台全量。</li>
     * </ul>
     *
     * @param onlyAvailable 核心 A 选模型时必须传 true（停用模型不参与运行时）
     * @param viewerId      当前查看者；{@code null} 表示"平台视角、不过滤"
     */
    ModelConfigPageVO list(String keyword, String providerCode, String status,
                           boolean onlyAvailable, String modelType,
                           Integer page, Integer pageSize, Long viewerId);

    /** 详情；不存在、已软删或不属于当前用户 → 40401（不返回 403，避免暴露存在性） */
    ModelConfigVO detail(Long id, Long viewerId);

    /** 更新（apiKey 可选，不传则保留原 Key；providerCode / modelType / embeddingDim 只做变更检测，改则 40000） */
    ModelConfigVO update(Long id, ModelConfigUpdateDTO dto, Long userId);

    /** 软删除；被 Agent 引用 → 44009 */
    void delete(Long id, Long userId);

    /** 启用 / 停用 */
    ModelStatusVO updateStatus(Long id, ModelStatusUpdateDTO dto, Long userId);

    /** 重置 API Key（覆盖四列 + apiKeyUpdatedAt，不保留旧密文） */
    ApiKeyResetVO resetApiKey(Long id, ApiKeyResetDTO dto, Long userId);
}

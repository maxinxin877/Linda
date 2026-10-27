package com.minicoze.server.modelmanagement.service;

import com.minicoze.server.modelmanagement.dto.ModelProviderCreateDTO;
import com.minicoze.server.modelmanagement.dto.ModelProviderUpdateDTO;
import com.minicoze.server.modelmanagement.vo.ModelProviderListVO;
import com.minicoze.server.modelmanagement.vo.ModelProviderVO;

/** 服务商业务能力。Controller 只依赖本接口，不碰 Mapper / Entity。 */
public interface ModelProviderService {

    /**
     * 服务商列表（不分页）。
     *
     * @param status          精确筛选 active / disabled；为空且未要求含停用时默认 active
     * @param includeDisabled true 时返回全部状态
     * @param keyword         名称 / 编码模糊搜索
     */
    ModelProviderListVO list(String status, Boolean includeDisabled, String keyword, Long viewerId);

    /** 详情；不存在、已软删或不是本人的自定义服务商 → 40400（内置对所有人可见） */
    ModelProviderVO detail(Long id, Long viewerId);

    /** 新增自定义服务商（is_builtin 恒 false） */
    ModelProviderVO create(ModelProviderCreateDTO dto, Long userId);

    /** 更新；写权限仅创建者本人，内置服务商只读（44008） */
    ModelProviderVO update(Long id, ModelProviderUpdateDTO dto, Long userId);

    /** 软删除；内置 44008、其下有模型 44009 */
    void delete(Long id, Long userId);
}

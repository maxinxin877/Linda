package com.minicoze.server.modelmanagement.mapper;

import java.util.Collection;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.modelmanagement.entity.ModelConfigEntity;

/**
 * 模型配置持久层。
 *
 * <p>分页在 XML 里手写 {@code LIMIT/OFFSET} + 独立 {@code COUNT}：
 * 项目没有 {@code PaginationInnerInterceptor}，直接用 MP 的 {@code Page}
 * 会静默返回全表（最危险的一类 bug）；为一个模块加全局拦截器又会改动基础层行为。
 */
@Mapper
public interface ModelConfigMapper extends BaseMapper<ModelConfigEntity> {

    /**
     * 分页查询。
     *
     * @param onlyAvailable true 时只返回 status=active（核心 A 选模型必传）
     * @param limit         页大小
     * @param offset        偏移量 = (page - 1) * pageSize
     */
    List<ModelConfigEntity> selectPage(@Param("keyword") String keyword,
                                       @Param("providerCode") String providerCode,
                                       @Param("status") String status,
                                       @Param("onlyAvailable") boolean onlyAvailable,
                                       @Param("modelType") String modelType,
                                       @Param("createdBy") Long createdBy,
                                       @Param("limit") int limit,
                                       @Param("offset") long offset);

    /** 与 selectPage 共用同一段 where 条件，保证 total 与 list 口径一致 */
    long countPage(@Param("keyword") String keyword,
                   @Param("providerCode") String providerCode,
                   @Param("status") String status,
                   @Param("onlyAvailable") boolean onlyAvailable,
                   @Param("modelType") String modelType,
                   @Param("createdBy") Long createdBy);

    ModelConfigEntity selectAliveById(@Param("id") Long id);

    /** 服务商删除前置校验：其下是否还有未删除模型 */
    long countAliveByProvider(@Param("providerCode") String providerCode);

    /**
     * 重名检查：**只比未删除的行**（与 V2.9.3 的部分唯一索引同口径）。
     *
     * 软删后的名字可以复用。这里若改成包含软删记录，接口会先抛 44006，
     * 而列表页按 deleted_at IS NULL 过滤、看不到那条记录，用户无法自查。
     *
     * @param excludeId 更新时排除自身；新增传 0
     */
    long countNameConflict(@Param("createdBy") Long createdBy,
                           @Param("name") String name,
                           @Param("excludeId") Long excludeId);

    /** agent_version 快照反查：SQL 已过滤软删 + status='active'，可能多条（同用户多环境） */
    List<ModelConfigEntity> selectUsableByProviderAndModel(@Param("providerCode") String providerCode,
                                                           @Param("modelName") String modelName);

    /** 批量体检；ids 由调用方去重并限流（<=100） */
    List<ModelConfigEntity> selectAliveByIds(@Param("ids") Collection<Long> ids);
}

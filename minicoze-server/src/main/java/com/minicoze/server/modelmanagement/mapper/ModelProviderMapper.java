package com.minicoze.server.modelmanagement.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.modelmanagement.entity.ModelProviderEntity;

/**
 * 服务商持久层。
 *
 * <p>SQL 在 {@code resources/mapper/modelmanagement/ModelProviderMapper.xml}；
 * 本接口只声明方法，<b>不加 @Select / @Update 注解</b>，避免注解与 XML 两套实现并存导致
 * "改了 XML 不生效"（MyBatis 里注解与 XML 同 id 会冲突报错，不同 id 则会静默走注解）。
 */
@Mapper
public interface ModelProviderMapper extends BaseMapper<ModelProviderEntity> {

    /** 列表：内置在前、按 id 升序 */
    List<ModelProviderEntity> selectAliveList(@Param("status") String status,
                                              @Param("keyword") String keyword,
                                              @Param("createdBy") Long createdBy);

    /** 全部未删除（拼 providerName 映射用，表小、一次取完） */
    List<ModelProviderEntity> selectAllAlive();

    ModelProviderEntity selectAliveById(@Param("id") Long id);

    ModelProviderEntity selectAliveByCode(@Param("code") String code);

    /** 编码查重：**包含软删记录**（uk 不带 WHERE，软删后编码仍占用） */
    long countByCodeIncludeDeleted(@Param("code") String code);
}

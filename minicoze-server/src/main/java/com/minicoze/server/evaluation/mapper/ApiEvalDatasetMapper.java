package com.minicoze.server.evaluation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.evaluation.entity.EvalDataset;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * api_eval_dataset 持久层（纯注解，无 XML）。
 */
public interface ApiEvalDatasetMapper extends BaseMapper<EvalDataset> {

    @Update("UPDATE api_eval_dataset SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND deleted_at IS NULL")
    int softDelete(@Param("id") Long id);

    /** 改名 / 改描述；PATCH 语义由 service 保证「不传的不动」 */
    @Update("UPDATE api_eval_dataset SET name = #{name}, description = #{description}, "
            + "updated_at = CURRENT_TIMESTAMP WHERE id = #{id} AND deleted_at IS NULL")
    int updateMeta(@Param("id") Long id, @Param("name") String name,
                   @Param("description") String description);
}

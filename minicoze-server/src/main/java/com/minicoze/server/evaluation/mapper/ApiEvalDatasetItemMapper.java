package com.minicoze.server.evaluation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.evaluation.entity.EvalDatasetItem;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Insert;

import java.util.List;

/**
 * api_eval_dataset_item 持久层（纯注解，无 XML）。
 */
public interface ApiEvalDatasetItemMapper extends BaseMapper<EvalDatasetItem> {

    /**
     * 批量统计多个评测集的条目数。
     *
     * <p>列表页每行都要显示条目数。逐行 {@link #countByDataset} 是 N+1 次查询，
     * 一页 20 个集子就是 20 次往返 —— 一次 GROUP BY 就够。
     */
    @Select({"<script>",
            "SELECT dataset_id AS datasetId, COUNT(*) AS itemCount FROM api_eval_dataset_item",
            "WHERE deleted_at IS NULL AND dataset_id IN",
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "GROUP BY dataset_id",
            "</script>"})
    List<DatasetItemCount> countByDatasetIds(@Param("ids") List<Long> ids);

    /** {@link #countByDatasetIds} 的行结构 */
    class DatasetItemCount {
        private Long datasetId;
        private Long itemCount;

        public Long getDatasetId() { return datasetId; }
        public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
        public Long getItemCount() { return itemCount; }
        public void setItemCount(Long itemCount) { this.itemCount = itemCount; }
    }

    /** 批量插入条目：一次请求最多 50 条，逐条 insert 就是 50 次往返 */
    @Insert({"<script>",
            "INSERT INTO api_eval_dataset_item (id, dataset_id, input, expected_output, remark, created_at)",
            "VALUES",
            "<foreach collection='list' item='it' separator=','>",
            "(#{it.id}, #{it.datasetId}, #{it.input}, #{it.expectedOutput}, #{it.remark}, #{it.createdAt})",
            "</foreach>",
            "</script>"})
    int insertBatch(@Param("list") List<EvalDatasetItem> list);

    @Select("SELECT COUNT(*) FROM api_eval_dataset_item WHERE dataset_id = #{datasetId} AND deleted_at IS NULL")
    long countByDataset(@Param("datasetId") Long datasetId);

    /** 删评测集时连带软删条目；返回受影响行数用于前端提示「删了多少条」 */
    @Update("UPDATE api_eval_dataset_item SET deleted_at = CURRENT_TIMESTAMP "
            + "WHERE dataset_id = #{datasetId} AND deleted_at IS NULL")
    int softDeleteByDataset(@Param("datasetId") Long datasetId);

    @Update("UPDATE api_eval_dataset_item SET deleted_at = CURRENT_TIMESTAMP "
            + "WHERE id = #{id} AND dataset_id = #{datasetId} AND deleted_at IS NULL")
    int softDeleteOne(@Param("datasetId") Long datasetId, @Param("id") Long id);
}

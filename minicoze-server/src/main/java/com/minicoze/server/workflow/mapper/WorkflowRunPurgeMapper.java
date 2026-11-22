package com.minicoze.server.workflow.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 工作流运行记录的保留期清理。
 *
 * 为什么单独一个 Mapper 而不是往 WorkflowRunMapper 里加方法：那个 Mapper 是运行
 * 主链路的（创建、收尾、查询），清理是低频批量删除，混在一起容易让人误以为
 * 主链路也会批量删记录。
 *
 * 为什么只按 id 单条删、不提供「按时间条件 DELETE」：条件一旦写错就是整表清空，
 * 而运行记录删了查不回来。先选出 id 再逐条删，出错范围可控。
 */
@Mapper
public interface WorkflowRunPurgeMapper {

    /**
     * 取出到期可清的运行记录 id。
     *
     * - 按 started_at 排序，走 V2.2.2 建的部分索引（已排除 running）
     * - {@code runningCutoff} 比 {@code cutoff} 更早，只用来回收「早就卡死却一直
     *   running」的记录（进程崩在收尾之前），正常运行中的记录不会被误删
     * - limit 控制单批大小：一次删太多会长时间持锁，影响在线运行
     */
    @Select("""
            SELECT id
            FROM workflow_run
            WHERE started_at < #{cutoff}
              AND (status <> 'running' OR started_at < #{runningCutoff})
            ORDER BY started_at
            LIMIT #{limit}
            """)
    List<Long> selectExpiredRunIds(@Param("cutoff") LocalDateTime cutoff,
                                   @Param("runningCutoff") LocalDateTime runningCutoff,
                                   @Param("limit") int limit);

    /** 先删节点明细：当前没有外键约束，但先删子表能保证任何时刻都不出现悬空引用 */
    @Delete("DELETE FROM workflow_run_node WHERE run_id = #{runId}")
    int deleteRunNodes(@Param("runId") Long runId);

    @Delete("DELETE FROM workflow_run WHERE id = #{runId}")
    int deleteRun(@Param("runId") Long runId);

    /** 单条运行下有多少节点明细，删前记日志用（数据量对不上时能看出是哪一类运行） */
    @Select("SELECT COUNT(*) FROM workflow_run_node WHERE run_id = #{runId}")
    long countRunNodes(@Param("runId") Long runId);
}

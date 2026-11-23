package com.minicoze.server.workflow.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 回收「卡在 running 再也收不了尾」的运行记录。
 *
 * 为什么需要：引擎刻意不在流式期间开事务（见 AGENTS 的「三段事务」约束），
 * 所以 run_node 的 insert（running）与 update（终态）是各自提交的。
 * 进程若在两步之间退出，那行会永远停在 running；workflow_run 同理。
 * 不开事务换来了不长时间持锁，代价就必须靠这个兜底任务补。
 *
 * 为什么单独一个 Mapper：与清理任务一样，都是「按 id 修状态」的兜底路径，
 * 混进主链路的 Mapper 会让人误以为正常执行也会这么更新。
 */
@Mapper
public interface WorkflowRunReclaimMapper {

    /**
     * 取出卡住的运行 id。
     *
     * 只挑 running 且开始时间早于 cutoff 的：正常运行最多几分钟就收尾，
     * cutoff 远大于单次运行上限（默认 120s），不会误伤正在跑的任务。
     */
    @Select("""
            SELECT id
            FROM workflow_run
            WHERE status = 'running'
              AND started_at < #{cutoff}
            ORDER BY started_at
            LIMIT #{limit}
            """)
    List<Long> selectStaleRunning(@Param("cutoff") LocalDateTime cutoff,
                                  @Param("limit") int limit);

    /**
     * 把该运行下仍在 running 的节点标记为 failed。
     *
     * 先收节点再收主记录：反过来的话，用户在详情页会看到「运行已失败、节点还在跑」。
     * 条件是 status='running'，幂等重跑不会覆盖已有终态。
     */
    @Update("""
            UPDATE workflow_run_node
            SET status = 'failed',
                error_message = #{message},
                ended_at = #{now}
            WHERE run_id = #{runId}
              AND status = 'running'
            """)
    int markStaleNodes(@Param("runId") Long runId,
                       @Param("message") String message,
                       @Param("now") LocalDateTime now);

    /** 主记录收尾；条件带 status='running'，防止把已经正常结束的记录改坏 */
    @Update("""
            UPDATE workflow_run
            SET status = 'failed',
                error_message = #{message},
                ended_at = #{now}
            WHERE id = #{runId}
              AND status = 'running'
            """)
    int markStaleRun(@Param("runId") Long runId,
                     @Param("message") String message,
                     @Param("now") LocalDateTime now);
}

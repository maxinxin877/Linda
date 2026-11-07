package com.minicoze.server.conversation.service;

import com.minicoze.server.conversation.vo.WorkbenchStatsVO;

/**
 * 工作台统计查询。
 *
 * 与 {@link TraceService} 分开的理由：TraceService 承担链路写入与对外详情，
 * 统计是只读聚合，混进去会让那个类既管生命周期又管报表。
 */
public interface TraceStatsService {

    /**
     * 统计当前用户在最近 N 天内（含今天）的顶层链路运行情况。
     *
     * @param userId 当前登录用户；调用方必须传真实登录态，不能由前端指定
     * @param days   统计窗口天数，1..90，超出范围由实现夹紧
     * @return 统计结果；窗口内无数据时各计数为 0、成功率为 null
     */
    WorkbenchStatsVO stats(Long userId, int days);
}
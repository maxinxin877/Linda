package com.minicoze.server.conversation.stream;

import com.minicoze.server.conversation.service.AgentRunSummary;

/**
 * 一条流的终态写入口。
 *
 * <p>两个对话入口（浏览器 JWT 域 / 外部 API Key 域）落库目标不同——一个要写
 * conversation + message，另一个只写 agent_trace——所以执行器不能直接依赖某个
 * Service，只依赖这组「写终态」的语义。由各入口用自己的 Prepare 适配。
 *
 * <p>为什么把 success / fail / timeout / abort 收在一个接口里：三者互相降级
 * （成功写失败要降级成失败终态），分开传会出现「给了 finish 没给 fail」的
 * 半套依赖，而那种组合只会让终态悬挂。绑在一起是不可能配置错的。
 *
 * <p>方法都允许抛异常：执行器负责就地兜住并降级，调用方不需要自己 try。
 */
public interface StreamTerminalPort {

    /** 链路 id，日志与断流都用它 */
    String traceId();

    /**
     * 写成功终态。
     *
     * @return true 表示 SUCCEEDED 已落库
     */
    boolean success(String content, AgentRunSummary summary);

    /**
     * 写失败终态。
     *
     * @return true 表示 FAILED 已落库；false 表示连降级都失败，记录已悬挂
     */
    boolean fail(Integer code, String message);

    /** 写超时终态 */
    void timeout(String partialText);

    /**
     * 把 RUNNING 收敛成 ABORTED（「调用方已断开」）。
     *
     * @return true 表示本次真的收敛成功；false 表示已被别人先写过终态
     */
    boolean abort();

    /**
     * 用户主动中断后，把流线程已聚合的部分正文补写进去。
     *
     * <p>只有浏览器入口有「停止」按钮，外部 SDK 入口没有。默认空实现，
     * 避免外部入口为了满足接口写一个空方法体再被质疑「忘了实现」。
     */
    default void persistPartial(String partialText) {
    }
}

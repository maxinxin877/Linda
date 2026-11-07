package com.minicoze.server.plugin.service;

import java.util.List;

import com.minicoze.server.plugin.vo.PluginInvocationVO;

/**
 * 链路钻取：按 traceId 查插件工具调用明细。
 *
 * 只读查询，与调用主流程无关，所以单独一个接口，避免把展示用查询塞进 PluginService 的执行链路。
 * 归属校验由调用方（TraceController）先做：本模块的数据里没有 user_id 列，
 * 拿 traceId 直接查是查不出归属的。
 */
public interface PluginInvocationQueryService {

    /**
     * 按链路 id 查该链路下的全部插件调用，按开始时间升序。
     * 不存在时返回空列表，不抛异常——链路没有工具调用是正常情况。
     */
    List<PluginInvocationVO> listByTraceId(String traceId);
}
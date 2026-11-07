package com.minicoze.server.knowledge.service;

import java.util.List;

import com.minicoze.server.knowledge.vo.RetrieveTraceVO;

/**
 * 链路钻取：按 traceId 查知识库检索明细。
 *
 * 与 RetrieveTraceWriter（写）分开：写入在对话主链路上，读只在追踪页面用，
 * 合在一起会让写路径平白多出读方法的依赖。
 * 归属校验由调用方先做，retrieve_trace 只有 conversation_id，没有 user_id。
 */
public interface RetrieveTraceQueryService {

    /**
     * 按链路 id 查该链路下的全部检索记录，按时间升序。
     * 链路未触发知识库检索时返回空列表。
     */
    List<RetrieveTraceVO> listByTraceId(String traceId);
}
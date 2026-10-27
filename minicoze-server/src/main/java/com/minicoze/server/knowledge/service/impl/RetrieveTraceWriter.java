package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.knowledge.entity.RetrieveTraceEntity;
import com.minicoze.server.knowledge.mapper.RetrieveTraceMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * retrieve_trace 写入（独立事务）。
 *
 * <p>🔑 trace 是旁路证据，不是检索结果的一部分：它写失败不允许让检索失败，
 * 也不允许被检索事务的回滚一起带走。所以用 {@link Propagation#REQUIRES_NEW}
 * 单独开一个事务，由调用方兜住异常。
 */
@Component
public class RetrieveTraceWriter {

    private final RetrieveTraceMapper retrieveTraceMapper;

    public RetrieveTraceWriter(RetrieveTraceMapper retrieveTraceMapper) {
        this.retrieveTraceMapper = retrieveTraceMapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void write(RetrieveTraceEntity trace) {
        retrieveTraceMapper.insert(trace);
    }
}

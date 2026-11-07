package com.minicoze.server.knowledge.service.impl;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.constant.LocalTimeUtils;
import com.minicoze.server.knowledge.entity.RetrieveTraceEntity;
import com.minicoze.server.knowledge.mapper.RetrieveTraceMapper;
import com.minicoze.server.knowledge.service.RetrieveTraceQueryService;
import com.minicoze.server.knowledge.vo.RetrieveTraceVO;

/**
 * 链路钻取：知识库检索明细查询实现。
 *
 * kb_ids / hit_chunk_ids 存的是 JSON 数组文本。这里容错解析：
 * 解析不出来就返回空数组并打 warn，不让一条脏记录把整个链路详情请求打挂。
 * 之所以不用逗号 split：早期数据与后续格式可能不同，按 JSON 解析更稳。
 */
@Service
public class RetrieveTraceQueryServiceImpl implements RetrieveTraceQueryService {

    private static final Logger log = LoggerFactory.getLogger(RetrieveTraceQueryServiceImpl.class);

    private final RetrieveTraceMapper retrieveTraceMapper;
    private final ObjectMapper objectMapper;

    public RetrieveTraceQueryServiceImpl(RetrieveTraceMapper retrieveTraceMapper,
            ObjectMapper objectMapper) {
        this.retrieveTraceMapper = retrieveTraceMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<RetrieveTraceVO> listByTraceId(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            return List.of();
        }
        List<RetrieveTraceEntity> rows = retrieveTraceMapper.selectList(
                new LambdaQueryWrapper<RetrieveTraceEntity>()
                        .eq(RetrieveTraceEntity::getTraceId, traceId)
                        .orderByAsc(RetrieveTraceEntity::getCreatedAt)
                        .orderByAsc(RetrieveTraceEntity::getId));
        if (rows.isEmpty()) {
            return List.of();
        }
        List<RetrieveTraceVO> result = new ArrayList<>(rows.size());
        for (RetrieveTraceEntity e : rows) {
            result.add(new RetrieveTraceVO(
                    e.getId(),
                    e.getTraceId(),
                    e.getQueryText(),
                    parseIdArray(e.getKbIds(), e.getTraceId()),
                    parseIdArray(e.getHitChunkIds(), e.getTraceId()),
                    e.getTopK(),
                    e.getMinScore(),
                    e.getReturnedCount(),
                    e.getTop1Score(),
                    e.getLatencyMs(),
                    LocalTimeUtils.format(e.getCreatedAt())));
        }
        return result;
    }

    private List<String> parseIdArray(String raw, String traceId) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(raw);
            if (node == null || !node.isArray()) {
                log.warn("[knowledge] 检索记录的 id 列不是 JSON 数组，按空处理 traceId={}", traceId);
                return List.of();
            }
            List<String> ids = new ArrayList<>(node.size());
            for (JsonNode item : node) {
                ids.add(item.asText());
            }
            return ids;
        } catch (Exception ex) {
            log.warn("[knowledge] 检索记录的 id 列解析失败，按空处理 traceId={} raw={}", traceId, raw);
            return List.of();
        }
    }
}
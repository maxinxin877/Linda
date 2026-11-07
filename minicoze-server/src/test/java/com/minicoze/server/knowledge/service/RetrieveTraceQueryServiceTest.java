package com.minicoze.server.knowledge.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.knowledge.entity.RetrieveTraceEntity;
import com.minicoze.server.knowledge.mapper.RetrieveTraceMapper;
import com.minicoze.server.knowledge.service.impl.RetrieveTraceQueryServiceImpl;
import com.minicoze.server.knowledge.vo.RetrieveTraceVO;

/**
 * 链路钻取：知识库检索明细查询的行为测试。
 *
 * kb_ids / hit_chunk_ids 在库里是 JSON 数组文本（不是数组类型，也不是逗号分隔）。
 * 解析必须容错：历史数据里出现过空串与非法内容，那种情况下应该降级成空数组，
 * 而不是抛异常把整条链路详情页打死 —— 用户来查链路时，往往正是排查异常的时候。
 */
class RetrieveTraceQueryServiceTest {

    private final RetrieveTraceMapper retrieveTraceMapper = Mockito.mock(RetrieveTraceMapper.class);
    private final RetrieveTraceQueryService service =
            new RetrieveTraceQueryServiceImpl(retrieveTraceMapper, new ObjectMapper());

    @Test
    @DisplayName("JSON 数组文本解析成 id 列表，数值字段原样透出")
    void parsesJsonArrayText() {
        RetrieveTraceEntity row = row();
        row.setKbIds("[2117244751587377153]");
        row.setHitChunkIds("[2117244901177229315,2117244901114314754]");
        row.setReturnedCount(2);
        row.setTopK(5);
        row.setMinScore(0.35f);
        row.setTop1Score(0.962792f);
        row.setLatencyMs(52);
        when(retrieveTraceMapper.selectList(any())).thenReturn(List.of(row));

        List<RetrieveTraceVO> result = service.listByTraceId("77e1819df8274b179e55ca5a4014ff8d");

        assertThat(result).hasSize(1);
        RetrieveTraceVO vo = result.get(0);
        assertThat(vo.kbIds()).containsExactly("2117244751587377153");
        assertThat(vo.hitChunkIds()).containsExactly("2117244901177229315", "2117244901114314754");
        assertThat(vo.topK()).isEqualTo(5);
        assertThat(vo.returnedCount()).isEqualTo(2);
        assertThat(vo.latencyMs()).isEqualTo(52);
        assertThat(vo.queryText()).isEqualTo("定制商品 退货");
    }

    @Test
    @DisplayName("没命中时命中切片是空数组，不是 null")
    void emptyHitsBecomeEmptyList() {
        RetrieveTraceEntity row = row();
        row.setKbIds("[2117244751587377153]");
        row.setHitChunkIds("[]");
        row.setReturnedCount(0);
        row.setTop1Score(null);
        when(retrieveTraceMapper.selectList(any())).thenReturn(List.of(row));

        RetrieveTraceVO vo = service.listByTraceId("77e1819df8274b179e55ca5a4014ff8d").get(0);

        assertThat(vo.hitChunkIds()).isEmpty();
        assertThat(vo.returnedCount()).isZero();
        assertThat(vo.top1Score()).isNull();
    }

    @Test
    @DisplayName("数组文本非法时降级为空列表，不抛异常")
    void malformedArrayDegradesToEmpty() {
        RetrieveTraceEntity row = row();
        row.setKbIds("");
        row.setHitChunkIds("not-a-json");
        when(retrieveTraceMapper.selectList(any())).thenReturn(List.of(row));

        RetrieveTraceVO vo = service.listByTraceId("77e1819df8274b179e55ca5a4014ff8d").get(0);

        assertThat(vo.kbIds()).isEmpty();
        assertThat(vo.hitChunkIds()).isEmpty();
    }

    private RetrieveTraceEntity row() {
        RetrieveTraceEntity row = new RetrieveTraceEntity();
        row.setId(2118674108394594306L);
        row.setTraceId("77e1819df8274b179e55ca5a4014ff8d");
        row.setQueryText("定制商品 退货");
        row.setCreatedAt(LocalDateTime.of(2026, 11, 6, 19, 57, 25));
        return row;
    }
}
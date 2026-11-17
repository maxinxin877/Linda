package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeChunkEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.vo.PageVO;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 切片列表的服务端过滤（keyword / enabled）。
 *
 * 为什么必须服务端化：前端原来「一次拉 100 条再本地过滤」，
 * 切片超过 100 条时筛选结果就是错的（漏结果），而且分页与过滤无法共存。
 *
 * 本类断言的是**真正下发给 PG 的查询条件**（wrapper 的 SQL 片段 + 绑定参数），
 * 不是「方法被调用了」这种空断言 —— 空断言在桩上必绿，是本项目踩过的假绿套路。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("切片列表的 keyword / enabled 服务端过滤")
class ChunkFilterTest {

    private static final long DOC_ID = 7201L;
    private static final long KB_ID = 9201L;
    private static final long OWNER_ID = 1201L;

    @Mock
    private KnowledgeChunkMapper chunkMapper;
    @Mock
    private KnowledgeDocumentMapper documentMapper;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;

    private ChunkServiceImpl service() {
        return new ChunkServiceImpl(chunkMapper, documentMapper, knowledgeBaseMapper);
    }

    /**
     * MyBatis-Plus 的 lambda 条件在**渲染 SQL 时**才去解析列名，
     * 而列名缓存（TableInfo）平时是应用启动时由 MyBatis 扫实体建立的。
     * 纯单测没有 Spring 上下文，不手动初始化就会报
     * 「can not find lambda cache for this entity」—— 那不是缺陷，是环境缺失。
     */
    @BeforeAll
    static void initTableInfoCache() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                KnowledgeChunkEntity.class);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void loginOwner() {
        var auth = new UsernamePasswordAuthenticationToken(
                String.valueOf(OWNER_ID), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    /** 文档与库都归当前用户，过滤用例才能走到查询那一步 */
    private void mockVisible() {
        loginOwner();
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setId(DOC_ID);
        doc.setKbId(KB_ID);
        doc.setStatus("READY");
        when(documentMapper.selectById(DOC_ID)).thenReturn(doc);
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb);
    }

    /** 捕获真正传给 mapper 的查询条件 */
    @SuppressWarnings("unchecked")
    private LambdaQueryWrapper<KnowledgeChunkEntity> captureWrapper() {
        ArgumentCaptor<Wrapper<KnowledgeChunkEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        org.mockito.Mockito.verify(chunkMapper).selectPage(any(Page.class), captor.capture());
        return (LambdaQueryWrapper<KnowledgeChunkEntity>) captor.getValue();
    }

    private void mockPage(long total, int current, int size) {
        Page<KnowledgeChunkEntity> page = new Page<>(current, size, total);
        page.setRecords(List.of());
        doReturn(page).when(chunkMapper).selectPage(any(Page.class), any(Wrapper.class));
    }

    @Test
    @DisplayName("keyword 非空 → 查询条件里有 content LIKE 且绑定参数含关键词")
    void keywordAddsLikeCondition() {
        mockVisible();
        mockPage(1, 1, 10);

        service().listByDocument(DOC_ID, 1, 10, "唯一关键词", null);

        LambdaQueryWrapper<KnowledgeChunkEntity> wrapper = captureWrapper();
        assertThat(wrapper.getSqlSegment()).contains("content LIKE");
        assertThat(wrapper.getParamNameValuePairs().values().toString())
                .contains("唯一关键词");
    }

    @Test
    @DisplayName("enabled=false → 查询条件里有 enabled = 且绑定参数为 false")
    void enabledAddsEqCondition() {
        mockVisible();
        mockPage(1, 1, 10);

        service().listByDocument(DOC_ID, 1, 10, null, Boolean.FALSE);

        LambdaQueryWrapper<KnowledgeChunkEntity> wrapper = captureWrapper();
        assertThat(wrapper.getSqlSegment()).contains("enabled =");
        assertThat(wrapper.getParamNameValuePairs().values()).contains(Boolean.FALSE);
    }

    @Test
    @DisplayName("keyword / enabled 都为 null → 不加任何过滤条件")
    void noFilterNoCondition() {
        mockVisible();
        mockPage(0, 1, 10);

        service().listByDocument(DOC_ID, 1, 10, null, null);

        LambdaQueryWrapper<KnowledgeChunkEntity> wrapper = captureWrapper();
        assertThat(wrapper.getSqlSegment()).doesNotContain("content LIKE");
        assertThat(wrapper.getSqlSegment()).doesNotContain("enabled =");
    }

    @Test
    @DisplayName("keyword 为空白串 → 视为不过滤（不产生 LIKE 条件）")
    void blankKeywordIsNoFilter() {
        mockVisible();
        mockPage(0, 1, 10);

        service().listByDocument(DOC_ID, 1, 10, "   ", null);

        LambdaQueryWrapper<KnowledgeChunkEntity> wrapper = captureWrapper();
        assertThat(wrapper.getSqlSegment()).doesNotContain("content LIKE");
    }

    @Test
    @DisplayName("分页参数落到 Page 上，total 原样透出")
    void paginationIsApplied() {
        mockVisible();
        mockPage(37, 3, 10);

        PageVO<?> result = service().listByDocument(DOC_ID, 3, 10, null, null);

        assertThat(result.total()).isEqualTo(37);
        assertThat(result.page()).isEqualTo(3);
        assertThat(result.pageSize()).isEqualTo(10);
        ArgumentCaptor<Page<KnowledgeChunkEntity>> captor = ArgumentCaptor.forClass(Page.class);
        org.mockito.Mockito.verify(chunkMapper).selectPage(captor.capture(), any(Wrapper.class));
        assertThat(captor.getValue().getCurrent()).isEqualTo(3);
        assertThat(captor.getValue().getSize()).isEqualTo(10);
    }
}

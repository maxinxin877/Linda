package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.chunk.ChunkConfigResolver;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeChunkMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.service.ParseConfigResolver;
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
 * 文档列表的状态筛选下推。
 *
 * 为什么需要「PROCESSING」这个组：前端筛选项有「解析中」，
 * 它对应 4 个中间态（UPLOADED / PARSING / CHUNKING / EMBEDDING）。
 * 后端原先只支持单状态等值匹配，前端若把它下推就会拿到 40000；
 * 若留在前端本地过滤，又会只过滤当前页 —— 页码和总数都是错的。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("文档列表的状态筛选")
class DocumentStatusFilterTest {

    private static final long KB_ID = 9301L;
    private static final long OWNER_ID = 1301L;

    @Mock
    private KnowledgeDocumentMapper documentMapper;
    @Mock
    private KnowledgeChunkMapper chunkMapper;
    @Mock
    private ChunkVectorMapper chunkVectorMapper;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private AgentKbBindingReadMapper agentKbBindingReadMapper;
    @Mock
    private DocumentIndexJob documentIndexJob;
    @Mock
    private FileFetcher fileFetcher;

    private DocumentServiceImpl service() {
        return new DocumentServiceImpl(documentMapper, chunkMapper, chunkVectorMapper,
                knowledgeBaseMapper, agentKbBindingReadMapper, documentIndexJob, fileFetcher,
                new ChunkConfigResolver(), new ParseConfigResolver());
    }

    @BeforeAll
    static void initTableInfoCache() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                KnowledgeDocumentEntity.class);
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

    private void mockActiveKb() {
        loginOwner();
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(OWNER_ID);
        when0(kb);
    }

    private void when0(KnowledgeBaseEntity kb) {
        org.mockito.Mockito.when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb);
    }

    private void mockPage() {
        Page<KnowledgeDocumentEntity> page = new Page<>(1, 10, 0);
        page.setRecords(List.of());
        doReturn(page).when(documentMapper).selectPage(any(Page.class), any(Wrapper.class));
    }

    @SuppressWarnings("unchecked")
    private LambdaQueryWrapper<KnowledgeDocumentEntity> captureWrapper() {
        ArgumentCaptor<Wrapper<KnowledgeDocumentEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(documentMapper).selectPage(any(Page.class), captor.capture());
        return (LambdaQueryWrapper<KnowledgeDocumentEntity>) captor.getValue();
    }

    @Test
    @DisplayName("status=PROCESSING → 命中 4 个中间态（IN 条件），而不是等值匹配")
    void processingIsAGroupOfFourStates() {
        mockActiveKb();
        mockPage();

        service().list(KB_ID, 1, 10, "PROCESSING", null);

        LambdaQueryWrapper<KnowledgeDocumentEntity> wrapper = captureWrapper();
        assertThat(wrapper.getSqlSegment()).contains("status IN");
        assertThat(wrapper.getParamNameValuePairs().values())
                .contains("UPLOADED", "PARSING", "CHUNKING", "EMBEDDING");
    }

    @Test
    @DisplayName("status=READY → 单状态等值匹配")
    void readyIsSingleState() {
        mockActiveKb();
        mockPage();

        service().list(KB_ID, 1, 10, "READY", null);

        LambdaQueryWrapper<KnowledgeDocumentEntity> wrapper = captureWrapper();
        assertThat(wrapper.getSqlSegment()).contains("status =");
        assertThat(wrapper.getParamNameValuePairs().values()).contains("READY");
    }

    @Test
    @DisplayName("status 非法 → 40000，不进查询")
    void illegalStatusRejected() {
        mockActiveKb();

        assertThatThrownBy(() -> service().list(KB_ID, 1, 10, "NOT_A_STATUS", null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID.getCode()));
    }

    @Test
    @DisplayName("keyword → 下推为文件名模糊匹配（本地过滤只能过滤当前页）")
    void keywordIsPushedToDatabase() {
        mockActiveKb();
        mockPage();

        service().list(KB_ID, 1, 10, null, "  手册  ");

        LambdaQueryWrapper<KnowledgeDocumentEntity> wrapper = captureWrapper();
        assertThat(wrapper.getSqlSegment()).contains("original_name LIKE");
        // 关键词去空格后入参
        assertThat(wrapper.getParamNameValuePairs().values()).contains("%手册%");
    }

    @Test
    @DisplayName("keyword 为空 → 不加 LIKE 条件")
    void blankKeywordAddsNoCondition() {
        mockActiveKb();
        mockPage();

        service().list(KB_ID, 1, 10, null, "   ");

        LambdaQueryWrapper<KnowledgeDocumentEntity> wrapper = captureWrapper();
        assertThat(wrapper.getSqlSegment()).doesNotContain("original_name LIKE");
    }
}

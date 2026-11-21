package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.dto.RetrieveDTO;
import com.minicoze.server.knowledge.dto.RetrieveTestDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkLexicalMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.RetrieveTraceMapper;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.vo.RetrieveResultVO;
import com.minicoze.server.security.JwtAuthenticationFilter;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 对外检索测试（retrieve-test）的知识库归属校验。
 *
 * <p>🔴 这层校验是「用户 A 检索到用户 B 的切片全文」的唯一防线：
 * 内部 retrieve 通道刻意不校验归属（内部身份无 userId），所以对外入口必须自己兜住。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("对外检索测试的知识库归属校验")
class RetrieverOwnershipTest {

    private static final long KB_ID = 9001L;
    private static final long OWNER_ID = 1001L;
    private static final long OTHER_USER_ID = 2002L;

    @Mock
    private ChunkVectorMapper chunkVectorMapper;
    @Mock
    private ChunkLexicalMapper chunkLexicalMapper;
    @Mock
    private RetrieveTraceMapper retrieveTraceMapper;
    @Mock
    private AgentKbBindingReadMapper bindingMapper;
    @Mock
    private KnowledgeBaseService knowledgeBaseService;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private DirectEmbedder directEmbedder;
    @Mock
    private ObjectProvider<EnvEmbedder> envEmbedderProvider;
    @Mock
    private RetrieveTraceWriter traceWriter;
    @Mock
    private PlatformTransactionManager transactionManager;

    private RetrieverServiceImpl service() {
        RetrieverServiceImpl service = new RetrieverServiceImpl(chunkVectorMapper, chunkLexicalMapper,
                new LexicalQuery(), new ScoreFusion(), bindingMapper,
                knowledgeBaseService, knowledgeBaseMapper, directEmbedder, envEmbedderProvider,
                traceWriter, transactionManager);
        // @Value 字段在单测里不会注入，默认分数阈值手动给一个与线上一致的值
        ReflectionTestUtils.setField(service, "defaultMinScore", 0.7D);
        return service;
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    /** 用户通道：principal 为 userId 字符串 */
    private void loginUser(long userId) {
        var auth = new UsernamePasswordAuthenticationToken(
                String.valueOf(userId), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    /** 内部服务通道：principal 为固定服务标识（与 JwtAuthenticationFilter 一致） */
    private void loginInternalService() {
        var auth = new UsernamePasswordAuthenticationToken(
                JwtAuthenticationFilter.SERVICE_PRINCIPAL, null,
                List.of(new SimpleGrantedAuthority("ROLE_INTERNAL_SERVICE")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private KnowledgeBaseEntity kb(Long createdBy) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(KB_ID);
        kb.setName("测试库");
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(createdBy);
        kb.setEmbeddingModelId(77L);
        kb.setEmbeddingDim(3);
        return kb;
    }

    /** 下游桩：向量化成功、检索无命中 */
    private void stubNoHit() {
        when(directEmbedder.embed(anyLong(), anyInt(), anyList()))
                .thenReturn(List.of(new float[]{0.1f, 0.2f, 0.3f}));
        when(chunkVectorMapper.search(any(), anyList(), any(), anyDouble(), anyInt(), anyInt()))
                .thenReturn(List.of());
    }

    @Test
    @DisplayName("用户通道检索他人库 → 44001 KNOWLEDGE_BASE_NOT_FOUND")
    void userRetrievingOthersKbIsRejected() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(OTHER_USER_ID));

        assertThatThrownBy(() -> service().retrieveTest(KB_ID,
                new RetrieveTestDTO("退货政策", null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND);
    }

    @Test
    @DisplayName("用户通道检索自己的库 → 不因归属报错")
    void userRetrievingOwnKbPasses() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(OWNER_ID));
        stubNoHit();

        RetrieveResultVO result = service().retrieveTest(KB_ID,
                new RetrieveTestDTO("退货政策", null, null));

        assertThat(result.returnedCount()).isZero();
    }

    @Test
    @DisplayName("内部服务通道检索他人库 → 豁免归属校验")
    void internalServiceChannelIsExempt() {
        loginInternalService();
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(OTHER_USER_ID));
        stubNoHit();

        RetrieveResultVO result = service().retrieveTest(KB_ID,
                new RetrieveTestDTO("退货政策", null, null));

        assertThat(result.returnedCount()).isZero();
    }

    @Test
    @DisplayName("库不存在 → 同样 44001（不泄露存在性差异）")
    void missingKbIsNotFound() {
        loginUser(OWNER_ID);
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(null);

        assertThatThrownBy(() -> service().retrieveTest(KB_ID,
                new RetrieveTestDTO("退货政策", null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND);
    }

    @Test
    @DisplayName("未登录 → 401，而不是 44001（不泄露库是否存在）")
    void anonymousGetsUnauthorized() {
        when(knowledgeBaseMapper.selectById(KB_ID)).thenReturn(kb(OWNER_ID));

        assertThatThrownBy(() -> service().retrieveTest(KB_ID,
                new RetrieveTestDTO("退货政策", null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
        verify(knowledgeBaseMapper, never()).selectById(eq(KB_ID));
    }

    @Test
    @DisplayName("内部 retrieve 通道不做归属校验（口径不变）")
    void internalRetrieveHasNoOwnershipCheck() {
        loginInternalService();
        when(knowledgeBaseService.listActiveByIds(anyList())).thenReturn(List.of(kb(OTHER_USER_ID)));
        stubNoHit();

        RetrieveResultVO result = service().retrieve(
                new RetrieveDTO("退货政策", List.of(String.valueOf(KB_ID)), null, null, null, null));

        assertThat(result.returnedCount()).isZero();
        verify(knowledgeBaseMapper, never()).selectById(eq(KB_ID));
    }
}

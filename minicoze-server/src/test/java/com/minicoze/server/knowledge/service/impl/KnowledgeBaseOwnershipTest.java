package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.service.BindingService;
import com.minicoze.server.knowledge.service.DocumentService;
import com.minicoze.server.knowledge.service.ModelCatalogClient;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * 知识库归属私有化的回归测试。
 *
 * <p>🔴 这组断言守的是「库的存在性本身也是信息」：他人的库必须和不存在
 * 一样返回 44001，否则接口就成了「谁的库有哪些」的枚举器。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("知识库归属：只能操作自己的库")
class KnowledgeBaseOwnershipTest {

    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private ModelCatalogClient modelCatalogClient;
    @Mock
    private DocumentService documentService;
    @Mock
    private BindingService bindingService;
    @Mock
    private ObjectProvider<EnvEmbedder> envEmbedderProvider;

    /**
     * 纯 Mockito 单测没有 MyBatis 容器，Lambda 条件的列名解析不到缓存会抛
     * 「can not find lambda cache」。这里手工建一次表元数据，等价于启动时的扫描。
     *
     * <p>只补空缺：容器启动时扫出的元数据不能被这里的临时 Configuration 顶掉。
     */
    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(KnowledgeBaseEntity.class) != null) {
            return;
        }
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        assistant.setCurrentNamespace(KnowledgeBaseOwnershipTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, KnowledgeBaseEntity.class);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private KnowledgeBaseServiceImpl service() {
        return new KnowledgeBaseServiceImpl(knowledgeBaseMapper, modelCatalogClient, documentService,
                bindingService, envEmbedderProvider);
    }

    private KnowledgeBaseEntity kb(Long id, Long owner) {
        return kb(id, owner, "ACTIVE");
    }

    private KnowledgeBaseEntity kb(Long id, Long owner, String status) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(id);
        kb.setName("kb");
        kb.setStatus(status);
        kb.setCreatedBy(owner);
        kb.setEmbeddingDim(1024);
        return kb;
    }

    /** 以用户身份登录：principal 为用户 id 字符串，与 CurrentUserHolder 的解析口径一致 */
    private void login(Long userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(userId), null, List.of()));
    }

    /** 内部服务身份：没有 userId，归属过滤必须豁免 */
    private void loginInternalService() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("service:internal", null,
                        // 🔴 必须带 ROLE_INTERNAL_SERVICE：CurrentUserHolder.isInternalService()
                        //    除比对 principal 名字外还要校验该角色（合并核心 A 后收紧）。
                        //    传 List.of() 会让内部通道判定失败，internal 用例全部报 40100。
                        List.of(new SimpleGrantedAuthority("ROLE_INTERNAL_SERVICE"))));
    }

    @Test
    @DisplayName("他人创建的库 → 44001，且不泄露存在性")
    void otherUsersKbIsNotFound() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9002L));

        assertThatThrownBy(() -> service().get("5"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND));
    }

    @Test
    @DisplayName("自己的库 → 正常返回")
    void ownKbIsVisible() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));

        assertThat(service().get("5").kbId()).isEqualTo("5");
    }

    @Test
    @DisplayName("删除他人库 → 44001，且不执行软删")
    void otherUsersKbCannotBeDeleted() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9002L));

        assertThatThrownBy(() -> service().delete("5"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND));

        verify(knowledgeBaseMapper, never()).softDelete(any(), any());
        verify(documentService, never()).softDeleteByKb(any());
        verify(bindingService, never()).softDeleteByKb(any());
    }

    @Test
    @DisplayName("更新他人库 → 44001，且不落库")
    void otherUsersKbCannotBeUpdated() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9002L));

        assertThatThrownBy(() -> service().update("5",
                new com.minicoze.server.knowledge.dto.UpdateKbDTO("renamed", null, null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND));

        verify(knowledgeBaseMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("删除自己的库 → 软删成功，且 deleted_by 是当前用户")
    void ownKbCanBeDeleted() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        ArgumentCaptor<Long> deletedBy = ArgumentCaptor.forClass(Long.class);

        service().delete("5");

        verify(knowledgeBaseMapper).softDelete(eq(5L), deletedBy.capture());
        assertThat(deletedBy.getValue()).isEqualTo(9001L);
        verify(documentService).softDeleteByKb(5L);
        verify(bindingService).softDeleteByKb(5L);
    }

    @Test
    @DisplayName("删除已停用（DISABLED）但属于自己的库 → 成功，归属与 ACTIVE 是两件事")
    void disabledOwnKbCanBeDeleted() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, "DISABLED"));
        ArgumentCaptor<Long> deletedBy = ArgumentCaptor.forClass(Long.class);

        service().delete("5");

        verify(knowledgeBaseMapper).softDelete(eq(5L), deletedBy.capture());
        assertThat(deletedBy.getValue()).isEqualTo(9001L);
    }

    @Test
    @DisplayName("读取已停用的库 → 44001（停用不可读改）")
    void disabledKbCannotBeRead() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L, "DISABLED"));

        assertThatThrownBy(() -> service().get("5"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND));
    }

    @Test
    @DisplayName("列表 → 带上 created_by 过滤条件")
    void listIsScopedByOwner() {
        login(9001L);
        ArgumentCaptor<LambdaQueryWrapper<KnowledgeBaseEntity>> captor =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        when(knowledgeBaseMapper.selectPage(any(), captor.capture()))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 20));

        service().list(1, 20, null);

        LambdaQueryWrapper<KnowledgeBaseEntity> wrapper = captor.getValue();
        assertThat(wrapper.getSqlSegment()).contains("created_by");
        assertThat(wrapper.getParamNameValuePairs().values()).contains(9001L);
    }

    @Test
    @DisplayName("内部服务通道 → 豁免归属过滤")
    void internalServiceIsExempt() {
        loginInternalService();
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9002L));

        assertThat(service().get("5").kbId()).isEqualTo("5");
    }
}

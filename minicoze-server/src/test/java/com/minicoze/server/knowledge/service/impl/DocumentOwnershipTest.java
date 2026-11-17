package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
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
import com.minicoze.server.knowledge.vo.IndexStatusVO;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * 文档入口的归属校验回归测试。
 *
 * <p>🔴 知识库私有化之后，文档是对外入口（按 docId 直接操作），
 * 光校验「文档存在」不够：他人库里的文档必须和不存在一样返回 40400，
 * 否则接口就成了「别人的库有哪些文档」的枚举器。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("文档归属：文档入口按所属知识库校验归属")
class DocumentOwnershipTest {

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

    /**
     * 纯 Mockito 单测没有 MyBatis 容器，Lambda 条件的列名解析不到缓存会抛
     * 「can not find lambda cache」。这里手工建一次表元数据，等价于启动时的扫描。
     */
    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(KnowledgeDocumentEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            assistant.setCurrentNamespace(DocumentOwnershipTest.class.getName());
            TableInfoHelper.initTableInfo(assistant, KnowledgeDocumentEntity.class);
        }
        if (TableInfoHelper.getTableInfo(KnowledgeBaseEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            assistant.setCurrentNamespace(DocumentOwnershipTest.class.getName() + "#kb");
            TableInfoHelper.initTableInfo(assistant, KnowledgeBaseEntity.class);
        }
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private DocumentServiceImpl service() {
        return new DocumentServiceImpl(documentMapper, chunkMapper, chunkVectorMapper,
                knowledgeBaseMapper, agentKbBindingReadMapper, documentIndexJob, fileFetcher,
                new ChunkConfigResolver(), new ParseConfigResolver());
    }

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

    private KnowledgeBaseEntity kb(Long id, Long owner) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(id);
        kb.setName("kb");
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(owner);
        return kb;
    }

    private KnowledgeDocumentEntity doc(Long id, Long kbId, String status) {
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setId(id);
        doc.setKbId(kbId);
        doc.setOriginalName("a.pdf");
        doc.setFileType("pdf");
        doc.setFileSize(10L);
        doc.setStatus(status);
        doc.setTotalChunks(0);
        doc.setTotalChars(0L);
        doc.setPageCount(0);
        doc.setParsedChars(0L);
        doc.setCreatedAt(LocalDateTime.now());
        return doc;
    }

    @Test
    @DisplayName("他人库里的文档 → indexStatus 抛 40400")
    void indexStatusOfOtherUsersDocIsNotFound() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L, "READY"));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9002L));

        assertThatThrownBy(() -> service().indexStatus(101L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("他人库里的文档 → delete 抛 40400，且不软删、不删向量")
    void deleteOfOtherUsersDocIsNotFound() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L, "READY"));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9002L));

        assertThatThrownBy(() -> service().delete(101L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));

        verify(documentMapper, never()).softDeleteById(anyLong(), any());
        verify(chunkMapper, never()).softDeleteByDocument(anyLong());
        verify(chunkVectorMapper, never()).physicalDeleteByDocument(anyLong());
    }

    @Test
    @DisplayName("他人库里的文档 → reparse 抛 40400，且不投递 Job")
    void reparseOfOtherUsersDocIsNotFound() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L, "FAILED"));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9002L));

        // confirmOverwrite 传 true：归属校验在状态校验之前，跟确认无关，
        // 传 true 是为了不掩盖归属用例本身（否则会先撞上 44002）
        assertThatThrownBy(() -> service().reparse(101L, true, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));

        verify(documentIndexJob, never()).runAsync(anyLong());
        verify(chunkVectorMapper, never()).physicalDeleteByDocument(anyLong());
    }

    @Test
    @DisplayName("自己的库里的文档 → indexStatus 正常返回")
    void indexStatusOfOwnDocWorks() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L, "READY"));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        when(chunkVectorMapper.countByDocument(101L)).thenReturn(3L);

        IndexStatusVO vo = service().indexStatus(101L);

        assertThat(vo.docId()).isEqualTo("101");
        assertThat(vo.status()).isEqualTo("READY");
    }

    @Test
    @DisplayName("自己的库里的文档 → delete 正常软删并清理 chunk/向量")
    void deleteOfOwnDocWorks() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L, "READY"));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));

        service().delete(101L);

        verify(documentMapper).softDeleteById(101L, 9001L);
        verify(chunkMapper).softDeleteByDocument(101L);
        verify(chunkVectorMapper).physicalDeleteByDocument(101L);
        verify(knowledgeBaseMapper).decrementDocumentCount(5L);
    }

    @Test
    @DisplayName("内部服务通道 → 豁免归属校验，不因归属抛异常")
    void internalServiceIsExempt() {
        loginInternalService();
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L, "READY"));
        when(chunkVectorMapper.countByDocument(101L)).thenReturn(1L);

        IndexStatusVO vo = service().indexStatus(101L);

        assertThat(vo.docId()).isEqualTo("101");
        verify(knowledgeBaseMapper, never()).selectById(anyLong());
    }

    @Test
    @DisplayName("列他人的库 → 44001")
    void listOtherUsersKbIsNotFound() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9002L));

        assertThatThrownBy(() -> service().list(5L, 1, 20, null, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND));

        verify(documentMapper, never()).selectPage(any(), any());
    }

    @Test
    @DisplayName("列自己的库 → 正常返回文档分页")
    void listOwnKbWorks() {
        login(9001L);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        Page<KnowledgeDocumentEntity> page = new Page<>(1, 20);
        page.setRecords(List.of(doc(101L, 5L, "READY")));
        page.setTotal(1);
        when(documentMapper.selectPage(any(), any())).thenReturn(page);

        var vo = service().list(5L, 1, 20, null, null);

        assertThat(vo.total()).isEqualTo(1);
        assertThat(vo.list()).hasSize(1);
    }
}

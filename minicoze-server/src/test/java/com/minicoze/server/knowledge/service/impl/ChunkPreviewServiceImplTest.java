package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.chunk.ChunkConfig;
import com.minicoze.server.knowledge.chunk.ChunkConfigResolver;
import com.minicoze.server.knowledge.chunk.DocumentChunker;
import com.minicoze.server.knowledge.dto.ChunkConfigDTO;
import com.minicoze.server.knowledge.dto.ChunkPreviewDTO;
import com.minicoze.server.knowledge.dto.ParseConfigDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.KnowledgeDocumentEntity;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeDocumentMapper;
import com.minicoze.server.knowledge.parser.DocBlock;
import com.minicoze.server.knowledge.parser.DocumentCleaner;
import com.minicoze.server.knowledge.parser.ParsedDocument;
import com.minicoze.server.knowledge.parser.ParserRegistry;
import com.minicoze.server.knowledge.service.ParseConfigResolver;
import com.minicoze.server.knowledge.vo.ChunkPreviewVO;
import com.minicoze.server.knowledge.vo.ChunkPreviewVO.PreviewChunk;
import java.time.LocalDateTime;
import java.util.List;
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
 * 切分预览（D2′）单测：归属校验负例 + 三档正例 + limit 截断。
 *
 * <p>链路真实跑「解析 → 清洗 → 切分」：ParserRegistry/FileFetcher 打桩，
 * DocumentCleaner/DocumentChunker/两个 Resolver 用真实现，
 * 保证「预览切出的块」与索引 Job 前段是同一套算法。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("切分预览：只读不落库，归属与截断口径")
class ChunkPreviewServiceImplTest {

    @Mock
    private KnowledgeDocumentMapper documentMapper;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;
    @Mock
    private FileFetcher fileFetcher;
    @Mock
    private ParserRegistry parserRegistry;

    private ChunkPreviewServiceImpl service() {
        return new ChunkPreviewServiceImpl(documentMapper, knowledgeBaseMapper, fileFetcher,
                parserRegistry, new DocumentCleaner(), new DocumentChunker(),
                new ChunkConfigResolver(), new ParseConfigResolver());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void login(Long userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(userId), null, List.of()));
    }

    private KnowledgeBaseEntity kb(Long id, Long owner) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(id);
        kb.setName("kb");
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(owner);
        return kb;
    }

    private KnowledgeDocumentEntity doc(Long id, Long kbId) {
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setId(id);
        doc.setKbId(kbId);
        doc.setOriginalName("a.md");
        doc.setFileType("md");
        doc.setFileUrl("local://files/1");
        doc.setStatus("READY");
        doc.setTotalChunks(0);
        doc.setTotalChars(0L);
        doc.setPageCount(0);
        doc.setCreatedAt(LocalDateTime.now());
        return doc;
    }

    private ParsedDocument sampleDoc() {
        StringBuilder longPara = new StringBuilder();
        for (int i = 0; i < 400; i++) {
            longPara.append("这是第").append(i).append("句，长度足够撑满字符窗。");
        }
        return new ParsedDocument("md", 0, List.of(
                DocBlock.heading("章节一", 1, null),
                DocBlock.paragraph(longPara.toString(), null),
                DocBlock.code("int a = 1;\nint b = 2;\n", null)));
    }

    @Test
    @DisplayName("他人库里的文档 → 40400，且不拉文件")
    void previewOfOtherUsersDocIsNotFound() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9002L));

        assertThatThrownBy(() -> service().preview(5L, 101L, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));

        org.mockito.Mockito.verify(fileFetcher, org.mockito.Mockito.never())
                .fetch(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("文档不存在 / 软删 → 40400")
    void missingDocumentIsNotFound() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(null);

        assertThatThrownBy(() -> service().preview(5L, 101L, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));

        KnowledgeDocumentEntity softDeleted = doc(101L, 5L);
        softDeleted.setDeletedAt(LocalDateTime.now());
        when(documentMapper.selectById(102L)).thenReturn(softDeleted);
        assertThatThrownBy(() -> service().preview(5L, 102L, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("路径 kbId 与文档实际所属库不一致 → 40400")
    void kbIdMismatchIsNotFound() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L));

        assertThatThrownBy(() -> service().preview(6L, 101L, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("自己的文档 → 三档切分均正常，块序号 1-based 连续")
    void previewOwnDocAcrossStrategies() {
        login(9001L);
        KnowledgeDocumentEntity document = doc(101L, 5L);
        when(documentMapper.selectById(101L)).thenReturn(document);
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        when(fileFetcher.fetch("local://files/1")).thenReturn(new byte[0]);
        when(parserRegistry.parse(any(byte[].class), eq("md"), any(), anyBoolean())).thenAnswer(inv -> sampleDoc());

        for (ChunkConfigDTO cfg : List.of(
                new ChunkConfigDTO("default", null, null, null),
                new ChunkConfigDTO("markdown", null, null, null),
                new ChunkConfigDTO("custom", 300, 50, "sentence"))) {
            ChunkPreviewVO vo = service().preview(5L, 101L,
                    new ChunkPreviewDTO(cfg, null, null));

            assertThat(vo.totalChunks()).isPositive();
            assertThat(vo.totalChars()).isPositive();
            assertThat(vo.truncated()).isFalse();
            assertThat(vo.chunks()).hasSize(vo.totalChunks());
            assertThat(vo.chunks()).satisfies(chunks -> {
                for (int i = 0; i < chunks.size(); i++) {
                    PreviewChunk chunk = chunks.get(i);
                    assertThat(chunk.chunkOrd()).isEqualTo(i + 1);
                    assertThat(chunk.charCount()).isPositive();
                    assertThat(chunk.content()).hasSizeLessThanOrEqualTo(500);
                }
            });
        }
    }

    @Test
    @DisplayName("default 档：页码恒 null、块类型恒空")
    void defaultStrategyHasNoPageAndNoBlockTypes() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        when(fileFetcher.fetch("local://files/1")).thenReturn(new byte[0]);
        when(parserRegistry.parse(any(byte[].class), eq("md"), any(), anyBoolean())).thenAnswer(inv -> sampleDoc());

        ChunkPreviewVO vo = service().preview(5L, 101L,
                new ChunkPreviewDTO(new ChunkConfigDTO("default", null, null, null), null, null));

        assertThat(vo.chunks()).allSatisfy(chunk -> {
            assertThat(chunk.pageStart()).isNull();
            assertThat(chunk.pageEnd()).isNull();
            assertThat(chunk.blockTypes()).isEmpty();
        });
    }

    @Test
    @DisplayName("markdown 档：页码归属与块类型标注")
    void markdownStrategyCarriesPageAndBlockTypes() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        when(fileFetcher.fetch("local://files/1")).thenReturn(new byte[0]);
        when(parserRegistry.parse(any(byte[].class), eq("md"), any(), anyBoolean()))
                .thenAnswer(inv -> new ParsedDocument("pdf", 3, List.of(
                        DocBlock.heading("标题A", 1, 2),
                        DocBlock.paragraph("第一页的正文内容，用于测试页码。", 1),
                        DocBlock.table("| a | b |\n| 1 | 2 |", 3),
                        DocBlock.code("x = 1\n", 2))));

        ChunkPreviewVO vo = service().preview(5L, 101L,
                new ChunkPreviewDTO(new ChunkConfigDTO("markdown", null, null, null), null, null));

        assertThat(vo.totalChunks()).isGreaterThanOrEqualTo(3);
        List<PreviewChunk> chunks = vo.chunks();
        // 表格原子块独立成片，页码 3..3
        assertThat(chunks).anySatisfy(chunk -> {
            assertThat(chunk.blockTypes()).containsExactly("TABLE");
            assertThat(chunk.pageStart()).isEqualTo(3);
            assertThat(chunk.pageEnd()).isEqualTo(3);
        });
        // 代码块原子块独立成片，页码 2..2
        assertThat(chunks).anySatisfy(chunk -> {
            assertThat(chunk.blockTypes()).containsExactly("CODE");
            assertThat(chunk.pageStart()).isEqualTo(2);
        });
        // 段落块带 HEADING? 不 —— 标题本体不进正文，段落块的块类型只有 PARAGRAPH
        assertThat(chunks).anySatisfy(chunk ->
                assertThat(chunk.blockTypes()).contains("PARAGRAPH"));
    }

    @Test
    @DisplayName("limit 截断：超出给 truncated=true，块数只到 limit")
    void limitTruncatesPreview() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        when(fileFetcher.fetch("local://files/1")).thenReturn(new byte[0]);
        when(parserRegistry.parse(any(byte[].class), eq("md"), any(), anyBoolean())).thenAnswer(inv -> sampleDoc());

        ChunkPreviewVO vo = service().preview(5L, 101L,
                new ChunkPreviewDTO(new ChunkConfigDTO("default", null, null, null),
                        null, 2));

        assertThat(vo.truncated()).isTrue();
        assertThat(vo.chunks()).hasSize(2);
        assertThat(vo.totalChunks()).isGreaterThan(2);
        assertThat(vo.chunks().get(0).chunkOrd()).isEqualTo(1);
        assertThat(vo.chunks().get(1).chunkOrd()).isEqualTo(2);
    }

    @Test
    @DisplayName("limit 越界 → 40000")
    void limitOutOfRangeIsParamInvalid() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        when(fileFetcher.fetch("local://files/1")).thenReturn(new byte[0]);
        when(parserRegistry.parse(any(byte[].class), eq("md"), any(), anyBoolean())).thenAnswer(inv -> sampleDoc());

        assertThatThrownBy(() -> service().preview(5L, 101L,
                new ChunkPreviewDTO(null, null, 0)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID));
        assertThatThrownBy(() -> service().preview(5L, 101L,
                new ChunkPreviewDTO(null, null, 1001)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID));
    }

    @Test
    @DisplayName("custom 档参数非法（default 档传 chunkSize）→ 40000")
    void invalidCustomParamsAreParamInvalid() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        when(fileFetcher.fetch("local://files/1")).thenReturn(new byte[0]);

        // default 档写死 500/50，传 300 直接拒（校验在 parse 之前，不需要打桩解析器）
        assertThatThrownBy(() -> service().preview(5L, 101L,
                new ChunkPreviewDTO(new ChunkConfigDTO("default", 300, null, null),
                        null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID));
    }

    @Test
    @DisplayName("不传配置 = 走快照链：文档无快照时按库级/全局默认切")
    void noConfigFallsBackToSnapshotChain() {
        login(9001L);
        when(documentMapper.selectById(101L)).thenReturn(doc(101L, 5L));
        when(knowledgeBaseMapper.selectById(5L)).thenReturn(kb(5L, 9001L));
        when(fileFetcher.fetch("local://files/1")).thenReturn(new byte[0]);
        when(parserRegistry.parse(any(byte[].class), eq("md"), any(), anyBoolean())).thenAnswer(inv -> sampleDoc());

        ChunkPreviewVO vo = service().preview(5L, 101L, new ChunkPreviewDTO(null, null, null));

        assertThat(vo.totalChunks()).isPositive();
        // 全局默认 = default 档
        assertThat(vo.chunks()).allSatisfy(chunk ->
                assertThat(chunk.blockTypes()).isEmpty());
    }
}

package com.minicoze.server.knowledge.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 解析器注册表。
 *
 * 🔴 钉的是「装配期暴露歧义」：同一类型命中两个解析器必须在启动时炸，
 * 而不是运行时随机挑一个 —— 后者会让「某个格式的解析结果某天变了」
 * 变成查不出来的灵异事件。
 */
@DisplayName("解析器注册表")
class ParserRegistryTest {

    /** 只认 txt 的假解析器 */
    private static class TxtOnlyParser implements DocumentParser {
        @Override
        public boolean supports(String fileType) {
            return "txt".equals(fileType);
        }

        @Override
        public ParsedDocument parse(byte[] bytes, String fileType) {
            return new ParsedDocument("txt", 0, java.util.List.of());
        }
    }

    /** 也认 txt 的另一个假解析器：用来制造歧义 */
    private static class AnotherTxtParser extends TxtOnlyParser {
    }

    @Test
    @DisplayName("按类型挑解析器")
    void picksParserByType() {
        ParserRegistry registry = new ParserRegistry(java.util.List.of(new TxtOnlyParser()));

        assertThat(registry.parse("x".getBytes(), "txt")).isNotNull();
    }

    @Test
    @DisplayName("类型大小写不敏感")
    void typeIsCaseInsensitive() {
        ParserRegistry registry = new ParserRegistry(java.util.List.of(new TxtOnlyParser()));

        assertThat(registry.parse("x".getBytes(), "TXT")).isNotNull();
    }

    @Test
    @DisplayName("不支持的类型 → 44017")
    void unsupportedTypeFails() {
        ParserRegistry registry = new ParserRegistry(java.util.List.of(new TxtOnlyParser()));

        assertThatThrownBy(() -> registry.parse("x".getBytes(), "exe"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode())
                        .isEqualTo(ErrorCode.DOCUMENT_PARSE_FAILED.getCode()));
    }

    @Test
    @DisplayName("同一类型命中两个解析器 → 启动即失败")
    void ambiguousRegistrationFailsFast() {
        assertThatThrownBy(() -> new ParserRegistry(
                java.util.List.of(new TxtOnlyParser(), new AnotherTxtParser())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("txt");
    }

    @Test
    @DisplayName("真实的五个解析器能装进注册表且互不冲突")
    void realParsersDoNotConflict() {
        // PdfDocumentParser 现在委托策略编排层；这里只需要一个可用的实例，
        // 缺省配置（只开 fast）不会触发任何外部调用。
        com.minicoze.server.knowledge.parser.pdf.PdfParseProperties properties =
                new com.minicoze.server.knowledge.parser.pdf.PdfParseProperties();
        com.minicoze.server.knowledge.parser.pdf.PdfParseService pdfParseService =
                new com.minicoze.server.knowledge.parser.pdf.PdfParseService(
                        new com.minicoze.server.knowledge.parser.pdf.PdfTypeDetector(),
                        new com.minicoze.server.knowledge.parser.pdf.PdfQualityGate(properties),
                        properties,
                        java.util.List.of(new com.minicoze.server.knowledge.parser.pdf.FastPdfStrategy()),
                        java.util.Optional.empty(),
                        java.util.Optional.empty(),
                        java.util.Optional.empty());

        ParserRegistry registry = new ParserRegistry(java.util.List.of(
                new MarkdownDocumentParser(),
                new TxtDocumentParser(),
                new PdfDocumentParser(pdfParseService),
                new DocxDocumentParser(),
                new DocDocumentParser()));

        assertThat(registry.parse("正文。".getBytes(java.nio.charset.StandardCharsets.UTF_8), "md"))
                .isNotNull();
        assertThat(registry.parse("正文。".getBytes(java.nio.charset.StandardCharsets.UTF_8), "txt"))
                .isNotNull();
    }
}

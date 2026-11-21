package com.minicoze.server.knowledge.parser.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.minicoze.server.knowledge.parser.BlockType;
import com.minicoze.server.knowledge.parser.DocBlock;
import com.minicoze.server.knowledge.parser.ParseConfig;
import com.minicoze.server.knowledge.parser.ParsedDocument;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 策略路由与降级：用 Mockito 替掉探测与策略，不依赖真实 PDF / Python 服务。
 */
@DisplayName("PDF 策略编排")
class PdfParseServiceTest {

    private final PdfParseProperties properties = new PdfParseProperties();
    private final PdfTypeDetector detector = mock(PdfTypeDetector.class);

    private PdfParseService service(PdfParserStrategy standard) {
        return service(standard, Optional.empty(), Optional.empty());
    }

    private PdfParseService service(PdfParserStrategy standard,
                                    Optional<CloudOcrClient> ocr,
                                    Optional<CloudVlmClient> vlm) {
        return new PdfParseService(detector, new PdfQualityGate(properties), properties,
                List.of(new FastPdfStrategy(), standard), ocr, vlm);
    }

    private static PdfProbe probe(int pages) {
        return new PdfProbe(pages, List.of(DocBlock.paragraph("a  b   c", 1)), 100, 0, 0);
    }

    /** 只实现 parse 的委托，便于用 lambda 构造假策略 */
    @FunctionalInterface
    private interface ParseFn {
        PdfStrategyResult apply(PdfProbe probe, byte[] bytes);
    }

    private static PdfParserStrategy fake(ParseFn delegate, PdfStrategyKind kind,
                                          boolean supported) {
        return new PdfParserStrategy() {
            @Override
            public PdfStrategyKind kind() {
                return kind;
            }

            @Override
            public boolean supports(PdfProbe p) {
                return supported;
            }

            @Override
            public PdfStrategyResult parse(PdfProbe p, byte[] bytes) {
                return delegate.apply(p, bytes);
            }
        };
    }

    @Test
    @DisplayName("standard 启用且 supports=true → 走 STANDARD，结果里带 TABLE 块")
    void standardIsChosenWhenSupported() {
        properties.setEnabledStrategies(List.of("fast", "standard"));
        when(detector.probe(any())).thenReturn(probe(1));
        PdfParserStrategy standard = fake((p, b) -> new PdfStrategyResult(PdfStrategyKind.STANDARD,
                List.of(DocBlock.table("| a | b |\n| --- | --- |\n| 1 | 2 |", 1)), List.of()),
                PdfStrategyKind.STANDARD, true);

        ParsedDocument doc = service(standard).parse(new byte[]{1});

        assertThat(doc.strategy()).isEqualTo("STANDARD");
        assertThat(doc.blocks()).anyMatch(block -> block.type() == BlockType.TABLE);
    }

    @Test
    @DisplayName("standard 未启用 → 即使 supports=true 也不路由")
    void standardIsNotChosenWhenDisabled() {
        properties.setEnabledStrategies(List.of("fast"));
        when(detector.probe(any())).thenReturn(probe(1));
        PdfParserStrategy standard = fake((p, b) -> new PdfStrategyResult(PdfStrategyKind.STANDARD,
                List.of(), List.of()), PdfStrategyKind.STANDARD, true);

        ParsedDocument doc = service(standard).parse(new byte[]{1});

        assertThat(doc.strategy()).isEqualTo("FAST");
    }

    @Test
    @DisplayName("standard 抛异常 → 降级 FAST，并在 warnings 里留证据")
    void standardFailureDegradesToFast() {
        properties.setEnabledStrategies(List.of("fast", "standard"));
        when(detector.probe(any())).thenReturn(probe(1));
        PdfParserStrategy standard = fake((p, b) -> {
            throw new IllegalStateException("table service down");
        }, PdfStrategyKind.STANDARD, true);

        ParsedDocument doc = service(standard).parse(new byte[]{1});

        assertThat(doc.strategy()).isEqualTo("FAST");
        assertThat(doc.warnings()).anyMatch(w -> w.contains("已降级为 FAST") && w.contains("table service down"));
    }

    @Test
    @DisplayName("开启云端 OCR：无文本页被补扫，strategy 记为 OCR")
    void cloudOcrSupplementsTextlessPages() {
        properties.setEnabledStrategies(List.of("fast"));
        when(detector.probe(any())).thenReturn(new PdfProbe(1, List.of(), 0, 1, 0));
        FakeOcrClient ocr = new FakeOcrClient(true, List.of(new CloudOcrClient.OcrPage(1, "扫描页内容", 0.9)), null);

        ParsedDocument doc = service(standardDisabled(), Optional.of(ocr), Optional.empty())
                .parse(new byte[]{1}, new ParseConfig(false, false, false, false, false, true, false));

        assertThat(doc.strategy()).isEqualTo("OCR");
        assertThat(doc.blocks()).hasSize(1);
        assertThat(doc.blocks().get(0).text()).isEqualTo("扫描页内容");
        assertThat(doc.blocks().get(0).page()).isEqualTo(1);
        assertThat(doc.warnings()).anyMatch(w -> w.contains("云端 OCR 补充"));
        assertThat(ocr.receivedPages).containsExactly(List.of(1));
    }

    @Test
    @DisplayName("未开启云端 OCR：即使有客户端也不调用")
    void cloudOcrOffDoesNotCallClient() {
        properties.setEnabledStrategies(List.of("fast"));
        when(detector.probe(any())).thenReturn(new PdfProbe(1, List.of(), 0, 1, 0));
        FakeOcrClient ocr = new FakeOcrClient(true, List.of(new CloudOcrClient.OcrPage(1, "x", 0.9)), null);

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> service(
                standardDisabled(), Optional.of(ocr), Optional.empty())
                .parse(new byte[]{1}, ParseConfig.defaults())))
                .isInstanceOf(com.minicoze.server.common.exception.BusinessException.class)
                .hasMessageContaining("扫描件");
        assertThat(ocr.receivedPages).isEmpty();
    }

    @Test
    @DisplayName("OCR 失败：保留原文（含文本的页），不抛异常，warning 记录原因")
    void ocrFailureKeepsExistingBlocks() {
        properties.setEnabledStrategies(List.of("fast"));
        // 第 1 页有文本、第 2 页无文本
        when(detector.probe(any())).thenReturn(new PdfProbe(2,
                List.of(DocBlock.paragraph("第一页正文内容", 1)), 100, 0.5, 0));
        FakeOcrClient ocr = new FakeOcrClient(true, List.of(), new IllegalStateException("ocr down"));

        ParsedDocument doc = service(standardDisabled(), Optional.of(ocr), Optional.empty())
                .parse(new byte[]{1}, new ParseConfig(false, false, false, false, false, true, false));

        assertThat(doc.strategy()).isEqualTo("FAST");
        assertThat(doc.blocks()).hasSize(1);
        assertThat(doc.warnings()).anyMatch(w -> w.contains("云端 OCR 失败"));
    }

    @Test
    @DisplayName("只开 VLM 不开 OCR：不调用视觉模型，并给出提示")
    void vlmWithoutOcrIsSkipped() {
        properties.setEnabledStrategies(List.of("fast"));
        when(detector.probe(any())).thenReturn(probe(1));
        FakeVlmClient vlm = new FakeVlmClient(true, List.of(new CloudVlmClient.VlmPage(1, "vlm 内容")));

        ParsedDocument doc = service(standardDisabled(), Optional.empty(), Optional.of(vlm))
                .parse(new byte[]{1}, new ParseConfig(false, false, false, false, false, false, true));

        assertThat(vlm.calls).isZero();
        assertThat(doc.warnings()).anyMatch(w -> w.contains("视觉模型兜底跳过"));
    }

    @Test
    @DisplayName("页数超限 → 44017，且不执行任何策略")
    void pageLimitFailsBeforeRouting() {
        properties.setMaxPages(2);
        when(detector.probe(any())).thenReturn(probe(3));

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> service(fake(
                (p, b) -> new PdfStrategyResult(PdfStrategyKind.STANDARD, List.of(), List.of()),
                PdfStrategyKind.STANDARD, true)).parse(new byte[]{1})))
                .isInstanceOf(com.minicoze.server.common.exception.BusinessException.class)
                .hasMessageContaining("页数超过上限");
    }

    @Test
    @DisplayName("开了 VLM 但未选模型 → 不调用，提示「未选择视觉模型」")
    void vlmWithoutSelectedModelIsSkipped() {
        properties.setEnabledStrategies(List.of("fast"));
        when(detector.probe(any())).thenReturn(new PdfProbe(1, List.of(), 0, 1, 0));
        FakeOcrClient ocr = new FakeOcrClient(true, List.of(new CloudOcrClient.OcrPage(1, "短", 0.5)), null);
        FakeVlmClient vlm = new FakeVlmClient(true, List.of(new CloudVlmClient.VlmPage(1, "vlm")));

        ParsedDocument doc = service(standardDisabled(), Optional.of(ocr), Optional.of(vlm))
                .parse(new byte[]{1}, new ParseConfig(false, false, false, false, false, true, true));

        assertThat(vlm.calls).isZero();
        assertThat(doc.warnings()).anyMatch(w -> w.contains("未选择视觉模型"));
    }

    @Test
    @DisplayName("选了模型 id → 以该 id 调用 VLM，strategy 记为 PRECISE")
    void vlmUsesSelectedModelId() {
        properties.setEnabledStrategies(List.of("fast"));
        // 第 1 页有长正文；第 2 页无文本，OCR 只识别出很短的文字 → 仍低于阈值，触发 VLM
        when(detector.probe(any())).thenReturn(new PdfProbe(2,
                List.of(DocBlock.paragraph("第一页正文内容足够长，超过阈值，不应该触发云端识别", 1)), 100, 0.5, 0));
        FakeOcrClient ocr = new FakeOcrClient(true, List.of(new CloudOcrClient.OcrPage(2, "短", 0.5)), null);
        FakeVlmClient vlm = new FakeVlmClient(true, List.of(new CloudVlmClient.VlmPage(2, "vlm 识别内容")));

        ParsedDocument doc = service(standardDisabled(), Optional.of(ocr), Optional.of(vlm))
                .parse(new byte[]{1},
                        new ParseConfig(false, false, false, false, false, true, true, 42L));

        assertThat(vlm.calls).isEqualTo(1);
        assertThat(vlm.modelIds).containsExactly(42L);
        assertThat(doc.strategy()).isEqualTo("PRECISE");
        assertThat(doc.blocks()).anyMatch(b -> b.text().contains("vlm 识别内容"));
    }

    private static PdfParserStrategy standardDisabled() {
        return fake((p, b) -> new PdfStrategyResult(PdfStrategyKind.STANDARD, List.of(), List.of()),
                PdfStrategyKind.STANDARD, false);
    }

    /** 假 OCR 客户端：记录调用页，可返回固定结果或抛异常 */
    private static final class FakeOcrClient implements CloudOcrClient {
        private final boolean available;
        private final List<OcrPage> result;
        private final RuntimeException failure;
        private final List<List<Integer>> receivedPages = new ArrayList<>();

        FakeOcrClient(boolean available, List<OcrPage> result, RuntimeException failure) {
            this.available = available;
            this.result = result;
            this.failure = failure;
        }

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public List<OcrPage> recognize(byte[] pdfBytes, List<Integer> pages) {
            receivedPages.add(pages);
            if (failure != null) {
                throw failure;
            }
            return result;
        }
    }

    /** 假 VLM 客户端：记录被调用的模型 id，便于验证「只认库级选择」 */
    private static final class FakeVlmClient implements CloudVlmClient {
        private final boolean available;
        private final List<VlmPage> result;
        private int calls;
        private final List<Long> modelIds = new ArrayList<>();

        FakeVlmClient(boolean available, List<VlmPage> result) {
            this.available = available;
            this.result = result;
        }

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public List<VlmPage> describe(byte[] pdfBytes, List<Integer> pages, Long modelConfigId) {
            calls++;
            modelIds.add(modelConfigId);
            return result;
        }
    }
}
package com.minicoze.server.knowledge.parser.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.knowledge.parser.BlockType;
import com.minicoze.server.knowledge.parser.DocBlock;
import com.minicoze.server.knowledge.parser.pdf.PdfTableClient.TableExtraction;
import com.minicoze.server.knowledge.parser.pdf.PdfTableClient.TablePage;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Standard 策略：候选页判定 + 表格块合并 + 页数上限（假客户端，不依赖 Python 服务）。 */
@DisplayName("PDF Standard 策略")
class StandardPdfStrategyTest {

    private final PdfParseProperties properties = new PdfParseProperties();

    /** 可编程假客户端：记录收到的页，返回预置结果 */
    private static final class FakeClient implements PdfTableClient {
        private final List<Integer> received = new ArrayList<>();
        private final TableExtraction result;
        private final boolean available;

        FakeClient(TableExtraction result, boolean available) {
            this.result = result;
            this.available = available;
        }

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public TableExtraction extract(byte[] pdfBytes, List<Integer> pages) {
            received.addAll(pages);
            return result;
        }
    }

    private static PdfProbe probe(List<DocBlock> blocks, int pages) {
        return new PdfProbe(pages, blocks, 100, 0, 0);
    }

    @Test
    @DisplayName("候选页：≥3 行带多空格/竖线/制表符才算表格页")
    void candidatePageHeuristic() {
        FakeClient client = new FakeClient(new TableExtraction(List.of(), List.of()), true);
        StandardPdfStrategy strategy = new StandardPdfStrategy(client, properties);

        List<DocBlock> tabular = List.of(DocBlock.paragraph(
                "名称      金额      备注\nA         10        无\nB         20        无", 1));
        assertThat(strategy.candidatePages(probe(tabular, 1))).containsExactly(1);

        List<DocBlock> prose = List.of(DocBlock.paragraph(
                "这是一段正常正文，没有分栏。\n第二行也是普通句子。", 1));
        assertThat(strategy.candidatePages(probe(prose, 1))).isEmpty();
    }

    @Test
    @DisplayName("识别出表格 → 追加 TABLE 块到该页原有块之后，且渲染为 GFM")
    void tableBlockAppendedAfterPageBlocks() {
        FakeClient client = new FakeClient(new TableExtraction(
                List.of(new TablePage(1, List.of(List.of("名称", "金额"), List.of("A|B", "10")))), List.of()), true);
        StandardPdfStrategy strategy = new StandardPdfStrategy(client, properties);
        List<DocBlock> blocks = List.of(
                DocBlock.paragraph("前言", 1),
                DocBlock.paragraph("名称   金额\nA      10", 1),
                DocBlock.paragraph("第二页正文", 2));

        PdfStrategyResult result = strategy.parse(probe(blocks, 2), new byte[]{1});

        assertThat(result.kind()).isEqualTo(PdfStrategyKind.STANDARD);
        assertThat(result.blocks()).hasSize(4);
        DocBlock table = result.blocks().get(2);
        assertThat(table.type()).isEqualTo(BlockType.TABLE);
        assertThat(table.page()).isEqualTo(1);
        assertThat(table.text())
                .contains("| 名称 | 金额 |")
                .contains("| --- | --- |")
                // 单元格里的竖线必须转义，否则会撑破表格
                .contains("A\\|B");
        // 第 2 页的块仍在第 1 页之后
        assertThat(result.blocks().get(3).text()).isEqualTo("第二页正文");
    }

    @Test
    @DisplayName("识别不到表格 → 保留原块 + warning，不判失败")
    void noTableKeepsBlocksWithWarning() {
        FakeClient client = new FakeClient(new TableExtraction(List.of(), List.of()), true);
        StandardPdfStrategy strategy = new StandardPdfStrategy(client, properties);
        List<DocBlock> blocks = List.of(DocBlock.paragraph("a    b\nc    d\ne    f", 1));

        PdfStrategyResult result = strategy.parse(probe(blocks, 1), new byte[]{1});

        assertThat(result.blocks()).isEqualTo(blocks);
        assertThat(result.warnings()).anyMatch(w -> w.contains("未识别出表格"));
    }

    @Test
    @DisplayName("候选页超过单次上限 → 只送上限内的页")
    void candidatePagesAreCapped() {
        properties.getTableService().setMaxPagesPerCall(1);
        FakeClient client = new FakeClient(new TableExtraction(
                List.of(new TablePage(1, List.of(List.of("a"), List.of("1")))), List.of()), true);
        StandardPdfStrategy strategy = new StandardPdfStrategy(client, properties);
        List<DocBlock> blocks = List.of(
                DocBlock.paragraph("a    b\nc    d\ne    f", 1),
                DocBlock.paragraph("a    b\nc    d\ne    f", 2));

        strategy.parse(probe(blocks, 2), new byte[]{1});

        assertThat(client.received).containsExactly(1);
    }

    @Test
    @DisplayName("整块都是表格行 → 移除该块并记 warning（避免同一内容进两次切片）")
    void duplicateTableTextIsRemoved() {
        FakeClient client = new FakeClient(new TableExtraction(
                List.of(new TablePage(1, List.of(List.of("Name", "Amount"), List.of("Alpha", "10")))), List.of()), true);
        StandardPdfStrategy strategy = new StandardPdfStrategy(client, properties);
        List<DocBlock> blocks = List.of(
                DocBlock.paragraph("Name    Amount\nAlpha   10", 1),   // 与表格完全重复
                DocBlock.paragraph("这是一段正文，不能被删", 1));

        PdfStrategyResult result = strategy.parse(probe(blocks, 1), new byte[]{1});

        assertThat(result.blocks()).hasSize(2);
        assertThat(result.blocks()).extracting(DocBlock::type)
                .containsExactly(BlockType.PARAGRAPH, BlockType.TABLE);
        assertThat(result.blocks().get(0).text()).contains("正文");
        assertThat(result.warnings()).anyMatch(w -> w.contains("已移除 1"));
    }

    @Test
    @DisplayName("块里只要混有正文就整块保留（宁可重复，不误删）")
    void mixedBlockIsKept() {
        FakeClient client = new FakeClient(new TableExtraction(
                List.of(new TablePage(1, List.of(List.of("Name", "Amount"), List.of("Alpha", "10")))), List.of()), true);
        StandardPdfStrategy strategy = new StandardPdfStrategy(client, properties);
        List<DocBlock> blocks = List.of(
                DocBlock.paragraph("Name    Amount\nAlpha   10\n以上是表格下方的正文说明", 1));

        PdfStrategyResult result = strategy.parse(probe(blocks, 1), new byte[]{1});

        assertThat(result.blocks()).hasSize(2);
        assertThat(result.blocks().get(0).type()).isEqualTo(BlockType.PARAGRAPH);
    }

    @Test
    @DisplayName("客户端不可用 / 无文本层 → supports=false，不会被路由到")
    void supportsRequiresAvailableClientAndText() {
        FakeClient down = new FakeClient(new TableExtraction(List.of(), List.of()), false);
        assertThat(new StandardPdfStrategy(down, properties)
                .supports(probe(List.of(DocBlock.paragraph("a    b\nc    d\ne    f", 1)), 1)))
                .isFalse();

        FakeClient up = new FakeClient(new TableExtraction(List.of(), List.of()), true);
        assertThat(new StandardPdfStrategy(up, properties)
                .supports(new PdfProbe(1, List.of(), 0, 1, 0)))
                .isFalse();
    }
}
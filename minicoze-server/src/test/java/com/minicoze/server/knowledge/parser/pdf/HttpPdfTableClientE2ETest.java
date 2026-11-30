package com.minicoze.server.knowledge.parser.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.config.InternalTokenProperties;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Java → Python 表格服务的真实 HTTP 契约测试（opt-in）。
 *
 * <p>默认不跑：需要先启动 {@code minicoze-ai}（装了 pdfplumber）并设置
 * {@code PARSE_HTTP_E2E=true}、{@code AGENT_INTERNAL_TOKEN}；可选
 * {@code PARSE_TABLE_BASE_URL} 覆盖地址。普通 CI 不受影响。
 */
@EnabledIfEnvironmentVariable(named = "PARSE_HTTP_E2E", matches = "true")
@DisplayName("Java→Python 表格服务 HTTP 契约（需要本地 ai-service）")
class HttpPdfTableClientE2ETest {

    @Test
    @DisplayName("真实 HTTP：2×2 表格能识别出来")
    void extractsTableOverHttp() throws IOException {
        PdfParseProperties properties = new PdfParseProperties();
        properties.getTableService().setBaseUrl(
                System.getenv().getOrDefault("PARSE_TABLE_BASE_URL", "http://127.0.0.1:8000"));

        InternalTokenProperties token = new InternalTokenProperties();
        token.setToken(System.getenv("AGENT_INTERNAL_TOKEN"));

        HttpPdfTableClient client = new HttpPdfTableClient(properties, token);
        PdfTableClient.TableExtraction result = client.extract(tablePdf(), List.of(1));

        assertThat(result.tables()).hasSize(1);
        assertThat(result.tables().get(0).page()).isEqualTo(1);
        assertThat(result.tables().get(0).rows())
                .containsExactly(List.of("Name", "Amount"), List.of("Alpha", "10"));
    }

    /** 手工画一个 2×2 线框表：pdfplumber 靠矩形/线条识别表格 */
    private static byte[] tablePdf() throws IOException {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(new PDRectangle(300, 300));
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.setLineWidth(0.5f);
                stream.addRect(40, 40, 220, 100);
                stream.stroke();
                stream.moveTo(40, 90);
                stream.lineTo(260, 90);
                stream.stroke();
                stream.moveTo(150, 40);
                stream.lineTo(150, 140);
                stream.stroke();
            }
            writeText(document, page, 55, 110, "Name");
            writeText(document, page, 160, 110, "Amount");
            writeText(document, page, 55, 60, "Alpha");
            writeText(document, page, 160, 60, "10");
            document.save(out);
            return out.toByteArray();
        }
    }

    private static void writeText(PDDocument document, PDPage page, float x, float y, String text)
            throws IOException {
        try (PDPageContentStream stream = new PDPageContentStream(
                document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            stream.beginText();
            stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
            stream.newLineAtOffset(x, y);
            stream.showText(text);
            stream.endText();
        }
    }
}
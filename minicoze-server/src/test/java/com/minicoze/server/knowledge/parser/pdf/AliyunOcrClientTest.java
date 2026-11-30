package com.minicoze.server.knowledge.parser.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** 阿里云 OCR：可用性判定（无网络）+ 可选的真实单页冒烟。 */
@DisplayName("阿里云 OCR 客户端")
class AliyunOcrClientTest {

    private static AliyunOcrClient client(PdfParseProperties properties) {
        return new AliyunOcrClient(properties, new ObjectMapper());
    }

    @Test
    @DisplayName("缺省（关闭/无 Key）→ available=false，不会被路由调用")
    void unavailableByDefault() {
        assertThat(client(new PdfParseProperties()).available()).isFalse();
    }

    @Test
    @DisplayName("开关 + AK/SK 齐全才算可用；缺 Secret 仍不可用")
    void availableRequiresSwitchAndKeys() {
        PdfParseProperties properties = new PdfParseProperties();
        properties.getOcr().setEnabled(true);
        properties.getOcr().setAccessKeyId("ak");
        properties.getOcr().setAccessKeySecret("sk");
        assertThat(client(properties).available()).isTrue();

        properties.getOcr().setAccessKeySecret(" ");
        assertThat(client(properties).available()).isFalse();

        properties.getOcr().setAccessKeySecret("sk");
        properties.getOcr().setEnabled(false);
        assertThat(client(properties).available()).isFalse();
    }

    @Test
    @DisplayName("空页列表 → 不发任何请求")
    void emptyPagesShortCircuits() {
        PdfParseProperties properties = new PdfParseProperties();
        properties.getOcr().setEnabled(true);
        properties.getOcr().setAccessKeyId("ak");
        properties.getOcr().setAccessKeySecret("sk");
        assertThat(client(properties).recognize(new byte[]{1}, List.of())).isEmpty();
    }

    /**
     * 真实调用冒烟（opt-in）：需要设置 {@code ALIYUN_OCR_SMOKE=true} 且环境变量里有
     * {@code ALIYUN_OCR_ACCESS_KEY_ID/SECRET}；每次跑消耗 1 页 OCR 额度。
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "ALIYUN_OCR_SMOKE", matches = "true")
    @DisplayName("真实单页 OCR：能识别出渲染后的文字")
    void realSinglePageSmoke() throws IOException {
        PdfParseProperties properties = new PdfParseProperties();
        properties.getOcr().setEnabled(true);
        properties.getOcr().setAccessKeyId(System.getenv("ALIYUN_OCR_ACCESS_KEY_ID"));
        properties.getOcr().setAccessKeySecret(System.getenv("ALIYUN_OCR_ACCESS_KEY_SECRET"));

        List<CloudOcrClient.OcrPage> pages = client(properties).recognize(textPdf(), List.of(1));

        assertThat(pages).hasSize(1);
        assertThat(pages.get(0).text().replaceAll("\\s+", " ")).contains("Hello OCR");
    }

    private static byte[] textPdf() throws IOException {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 24);
                stream.newLineAtOffset(60, 700);
                stream.showText("Hello OCR 12345");
                stream.endText();
            }
            document.save(out);
            return out.toByteArray();
        }
    }
}
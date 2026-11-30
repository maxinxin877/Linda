package com.minicoze.server.knowledge.parser.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import com.minicoze.server.modelmanagement.service.ModelConfigService;
import com.minicoze.server.modelmanagement.vo.ModelConfigPageVO;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 视觉模型真实调用冒烟（opt-in，消耗 token）。
 *
 * <p>运行方式：设置 {@code VLM_SMOKE=true} 后执行本测试；会从模型管理取第一条可用 vision 模型，
 * 渲染一页 PDF 并调用上游，验证「模型管理取凭据 → RAG 侧多模态请求 → 取回文本」这条链路。
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "VLM_SMOKE", matches = "true")
@DisplayName("视觉模型真实冒烟（需要 vision 模型与额度）")
class ModelVlmSmokeTest {

    @Autowired
    private ModelVlmClient client;

    @Autowired
    private ModelConfigService modelConfigService;

    @Test
    @DisplayName("单页 PDF：能拿到模型输出的文本")
    void describeOnePage() throws IOException {
        ModelConfigPageVO page = modelConfigService.list(
                null, null, null, true, "vision", 1, 10, null);
        assertThat(page).isNotNull();
        assertThat(page.list()).isNotEmpty();
        Long modelId = Long.parseLong(page.list().get(0).id());

        List<CloudVlmClient.VlmPage> pages = client.describe(textPdf(), List.of(1), modelId);

        assertThat(pages).isNotEmpty();
        assertThat(pages.get(0).text()).isNotBlank();
        System.out.println("[VLM-SMOKE] modelId=" + modelId + " chars=" + pages.get(0).text().length());
    }

    private static byte[] textPdf() throws IOException {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 18);
                stream.newLineAtOffset(60, 700);
                stream.showText("Hello VLM 12345");
                stream.endText();
            }
            document.save(out);
            return out.toByteArray();
        }
    }
}
package com.minicoze.server.knowledge.support;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.model.BusinessException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 魔数校验：扩展名只查后缀等于没查，改个后缀就能把二进制塞进知识库。
 *
 * <p>🔴 这类文件过去会一路走完索引并置 READY —— 解析时被当文本解码成乱码，
 * 检索命中了但答非所问，而且没有任何报错。
 */
@DisplayName("文件魔数校验")
class FileSignatureValidatorTest {

    @Test
    @DisplayName("PDF 魔数 → 通过")
    void pdfPasses() {
        byte[] pdf = "%PDF-1.7\nbody".getBytes(StandardCharsets.ISO_8859_1);

        assertThatCode(() -> FileSignatureValidator.validate(pdf, "pdf")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("docx 魔数（zip）→ 通过")
    void docxPasses() {
        byte[] docx = new byte[]{'P', 'K', 3, 4, 0, 0, 0, 0};

        assertThatCode(() -> FileSignatureValidator.validate(docx, "docx")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("doc 魔数（OLE2）→ 通过")
    void docPasses() {
        byte[] doc = new byte[]{(byte) 0xD0, (byte) 0xCF, (byte) 0x11, (byte) 0xE0,
                (byte) 0xA1, (byte) 0xB1, (byte) 0x1A, (byte) 0xE1};

        assertThatCode(() -> FileSignatureValidator.validate(doc, "doc")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("PDF 改名成 .md → 拒绝")
    void pdfRenamedToMdRejected() {
        byte[] pdf = "%PDF-1.7\n%âãÏÓ".getBytes(StandardCharsets.ISO_8859_1);

        assertThatThrownBy(() -> FileSignatureValidator.validate(pdf, "md"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不符");
    }

    @Test
    @DisplayName("zip（docx 改名成 .txt）→ 拒绝")
    void zipRenamedToTxtRejected() {
        byte[] zip = new byte[]{'P', 'K', 3, 4, 0, 0, 0, 0, 8, 0};

        assertThatThrownBy(() -> FileSignatureValidator.validate(zip, "txt"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不符");
    }

    @Test
    @DisplayName("内容不是 PDF 却叫 .pdf → 拒绝")
    void pdfRenamedToPdfFailsByHeadMismatch() {
        byte[] notPdf = "not a pdf at all".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> FileSignatureValidator.validate(notPdf, "pdf"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不符");
    }

    @Test
    @DisplayName("GB18030 中文文本 → 通过（不能误杀存量中文文档）")
    void gb18030TextPasses() {
        byte[] gbk = "退货政策：30 天内可退".getBytes(Charset.forName("GB18030"));

        assertThatCode(() -> FileSignatureValidator.validate(gbk, "txt")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("普通中文/英文文本 → 通过")
    void plainTextPasses() {
        byte[] text = "退货政策：30 天内可退\n换货需带原包装".getBytes(StandardCharsets.UTF_8);

        assertThatCode(() -> FileSignatureValidator.validate(text, "md")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("含 NUL 字节的二进制 → 拒绝")
    void binaryWithNulRejected() {
        byte[] binary = new byte[]{'a', 0, 'b', 1, 2, 3};

        assertThatThrownBy(() -> FileSignatureValidator.validate(binary, "txt"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("空文件 → 拒绝")
    void emptyRejected() {
        assertThatThrownBy(() -> FileSignatureValidator.validate(new byte[0], "md"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("不支持的类型 → 拒绝")
    void unsupportedTypeRejected() {
        assertThatThrownBy(() -> FileSignatureValidator.validate("x".getBytes(StandardCharsets.UTF_8), "png"))
                .isInstanceOf(BusinessException.class);
    }
}

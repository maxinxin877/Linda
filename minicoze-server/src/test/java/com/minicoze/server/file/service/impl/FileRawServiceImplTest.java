package com.minicoze.server.file.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.mapper.FileMapper;
import com.minicoze.server.file.vo.FileRawContent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 文件原始内容服务单测。
 *
 * <p>关注两件事：
 * <ul>
 *   <li>哪些类型允许 inline（浏览器内嵌渲染）、哪些必须 attachment（下载）</li>
 *   <li>SVG 的 Content-Type 必须是 application/octet-stream，不能是 image/svg+xml
 *       —— 否则同源 iframe 里能被当文档渲染，触发存储型 XSS</li>
 * </ul>
 */
@DisplayName("文件原始内容服务")
class FileRawServiceImplTest {

    private final FileMapper fileMapper = mock(FileMapper.class);

    private FileRawServiceImpl service() {
        return new FileRawServiceImpl(fileMapper);
    }

    private void givenFile(String name) {
        FileEntity f = new FileEntity();
        f.setId(1L);
        f.setFileName(name);
        f.setFileUrl("https://oss.example.com/file/20260101000000/uuid." + extension(name));
        f.setMimeType("application/octet-stream");
        f.setFileSize(100L);
        when(fileMapper.selectById(1L)).thenReturn(f);
    }

    private static String extension(String fileName) {
        int idx = fileName.lastIndexOf('.');
        return idx < 0 ? "" : fileName.substring(idx + 1);
    }

    @Test
    @DisplayName("文件不存在 → 40400")
    void fileNotFoundThrows() {
        when(fileMapper.selectById(1L)).thenReturn(null);

        assertThatThrownBy(() -> service().raw(1L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("PDF → inline + application/pdf")
    void pdfIsInline() {
        givenFile("a.pdf");

        FileRawContent c = service().raw(1L);

        assertThat(c.isInline()).isTrue();
        assertThat(c.getContentType()).isEqualTo("application/pdf");
    }

    @Test
    @DisplayName("PNG → inline + image/png")
    void pngIsInline() {
        givenFile("a.png");

        FileRawContent c = service().raw(1L);

        assertThat(c.isInline()).isTrue();
        assertThat(c.getContentType()).isEqualTo("image/png");
    }

    @Test
    @DisplayName("TXT → inline + text/plain")
    void txtIsInline() {
        givenFile("a.txt");

        FileRawContent c = service().raw(1L);

        assertThat(c.isInline()).isTrue();
        assertThat(c.getContentType()).contains("text/plain");
    }

    @Test
    @DisplayName("DOCX → attachment（浏览器不能原生渲染 OOXML）")
    void docxIsDownload() {
        givenFile("a.docx");

        FileRawContent c = service().raw(1L);

        assertThat(c.isInline()).isFalse();
        assertThat(c.getContentType()).contains("wordprocessingml");
    }

    @Test
    @DisplayName("SVG → attachment，且 Content-Type 不是 image/svg+xml（防存储型 XSS）")
    void svgIsDownloadAndNotRenderableType() {
        givenFile("a.svg");

        FileRawContent c = service().raw(1L);

        assertThat(c.isInline()).isFalse();
        // 关键：不能让浏览器把它当 SVG 解析，否则同源 iframe 内会执行脚本
        assertThat(c.getContentType()).isEqualTo("application/octet-stream");
        assertThat(c.getContentType()).isNotEqualTo("image/svg+xml");
    }

    @Test
    @DisplayName("未知扩展名 → attachment + octet-stream")
    void unknownExtensionIsDownload() {
        givenFile("a.bin");

        FileRawContent c = service().raw(1L);

        assertThat(c.isInline()).isFalse();
        assertThat(c.getContentType()).isEqualTo("application/octet-stream");
    }

    @Test
    @DisplayName("大写扩展名也能识别")
    void extensionIsCaseInsensitive() {
        givenFile("A.PDF");

        FileRawContent c = service().raw(1L);

        assertThat(c.isInline()).isTrue();
        assertThat(c.getContentType()).isEqualTo("application/pdf");
    }
}

package com.minicoze.server.file.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.document.DocumentTextParser;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.storage.OssObjectReader;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.mapper.FileMapper;
import com.minicoze.server.file.vo.FilePreviewVO;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 文件预览服务单测。
 *
 * <p>覆盖三类语义：
 * <ul>
 *   <li>文件不存在 → 40400（唯一会抛错的场景）</li>
 *   <li>格式不在白名单 → binary，且<b>不请求 OSS</b>（省一次网络往返）</li>
 *   <li>解析失败 / 无文字层 / 正文超长 → 用数据表达，不抛异常</li>
 * </ul>
 */
@DisplayName("文件预览服务")
class FilePreviewServiceImplTest {

    private final FileMapper fileMapper = mock(FileMapper.class);
    private final OssObjectReader ossObjectReader = mock(OssObjectReader.class);
    private final DocumentTextParser documentTextParser = mock(DocumentTextParser.class);

    private FilePreviewServiceImpl service() {
        return new FilePreviewServiceImpl(fileMapper, ossObjectReader, documentTextParser);
    }

    private FileEntity file(String name, String url) {
        FileEntity f = new FileEntity();
        f.setId(1L);
        f.setFileName(name);
        f.setFileUrl(url);
        f.setMimeType("application/octet-stream");
        f.setFileSize(100L);
        return f;
    }

    @Test
    @DisplayName("文件不存在 → 40400")
    void fileNotFoundThrows() {
        when(fileMapper.selectById(1L)).thenReturn(null);

        assertThatThrownBy(() -> service().preview(1L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("格式不在白名单 → binary，且不读 OSS")
    void unsupportedExtensionSkipsOss() {
        when(fileMapper.selectById(1L)).thenReturn(file("archive.zip", "https://oss/x.zip"));

        FilePreviewVO vo = service().preview(1L);

        assertThat(vo.previewType()).isEqualTo(FilePreviewVO.PREVIEW_TYPE_BINARY);
        assertThat(vo.reason()).isNotBlank();
        verify(ossObjectReader, never()).read(anyString());
        verify(documentTextParser, never()).parse(any(), anyString());
    }

    @Test
    @DisplayName("解析出正文 → text，带字符数与页数")
    void parsedTextReturnsText() {
        when(fileMapper.selectById(1L)).thenReturn(file("a.pdf", "https://oss/a.pdf"));
        when(ossObjectReader.read("https://oss/a.pdf")).thenReturn("%PDF-".getBytes(StandardCharsets.UTF_8));
        when(documentTextParser.parse(any(), anyString()))
                .thenReturn(new DocumentTextParser.ParsedText("hello world", 3));

        FilePreviewVO vo = service().preview(1L);

        assertThat(vo.previewType()).isEqualTo(FilePreviewVO.PREVIEW_TYPE_TEXT);
        assertThat(vo.text()).isEqualTo("hello world");
        assertThat(vo.charCount()).isEqualTo(11);
        assertThat(vo.pageCount()).isEqualTo(3);
        assertThat(vo.truncated()).isFalse();
    }

    @Test
    @DisplayName("只有空白字符 → empty（扫描件 PDF），不是 text")
    void blankTextIsEmpty() {
        when(fileMapper.selectById(1L)).thenReturn(file("scan.pdf", "https://oss/scan.pdf"));
        when(ossObjectReader.read(anyString())).thenReturn(new byte[]{1, 2, 3});
        // PDFBox 对没有文本对象的页会返回换行符
        when(documentTextParser.parse(any(), anyString()))
                .thenReturn(new DocumentTextParser.ParsedText("\r\n", 1));

        FilePreviewVO vo = service().preview(1L);

        assertThat(vo.previewType()).isEqualTo(FilePreviewVO.PREVIEW_TYPE_EMPTY);
        assertThat(vo.charCount()).isZero();
        assertThat(vo.reason()).contains("没有可提取的文字层");
    }

    @Test
    @DisplayName("OSS 读取失败 → binary，不抛异常")
    void ossReadFailureBecomesBinary() {
        when(fileMapper.selectById(1L)).thenReturn(file("a.pdf", "https://oss/a.pdf"));
        when(ossObjectReader.read(anyString()))
                .thenThrow(new BusinessException(50000, "对象不存在"));

        FilePreviewVO vo = service().preview(1L);

        assertThat(vo.previewType()).isEqualTo(FilePreviewVO.PREVIEW_TYPE_BINARY);
        assertThat(vo.reason()).contains("无法读取文件内容");
    }

    @Test
    @DisplayName("解析失败 → binary，不抛异常")
    void parseFailureBecomesBinary() {
        when(fileMapper.selectById(1L)).thenReturn(file("a.txt", "https://oss/a.txt"));
        when(ossObjectReader.read(anyString())).thenReturn(new byte[]{0, 1});
        when(documentTextParser.parse(any(), anyString()))
                .thenThrow(new BusinessException(50000, "内容与扩展名不符"));

        FilePreviewVO vo = service().preview(1L);

        assertThat(vo.previewType()).isEqualTo(FilePreviewVO.PREVIEW_TYPE_BINARY);
        assertThat(vo.reason()).contains("无法解析文件内容");
    }
}

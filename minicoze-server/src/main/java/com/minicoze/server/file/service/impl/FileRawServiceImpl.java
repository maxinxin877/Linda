package com.minicoze.server.file.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.mapper.FileMapper;
import com.minicoze.server.file.service.FileRawService;
import com.minicoze.server.file.vo.FileRawContent;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 文件原始内容实现：决定「用什么 Content-Type、要不要 inline」。
 *
 * <p>字节本身由 Controller 直接从 {@code OssObjectReader} 流式取，
 * 不经过本服务 —— 避免大文件在内存里落一整份。
 */
@Service
public class FileRawServiceImpl implements FileRawService {

    /**
     * 可内嵌渲染的类型 → 响应 Content-Type。
     *
     * <p>🔴 <b>刻意不含 svg</b>：SVG 是 XML，可以内嵌 {@code <script>}。
     * 本端点与前端同源（都在 {@code /api} 下），浏览器直接渲染 SVG 等于让上传的
     * SVG 在应用域名下执行脚本 —— 存储型 XSS。SVG 一律走下载。
     *
     * <p>同理不含 html / xml / xhtml。
     */
    private static final Map<String, String> INLINE_CONTENT_TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("bmp", "image/bmp"),
            Map.entry("webp", "image/webp"),
            Map.entry("avif", "image/avif"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("txt", "text/plain; charset=utf-8"),
            Map.entry("md", "text/plain; charset=utf-8"),
            Map.entry("csv", "text/plain; charset=utf-8"),
            Map.entry("json", "application/json"));

    /**
     * 明确需要下载的扩展名 → Content-Type。
     *
     * <p>不在内嵌白名单、又不在这张表里的，走 {@code application/octet-stream}
     * + attachment（浏览器一律下载）。
     */
    private static final Map<String, String> DOWNLOAD_CONTENT_TYPES = Map.ofEntries(
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("doc", "application/msword"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry("ppt", "application/vnd.ms-powerpoint"),
            Map.entry("zip", "application/zip"),
            Map.entry("gz", "application/gzip"),
            Map.entry("tar", "application/x-tar"),
            Map.entry("rar", "application/vnd.rar"),
            Map.entry("7z", "application/x-7z-compressed"));

    /**
     * SVG 专用 Content-Type。
     *
     * <p>🔴 <b>必须是 octet-stream，不能是 image/svg+xml</b>：
     * {@code Content-Disposition: attachment} 只对「顶层导航」生效，浏览器在
     * {@code <iframe>} 里会忽略它。若 Content-Type 是 image/svg+xml，
     * 攻击者只要构造一个
     * {@code <iframe src="/api/upload/files/{id}/raw">} 就能让 SVG 在本应用的
     * 同源上下文里被当作文档渲染，里面的 <script> 就会执行 —— 存储型 XSS。
     *
     * <p>改成 octet-stream 后，浏览器无论在 iframe 还是顶层都只会把它当
     * 未知二进制，不会做 XML/SVG 解析，脚本无从执行。
     */
    private static final String SVG_CONTENT_TYPE = "application/octet-stream";

    private final FileMapper fileMapper;

    public FileRawServiceImpl(FileMapper fileMapper) {
        this.fileMapper = fileMapper;
    }

    @Override
    public FileRawContent raw(Long fileId) {
        FileEntity file = fileMapper.selectById(fileId);
        if (file == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文件不存在：" + fileId);
        }
        String ext = extension(file.getFileName());

        FileRawContent content = new FileRawContent();
        content.setFileId(String.valueOf(file.getId()));
        content.setFileName(file.getFileName());
        content.setFileType(ext);

        String inlineType = INLINE_CONTENT_TYPES.get(ext);
        if (inlineType != null) {
            content.setContentType(inlineType);
            content.setInline(true);
        } else if ("svg".equals(ext)) {
            // SVG 单独处理：Content-Type 不能是 image/svg+xml，理由见 SVG_CONTENT_TYPE
            content.setContentType(SVG_CONTENT_TYPE);
            content.setInline(false);
        } else {
            content.setContentType(DOWNLOAD_CONTENT_TYPES.getOrDefault(ext, "application/octet-stream"));
            content.setInline(false);
        }
        return content;
    }

    /** 取小写扩展名（不含点）；无扩展名返回空串 */
    private static String extension(String fileName) {
        if (fileName == null) {
            return "";
        }
        int idx = fileName.lastIndexOf('.');
        if (idx < 0 || idx == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(idx + 1).toLowerCase(Locale.ROOT);
    }
}

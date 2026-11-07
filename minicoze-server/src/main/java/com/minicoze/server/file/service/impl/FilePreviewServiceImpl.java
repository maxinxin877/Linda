package com.minicoze.server.file.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.document.DocumentTextParser;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.storage.OssObjectReader;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.mapper.FileMapper;
import com.minicoze.server.file.service.FilePreviewService;
import com.minicoze.server.file.vo.FilePreviewVO;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 文件预览实现：OSS 取字节 → {@link DocumentTextParser} 提取正文。
 *
 * <p>复用既有能力，不引新依赖：解析器（PDFBox + POI）与 OSS 直读器都是项目里
 * 已被验证过的组件，前者原先在 knowledge 模块、后者也是 —— 两者现居
 * {@code common.document} / {@code common.storage}，file 与 knowledge 共用。
 *
 * <p>⚠️ <b>不做 owner 隔离</b>（详见 {@link FilePreviewVO} 的说明与债务标记）。
 */
@Service
public class FilePreviewServiceImpl implements FilePreviewService {

    private static final Logger log = LoggerFactory.getLogger(FilePreviewServiceImpl.class);

    /** 可提取正文的扩展名 —— 与 DocumentTextParser 支持的类型一致 */
    private static final Set<String> TEXT_EXTRACTABLE = Set.of("pdf", "docx", "doc", "md", "txt");

    /** 正文上限：超过则截断。预览响应体进 JSON，超大会拖慢接口 */
    private static final int MAX_TEXT_CHARS = 200 * 1024;

    private final FileMapper fileMapper;
    private final OssObjectReader ossObjectReader;
    private final DocumentTextParser documentTextParser;

    public FilePreviewServiceImpl(FileMapper fileMapper,
                                  OssObjectReader ossObjectReader,
                                  DocumentTextParser documentTextParser) {
        this.fileMapper = fileMapper;
        this.ossObjectReader = ossObjectReader;
        this.documentTextParser = documentTextParser;
    }

    @Override
    public FilePreviewVO preview(Long fileId) {
        FileEntity file = fileMapper.selectById(fileId);
        if (file == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文件不存在：" + fileId);
        }
        String ext = extension(file.getFileName());
        FilePreviewVO base = new FilePreviewVO(
                String.valueOf(file.getId()),
                file.getFileName(),
                ext,
                file.getMimeType(),
                file.getFileSize(),
                FilePreviewVO.PREVIEW_TYPE_BINARY,
                "",
                0,
                0,
                false,
                null);

        // 白名单外的格式直接返回 binary —— 不发 OSS 请求，省一次网络往返和内存
        if (!TEXT_EXTRACTABLE.contains(ext)) {
            return withReason(base, "该格式暂不支持提取正文，可下载后用本地软件打开");
        }

        byte[] bytes;
        try {
            bytes = ossObjectReader.read(file.getFileUrl());
        } catch (BusinessException e) {
            // 读取失败（对象已删 / 非本桶 / 私有桶凭据错）—— 当成「无法预览」而不是接口错误
            log.warn("[file] 预览读取失败 fileId={} ext={} reason={}", fileId, ext, e.getMessage());
            return withReason(base, "无法读取文件内容：" + e.getMessage());
        } catch (RuntimeException e) {
            log.warn("[file] 预览读取异常 fileId={} ext={}", fileId, ext, e);
            return withReason(base, "无法读取文件内容");
        }

        DocumentTextParser.ParsedText parsed;
        try {
            parsed = documentTextParser.parse(bytes, ext);
        } catch (BusinessException e) {
            // 内容与扩展名不符 / 解析器报错 —— 同样当成「无法预览」
            log.warn("[file] 预览解析失败 fileId={} ext={} reason={}", fileId, ext, e.getMessage());
            return withReason(base, "无法解析文件内容：" + e.getMessage());
        } catch (RuntimeException e) {
            log.warn("[file] 预览解析异常 fileId={} ext={}", fileId, ext, e);
            return withReason(base, "无法解析文件内容");
        }

        String text = parsed.text() == null ? "" : parsed.text();
        int charCount = text.length();
        // 只有空白字符 → 视为无文字层（扫描件 / 纯图片 PDF）。
        // PDFBox 对没有文本对象的页会返回换行符，不判空白就会误报成「有正文」。
        if (text.isBlank()) {
            return new FilePreviewVO(
                    base.fileId(), base.fileName(), base.fileType(), base.mimeType(), base.fileSize(),
                    FilePreviewVO.PREVIEW_TYPE_EMPTY, "", parsed.pageCount(), 0, false,
                    "这份文件没有可提取的文字层（可能是扫描件或纯图片文档），请在原文预览中查看");
        }

        boolean truncated = charCount > MAX_TEXT_CHARS;
        String body = truncated ? text.substring(0, MAX_TEXT_CHARS) : text;
        String reason = truncated
                ? "正文超过 " + (MAX_TEXT_CHARS / 1024) + "KB，已截断，请下载查看完整内容"
                : null;

        return new FilePreviewVO(
                base.fileId(), base.fileName(), base.fileType(), base.mimeType(), base.fileSize(),
                FilePreviewVO.PREVIEW_TYPE_TEXT, body, parsed.pageCount(), charCount, truncated, reason);
    }

    private static FilePreviewVO withReason(FilePreviewVO base, String reason) {
        return new FilePreviewVO(
                base.fileId(), base.fileName(), base.fileType(), base.mimeType(), base.fileSize(),
                FilePreviewVO.PREVIEW_TYPE_BINARY, "", base.pageCount(), base.charCount(), false, reason);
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

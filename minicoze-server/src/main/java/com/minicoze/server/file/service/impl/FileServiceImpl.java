package com.minicoze.server.file.service.impl;

import com.aliyun.oss.OSS;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.document.FileSignatureValidator;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.storage.OssObjectReader;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.mapper.FileMapper;
import com.minicoze.server.file.service.FileService;
import com.minicoze.server.security.CurrentUserHolder;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * 文件服务实现。
 *
 * <p>改造要点（详见 docs/49）：
 * - 通道枚举校验：{@code type} 曾直接拼进 OSS 路径，传 {@code ../../../evil} 能打到 500
 * - 扩展名 + 魔数双校验：改造前上传 {@code .exe} 直接成功
 * - 写入上传者：{@code sys_file.uploader_id} 字段一直存在却从未写入，导致列表查全表
 * - 删除先清 OSS：改造前只删库，对象永久留在桶里
 */
@Service
public class FileServiceImpl implements FileService {

    private static final Logger log = LoggerFactory.getLogger(FileServiceImpl.class);

    /** 通道 → 允许的扩展名。扩展名一律小写、不带点 */
    private static final Map<String, Set<String>> TYPE_EXTENSIONS = Map.of(
            TYPE_IMAGE, Set.of("png", "jpg", "jpeg", "gif", "webp"),
            TYPE_AVATAR, Set.of("png", "jpg", "jpeg", "webp"),
            TYPE_FILE, Set.of(
                    // 文档
                    "pdf", "doc", "docx", "md", "txt", "csv",
                    // Office 家族（xlsx/pptx 与 docx 同为 ZIP 头）
                    "xls", "xlsx", "ppt", "pptx",
                    // 图片
                    "png", "jpg", "jpeg", "gif", "webp",
                    // 压缩包
                    "zip"));

    /** 路径前缀格式：yyyy/MM/dd。改造前是 yyyyMMddHHmmss，同一秒的文件全挤在一个目录 */
    private static final DateTimeFormatter PATH_DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    /**
     * 魔数嗅探读取的字节数。
     *
     * <p>为什么是 8000：{@code FileSignatureValidator} 的文本判定只看前 SNIFF_LENGTH 字节，
     * 读得比它少会让文本文件被误判。
     */
    private static final int SNIFF_LENGTH = 8000;

    private final OSS ossClient;
    private final FileMapper fileMapper;
    private final OssObjectReader ossObjectReader;

    @Value("${aliyun.oss.bucket}")
    private String bucketName;

    @Value("${aliyun.oss.endpoint}")
    private String endpoint;

    public FileServiceImpl(OSS ossClient, FileMapper fileMapper, OssObjectReader ossObjectReader) {
        this.ossClient = ossClient;
        this.fileMapper = fileMapper;
        this.ossObjectReader = ossObjectReader;
    }

    @Override
    public FileEntity uploadFile(MultipartFile file, String type) {
        String safeType = requireSafeType(type);
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "文件内容为空");
        }

        String originalFilename = file.getOriginalFilename();
        String extension = extensionOf(originalFilename);
        requireAllowedExtension(safeType, extension);

        byte[] head = readHead(file);
        // 可执行文件优先拦：即便扩展名在白名单里（例如有人把 exe 改名成 .txt），也要拒掉
        if (FileSignatureValidator.looksExecutable(head)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "不允许上传可执行文件");
        }
        // 扩展名与内容是否相符
        FileSignatureValidator.validate(head, extension);

        String newFileName = UUID.randomUUID().toString().replace("-", "") + "." + extension;
        String objectName = safeType + "/" + PATH_DATE.format(LocalDate.now()) + "/" + newFileName;
        uploadObject(objectName, file);
        String fileUrl = "https://" + bucketName + "." + endpoint.replace("https://", "") + "/" + objectName;

        FileEntity entity = new FileEntity();
        entity.setFileName(originalFilename);
        entity.setFileUrl(fileUrl);
        entity.setFileSize(file.getSize());
        entity.setFileType(safeType);
        entity.setMimeType(file.getContentType());
        entity.setUploaderId(String.valueOf(CurrentUserHolder.requireUserId()));
        try {
            fileMapper.insert(entity);
        } catch (RuntimeException e) {
            // 库没写进去，OSS 上刚传的那份就是孤儿，就地清掉。
            // 反过来的顺序（先入库后传）需要回滚占位行，两者都要补偿，这里选补偿点更少的一种。
            ossObjectReader.deleteQuietly(fileUrl);
            throw e;
        }
        return entity;
    }

    @Override
    public List<FileEntity> listVisible(Long userId) {
        return fileMapper.selectVisibleTo(String.valueOf(userId));
    }

    @Override
    public void deleteFile(Long id, Long userId) {
        FileEntity entity = findVisible(id, userId);
        if (entity == null) {
            return; // 幂等：不存在或无权访问都不报错，避免暴露存在性
        }
        // 先删 OSS 再删库：反过来的话 OSS 删除失败就永远留下孤儿，
        // 而库里已经没有记录，再没人知道该删哪个对象。
        ossObjectReader.deleteQuietly(entity.getFileUrl());
        fileMapper.deleteById(id);
    }

    @Override
    public FileEntity findVisible(Long id, Long userId) {
        if (id == null) {
            return null;
        }
        FileEntity entity = fileMapper.selectById(id);
        if (entity == null) {
            return null;
        }
        if (userId == null || isVisibleTo(entity, userId)) {
            return entity;
        }
        return null;
    }

    /** 可见性：本人上传的，或历史遗留（uploader_id 为空 / "0"，视为全员共享） */
    private static boolean isVisibleTo(FileEntity entity, Long userId) {
        String owner = entity.getUploaderId();
        if (owner == null || owner.isBlank() || "0".equals(owner)) {
            return true;
        }
        return owner.equals(String.valueOf(userId));
    }

    /**
     * 通道白名单。
     *
     * <p>改造前 type 是任意字符串且直接拼进 OSS 路径，{@code ../../../evil} 会打到 500。
     */
    private static String requireSafeType(String type) {
        String value = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
        if (!TYPE_EXTENSIONS.containsKey(value)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "不支持的上传类型：" + type);
        }
        return value;
    }

    private static void requireAllowedExtension(String type, String extension) {
        Set<String> allowed = TYPE_EXTENSIONS.get(type);
        if (extension.isEmpty() || !allowed.contains(extension)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "不支持的文件格式：." + extension + "（" + type + " 通道允许：" + String.join("/", allowed) + "）");
        }
    }

    /** 取小写扩展名，不带点；无后缀返回空串 */
    private static String extensionOf(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "";
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 只读前 SNIFF_LENGTH 字节做嗅探，不把整个文件读进内存 */
    private static byte[] readHead(MultipartFile file) {
        int size = (int) Math.min(file.getSize(), SNIFF_LENGTH);
        byte[] buf = new byte[Math.max(size, 1)];
        try (InputStream in = file.getInputStream()) {
            int read = 0;
            while (read < buf.length) {
                int n = in.read(buf, read, buf.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            if (read < buf.length) {
                byte[] trimmed = new byte[read];
                System.arraycopy(buf, 0, trimmed, 0, read);
                return trimmed;
            }
            return buf;
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "文件读取失败");
        }
    }

    private void uploadObject(String objectName, MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            ossClient.putObject(bucketName, objectName, in);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件上传失败：读取文件流异常");
        } catch (RuntimeException e) {
            // OSSException 等：改造前只 catch IOException，这里会直接冒成 500，用户看不到原因
            log.warn("[file] OSS 上传失败 objectName={}", objectName, e);
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "文件上传失败：对象存储不可用");
        }
    }
}

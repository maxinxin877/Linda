package com.minicoze.server.file.controller;

import com.aliyun.oss.model.OSSObject;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.storage.OssObjectReader;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.mapper.FileMapper;
import com.minicoze.server.file.service.FilePreviewService;
import com.minicoze.server.file.service.FileRawService;
import com.minicoze.server.file.service.FileService;
import com.minicoze.server.file.vo.FilePreviewVO;
import com.minicoze.server.file.vo.FileRawContent;
import com.minicoze.server.file.vo.FileUploadVO;
import com.minicoze.server.file.vo.FileVO;
import com.minicoze.server.security.CurrentUserHolder;
import jakarta.servlet.http.HttpServletResponse;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/upload")
public class FileController {
    @Autowired
    private FileService fileService;

    @Autowired
    private FileMapper fileMapper;

    @Autowired
    private FilePreviewService filePreviewService;

    @Autowired
    private FileRawService fileRawService;

    @Autowired
    private OssObjectReader ossObjectReader;

    @PostMapping
    public Result<FileUploadVO>upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("type") String type){
        FileEntity entity = fileService.uploadFile(file, type);


        FileUploadVO vo = new FileUploadVO();
        vo.setFileId(String.valueOf(entity.getId()));
        vo.setFileUrl(entity.getFileUrl());
        vo.setFileName(entity.getFileName());
        vo.setFileSize(entity.getFileSize());

        return Result.success(vo);
    }


    /**
     * 文件列表。
     *
     * <p>改造前这里直接 {@code fileMapper.selectList(null)} 查全表，任何登录用户都能看到
     * 所有人的文件；并且 Controller 直连 Mapper 越过了 Service 层。现在两条都修掉。
     */
    @GetMapping("/files")
    public Result<List<FileVO>> getFiles() {
        Long userId = CurrentUserHolder.requireUserId();
        List<FileEntity> list = fileService.listVisible(userId);
        return Result.success(list.stream().map(FileVO::of).toList());
    }

    /**
     * 删除文件。
     *
     * <p>改造前只删库不删 OSS，桶里会一直堆积孤儿对象（实测已验证）。
     * 现在先删对象再删记录，并做归属校验。
     */
    @DeleteMapping("/files/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        fileService.deleteFile(id, CurrentUserHolder.requireUserId());
        return Result.success(null);
    }

    /**
     * 提取文件正文（PDF / DOCX / DOC / MD / TXT）。
     *
     * <p>浏览器无法原生渲染 DOCX（OOXML zip 包），只能由后端用 POI 解析。
     * 本端点复用项目已有的 {@code DocumentTextParser}，不引新依赖。
     *
     * <p>语义：除「文件不存在或无权访问」（40400）外都返回 code=0，把「能不能预览」
     * 通过 {@code previewType} 表达（text / empty / binary），由前端在对应视图里展示。
     *
     * <p>归属校验：同 {@code /raw}，改造前本端点也不做 owner 隔离。
     */
    @GetMapping("/files/{id}/preview")
    public Result<FilePreviewVO> preview(@PathVariable Long id) {
        if (fileService.findVisible(id, CurrentUserHolder.requireUserId()) == null) {
            return Result.fail(ErrorCode.NOT_FOUND.getCode(), "文件不存在");
        }
        return Result.success(filePreviewService.preview(id));
    }

    /**
     * 原始字节透传（供浏览器内嵌渲染）。
     *
     * <p>🔑 <b>为什么需要这个端点</b>：OSS 桶配了「匿名用户强制下载」
     * （{@code x-oss-force-download: true} + {@code Content-Disposition: attachment}），
     * 浏览器拿到直链只会下载，不会内嵌渲染；OSS 又拒绝匿名覆盖响应头
     * （{@code Can not override response header for an anonymous user}），
     * 所以 {@code ?response-content-disposition=inline} 绕不通。
     * 本端点用服务端凭据读对象，<b>自己</b>设响应头：
     * 可内嵌的类型给 {@code Content-Disposition: inline} + 正确 {@code Content-Type}。
     *
     * <p>🔴 <b>SVG 不内嵌</b>：SVG 可内嵌 {@code <script>}，与前端同源渲染等于存储型 XSS。
     * 详见 {@code FileRawServiceImpl} 的白名单注释。
     *
     * <p>字节流式输出，不在内存里落一整份（大 PDF 不会把堆吃满）。
     *
     * <p>归属校验：改造前本端点不做任何 owner 校验，任意登录用户只要知道 id
     * 就能读到别人的文件 —— 比列表泄露更严重。现在先过 {@code findVisible}，
     * 读不到就按 404 处理，不区分「不存在」与「别人的」。
     */
    @GetMapping("/files/{id}/raw")
    public void raw(@PathVariable Long id, HttpServletResponse response) throws java.io.IOException {
        FileEntity file = fileService.findVisible(id, CurrentUserHolder.requireUserId());
        if (file == null) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        FileRawContent content = fileRawService.raw(id);

        response.setContentType(content.getContentType());
        response.setHeader("Content-Disposition",
                (content.isInline() ? "inline" : "attachment")
                        + "; filename*=UTF-8''" + encodeFileName(content.getFileName()));
        // 预览内容会随文件更新而变，不能让浏览器缓存住旧版本
        response.setHeader("Cache-Control", "no-store");
        // 禁止 iframe 嵌套到外部页面（点击劫持）
        response.setHeader("X-Content-Type-Options", "nosniff");
        if (content.getContentLength() != null && content.getContentLength() > 0) {
            response.setContentLengthLong(content.getContentLength());
        }

        if (!ossObjectReader.isOwnBucketUrl(file.getFileUrl())) {
            response.setStatus(HttpServletResponse.SC_BAD_GATEWAY);
            response.getWriter().write("文件存储读取失败（非本桶地址）");
            return;
        }

        try (OSSObject object = ossObjectReader.open(file.getFileUrl());
             InputStream in = object.getObjectContent();
             OutputStream out = response.getOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
        } catch (Exception e) {
            // 已经写出响应头/字节时不能再改状态码，只能断开让浏览器看到不完整内容
            throw e;
        }
    }

    /** 文件名里可能有中文与空格，用 RFC 5987 的 filename* 形式传给浏览器 */
    private static String encodeFileName(String fileName) {
        String name = fileName == null ? "file" : fileName;
        return URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
    }


}

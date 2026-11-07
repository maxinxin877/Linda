package com.minicoze.server.file.service;

import com.minicoze.server.file.vo.FileRawContent;
import com.minicoze.server.file.vo.FilePreviewVO;

/**
 * 文件原始内容服务：把 OSS 里的字节<b>原样</b>透传给浏览器。
 *
 * <p>存在的理由：阿里云 OSS 桶配了「匿名用户强制下载」
 * （{@code x-oss-force-download: true} + {@code Content-Disposition: attachment}），
 * 浏览器拿到直链只会下载，不会内嵌渲染。OSS 又明确拒绝匿名覆盖响应头
 * （{@code Can not override response header for an anonymous user}），
 * 所以 {@code ?response-content-disposition=inline} 这类绕法在匿名读下走不通。
 *
 * <p>本服务由后端用服务端凭据读对象，<b>自己</b>设响应头：
 * 可内嵌的类型给 {@code Content-Disposition: inline} + 正确 {@code Content-Type}，
 * 浏览器就会内嵌渲染（PDF 用内置阅读器、图片直接显示）。
 *
 * <p>⚠️ 与 {@link FilePreviewService} 的分工：
 * <ul>
 *   <li>本服务：返回<b>原始字节</b>，供浏览器自己渲染（PDF / 图片 / 纯文本）</li>
 *   <li>{@code FilePreviewService}：返回<b>提取出的正文</b>，供浏览器自己渲染不了时用（DOCX / DOC）</li>
 * </ul>
 */
public interface FileRawService {

    /**
     * 取文件的原始内容。
     *
     * @param fileId 文件 ID
     * @return 原始内容描述（字节、MIME、是否可内嵌）；文件不存在抛 40400
     *
     * <p>⚠️ 与 {@code FilePreviewVO} 一样<b>不做 owner 隔离</b>：
     * 当前 {@code sys_file.uploader_id} 全为空、上传接口也不记录上传者，
     * 文件列表本身就是全量共享的。对象存储当前是公共读的，
     * 本端点不比「拿直链下载」权限更宽。详见 {@code FilePreviewVO} 的债务标记。
     */
    FileRawContent raw(Long fileId);
}

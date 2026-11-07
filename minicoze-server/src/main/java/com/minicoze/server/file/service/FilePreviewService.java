package com.minicoze.server.file.service;

import com.minicoze.server.file.vo.FilePreviewVO;

/**
 * 文件预览服务：把 PDF / DOCX / DOC / MD / TXT 的正文提取出来。
 *
 * <p>存在的理由：浏览器无法原生渲染 DOCX（DOCX 是 OOXML zip 包），
 * 只有后端用 POI 解析才能拿到正文。后端已有验证过的
 * {@code DocumentTextParser}（PDFBox + POI），这里直接复用，不引新依赖。
 */
public interface FilePreviewService {

    /**
     * 提取文件正文。
     *
     * @param fileId 文件 ID
     * @return 预览结果；文件不存在抛 40400
     *
     * <p>⚠️ 除「文件不存在」外<b>不抛业务异常</b>：读取失败 / 解析失败 /
     * 格式不支持一律返回 {@code previewType=binary} + reason。
     * 理由 —— 前端预览弹窗已经打开，此时弹错误 toast 体验很差；
     * 把「能不能预览」当数据返回，由前端在对应视图里展示。
     */
    FilePreviewVO preview(Long fileId);
}

package com.minicoze.server.knowledge.parser.pdf;

import java.util.List;

/**
 * 视觉模型兜底客户端（Phase 3C）。
 *
 * <p>只对「OCR 后仍低质量」的页面调用；凭据来自模型管理（vision 类型），
 * 由实现类通过 {@code ModelGatewayService} 获取，Key 不落日志。
 */
public interface CloudVlmClient {

    /** 单页识别结果：模型输出的结构化文本（尽量为 Markdown） */
    record VlmPage(int page, String text) {
    }

    /** 是否可用（模型已配置且可达性预检通过） */
    boolean available();

    /**
     * 识别指定页。
     *
     * @param pdfBytes      PDF 字节（实现类自己渲染页面并编码成图片）
     * @param pages         需要识别的页号（1-based），调用方已按上限裁剪
     * @param modelConfigId 知识库选择的视觉模型 id（凭据由模型管理按该 id 提供）
     */
    List<VlmPage> describe(byte[] pdfBytes, List<Integer> pages, Long modelConfigId);
}
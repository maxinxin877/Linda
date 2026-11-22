package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.ChunkPreviewDTO;
import com.minicoze.server.knowledge.vo.ChunkPreviewVO;

/**
 * 切分预览（D2′）：只读、不落库。
 *
 * <p>跑一遍「拉文件 → 解析 → 清洗 → 切分」，告诉调用方这份文档在给定配置下
 * 会切出什么。配置快照链与 reparse 完全同语义（请求 > 文档快照 > 库级 > 全局）：
 * 不传配置 = 沿用该文档当前快照，预览结果即「按现状重切会得到什么」。
 *
 * <p>归属口径与文档入口一致（{@code DocumentServiceImpl.requireVisibleDocument}）：
 * 他人库里的文档与「文档不存在」同码，不让接口变成他人库文档的枚举器。
 */
public interface ChunkPreviewService {

    /**
     * @param kbId  文档所属知识库（与 docId 交叉校验，不一致按不存在处理）
     * @param docId 文档 ID
     * @param dto   预览参数；null = 全走快照链
     */
    ChunkPreviewVO preview(Long kbId, Long docId, ChunkPreviewDTO dto);
}

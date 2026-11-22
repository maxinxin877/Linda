package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.ChunkConfigDTO;
import com.minicoze.server.knowledge.vo.ReindexResultVO;

/**
 * 库级重建索引（reindex）。
 *
 * 口径见 ADR-KB2-07：force 只管向量、chunkConfig 只管重切、confirmOverwrite 只管手工切片，
 * 三个维度互不干涉，禁止合并成一个开关。
 */
public interface ReindexService {

    /**
     * 重建一个知识库的索引。
     *
     * @param force            true = 先物理删除该库全部向量再逐文档重建；
     *                         false = 只补缺向量或维度与库不符的切片
     * @param chunkConfig      切片配置；null = 不重切，沿用每个文档自己的配置快照
     * @param confirmOverwrite 是否确认覆盖手工编辑过的切片；
     *                         重切路径下 READY 文档必须显式确认，否则逐条失败 44002
     * @return 逐文档的处理结果（成功 / 跳过 / 失败 + 失败明细 + 耗时）
     */
    ReindexResultVO reindex(Long kbId, boolean force, ChunkConfigDTO chunkConfig, boolean confirmOverwrite);
}

package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.CreateChunkDTO;
import com.minicoze.server.knowledge.dto.UpdateChunkDTO;
import com.minicoze.server.knowledge.vo.ChunkVO;

/**
 * 切片写接口（新增 / 编辑 / 删除 / 启停）。
 *
 * <p>🔴 与 {@link ChunkService}（只读）分开的理由：写路径必须保证
 * 「切片行 + 向量行」同事务落库，且编辑内容后<b>必须重算向量</b>；
 * 只读路径没有这些约束，混在一起容易在只读方法里漏掉向量维护。
 */
public interface ChunkWriteService {

    /** 新增切片：追加到文档末尾，并写入向量 */
    ChunkVO create(Long docId, CreateChunkDTO dto);

    /** 编辑切片内容：重算向量（内容变了向量必须跟着变） */
    ChunkVO update(Long chunkId, UpdateChunkDTO dto);

    /** 删除切片：软删切片 + 物理删向量 */
    void delete(Long chunkId);

    /** 启用 / 禁用切片：禁用的切片不参与检索召回 */
    ChunkVO setEnabled(Long chunkId, boolean enabled);
}

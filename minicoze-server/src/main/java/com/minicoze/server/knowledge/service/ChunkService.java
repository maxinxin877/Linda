package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.vo.ChunkVO;
import com.minicoze.server.knowledge.vo.ChunkPositionVO;
import com.minicoze.server.knowledge.vo.PageVO;

/** 切片只读（2.10）。 */
public interface ChunkService {

    /**
     * 按文档分页查切片，可选按内容关键词与启用状态过滤。
     *
     * @param keyword 内容关键词（模糊匹配）；空白视为不过滤
     * @param enabled 启用状态过滤；null 表示不限
     */
    PageVO<ChunkVO> listByDocument(Long docId, int page, int pageSize, String keyword, Boolean enabled);

    /** 按未软删切片的实际排序定位目标页，不受序号空洞影响。 */
    ChunkPositionVO position(Long docId, Long chunkId, int pageSize);
}

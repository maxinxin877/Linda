package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.vo.ChunkVO;
import com.minicoze.server.knowledge.vo.PageVO;

/** 切片只读（2.10）。 */
public interface ChunkService {

    PageVO<ChunkVO> listByDocument(String docId, int page, int pageSize);
}
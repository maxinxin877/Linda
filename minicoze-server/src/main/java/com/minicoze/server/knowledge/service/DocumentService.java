package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.RegisterDocDTO;
import com.minicoze.server.knowledge.vo.DocVO;
import com.minicoze.server.knowledge.vo.IndexStatusVO;
import com.minicoze.server.knowledge.vo.PageVO;
import com.minicoze.server.knowledge.vo.RegisterDocResultVO;

/** 文档登记 / 列表 / 状态 / 删除 / 重解析（review/11 §2.6–2.9、2.16）。 */
public interface DocumentService {

    RegisterDocResultVO register(String kbId, RegisterDocDTO dto);

    PageVO<DocVO> list(String kbId, int page, int pageSize, String status);

    IndexStatusVO indexStatus(String docId);

    void delete(String docId);

    IndexStatusVO reparse(String docId);

    /** 删库级联：软删文档 + 软删切片 + 物理删向量 */
    void softDeleteByKb(Long kbId);
}
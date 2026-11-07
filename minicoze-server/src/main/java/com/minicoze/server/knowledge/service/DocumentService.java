package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.RegisterDocDTO;
import com.minicoze.server.knowledge.vo.BatchResultVO;
import com.minicoze.server.knowledge.vo.DocImpactVO;
import com.minicoze.server.knowledge.vo.DocVO;
import com.minicoze.server.knowledge.vo.IndexStatusVO;
import com.minicoze.server.knowledge.vo.PageVO;
import java.util.List;
import com.minicoze.server.knowledge.vo.RegisterDocResultVO;

/** 文档登记 / 列表 / 状态 / 删除 / 重解析（review/11 §2.6–2.9、2.16）。 */
public interface DocumentService {

    RegisterDocResultVO register(Long kbId, RegisterDocDTO dto);

    PageVO<DocVO> list(Long kbId, int page, int pageSize, String status);

    IndexStatusVO indexStatus(Long docId);

    void delete(Long docId);

    IndexStatusVO reparse(Long docId);

    /**
     * 2.10：删除影响预览（只读）。
     *
     * <p>告诉前端「删这文档会连带清掉多少切片/向量、是否被 Agent 依赖」。
     */
    DocImpactVO impact(Long docId);

    /**
     * 2.11：批量删除文档。逐条独立处理，单条失败不影响其余。
     *
     * <p>所有 docId 必须属于该知识库；混入他人文档时整体 40400。
     */
    BatchResultVO batchDelete(Long kbId, List<String> documentIds);

    /**
     * 2.11：批量重新解析（仅 FAILED 文档）。逐条独立处理。
     */
    BatchResultVO batchReparse(Long kbId, List<String> documentIds);

    /** 删库级联：软删文档 + 软删切片 + 物理删向量 */
    void softDeleteByKb(Long kbId);
}
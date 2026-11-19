package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.ChunkConfigDTO;
import com.minicoze.server.knowledge.dto.ParseConfigDTO;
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

    PageVO<DocVO> list(Long kbId, int page, int pageSize, String status, String keyword);

    IndexStatusVO indexStatus(Long docId);

    void delete(Long docId);

    /**
     * 2.16：重新解析。
     *
     * @param confirmOverwrite 是否确认覆盖 READY 文档中手工编辑过的切片
     * @param chunkConfig      本次重解析使用的切片配置；null = 沿用该文档原配置快照
     */
    IndexStatusVO reparse(Long docId, boolean confirmOverwrite, ChunkConfigDTO chunkConfig,
                          ParseConfigDTO parseConfig);

    /**
     * 不带解析配置的重解析（兼容旧调用点）。
     *
     * <p>解析配置缺省 = 不指定 = 沿用文档原快照。
     */
    default IndexStatusVO reparse(Long docId, boolean confirmOverwrite, ChunkConfigDTO chunkConfig) {
        return reparse(docId, confirmOverwrite, chunkConfig, null);
    }

    /**
     * 同步重解析：与 {@link #reparse} 同样的前置处理（删向量/切片、写配置快照、状态回 UPLOADED），
     * 但索引 Job 同步跑完，返回时文档已是终态（READY / FAILED）。
     *
     * 库级重建索引用它：批量场景要在一次调用里拿到「这个文档成没成」，
     * 异步投递只能返回「已提交」，失败明细会永远是空的。
     *
     * @param confirmOverwrite 是否确认覆盖 READY 文档中手工编辑过的切片
     * @param chunkConfig      本次重解析使用的切片配置；null = 沿用该文档原配置快照
     */
    IndexStatusVO reparseSync(Long docId, boolean confirmOverwrite, ChunkConfigDTO chunkConfig);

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
    /**
     * 2.11 批量重新解析。
     *
     * @param confirmOverwrite 是否确认覆盖 READY 文档中手工编辑过的切片；
     *                         与单条 reparse 同一契约，不确认则 READY 文档逐条失败 44002
     */
    BatchResultVO batchReparse(Long kbId, List<String> documentIds, boolean confirmOverwrite,
                               ChunkConfigDTO chunkConfig,
                               ParseConfigDTO parseConfig);

    /**
     * 不带解析配置的批量重解析（兼容旧调用点）。
     */
    default BatchResultVO batchReparse(Long kbId, List<String> documentIds, boolean confirmOverwrite,
                                       ChunkConfigDTO chunkConfig) {
        return batchReparse(kbId, documentIds, confirmOverwrite, chunkConfig, null);
    }

    /** 删库级联：软删文档 + 软删切片 + 物理删向量 */
    void softDeleteByKb(Long kbId);
}
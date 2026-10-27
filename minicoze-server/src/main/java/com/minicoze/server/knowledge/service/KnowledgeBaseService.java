package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.CreateKbDTO;
import com.minicoze.server.knowledge.dto.UpdateKbDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.vo.KbVO;
import com.minicoze.server.knowledge.vo.PageVO;
import java.util.List;

/** 知识库头 CRUD（review/11 §2.1–2.5）。 */
public interface KnowledgeBaseService {

    KbVO create(CreateKbDTO dto);

    PageVO<KbVO> list(int page, int pageSize, String keyword);

    /** 2.3：exists && !deleted && status=ACTIVE，否则 44001 */
    KbVO get(String kbId);

    KbVO update(String kbId, UpdateKbDTO dto);

    /** 2.5：软删 + 级联（documents/chunks/vectors/bindings） */
    void delete(String kbId);

    /** 模块内其它 Service 使用：存在且 ACTIVE，否则 44001 */
    KnowledgeBaseEntity requireActive(Long kbId);

    /** 批量取有效库（一次 IN 查询，避免 N+1）；顺序与入参一致，缺失的库不在返回中 */
    List<KnowledgeBaseEntity> listActiveByIds(List<Long> kbIds);
}
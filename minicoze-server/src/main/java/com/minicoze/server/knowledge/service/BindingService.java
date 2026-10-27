package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.BindingItemDTO;
import com.minicoze.server.knowledge.dto.BindingReplaceDTO;
import com.minicoze.server.knowledge.vo.BindingSaveVO;
import com.minicoze.server.knowledge.vo.BindingVO;
import java.util.List;

/** Agent 挂库（review/11 §2.13–2.15）：PUT 全量覆盖 / POST 增量 / GET / DELETE 单解。 */
public interface BindingService {

    BindingSaveVO replaceAll(Long agentId, BindingReplaceDTO dto);

    BindingSaveVO addOne(Long agentId, BindingItemDTO dto);

    /** mode: management（默认）/ runtime */
    List<BindingVO> list(Long agentId, String mode);

    void unbindOne(Long agentId, Long kbId);

    /** 删库级联 */
    void softDeleteByKb(Long kbId);
}
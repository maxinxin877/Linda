package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.BindingItemDTO;
import com.minicoze.server.knowledge.dto.BindingReplaceDTO;
import com.minicoze.server.knowledge.vo.BindingSaveVO;
import com.minicoze.server.knowledge.vo.BindingVO;
import java.util.List;

/**
 * Agent 挂库（review/11 §2.13–2.15）：PUT 全量覆盖 / POST 增量 / GET / DELETE 单解。
 *
 * 🔴 2026-10-29 合并核心 A（g-jiayuan）后的现状：
 * 绑定的 HTTP 入口已统一到核心 A 的 {@code AgentController}
 * （{@code /agents/{agentId}/knowledge-bases}），本模块原先暴露同样路径的
 * {@code AgentKnowledgeController} 会与它产生 Ambiguous mapping，已删除。
 *
 * 因此 replaceAll / addOne / list / unbindOne 四个方法当前**没有调用方**，
 * 仅 {@link #softDeleteByKb(Long)} 仍被 {@code KnowledgeBaseServiceImpl}
 * 用于「删知识库时级联解绑」——这条能力属于本模块内部，A 无法替代。
 *
 * 保留而非删除的原因：绑定表归属虽已定为核心 A，但「删库级联」必须由
 * 知识库模块自己发起；两个 Service 并存是过渡态，收敛方案见
 * docs 待办「绑定表归属与迁移收敛」。**不要再为这四个方法新增 Controller**。
 */
public interface BindingService {

    /** 无调用方：HTTP 入口已由核心 A 的 AgentController 承担 */
    BindingSaveVO replaceAll(Long agentId, BindingReplaceDTO dto);

    /** 无调用方：同上（A 侧没有等价的单条增量接口，前端如需要应回到 A 讨论） */
    BindingSaveVO addOne(Long agentId, BindingItemDTO dto);

    /** mode: management（默认）/ runtime。无调用方 */
    List<BindingVO> list(Long agentId, String mode);

    /** 无调用方 */
    void unbindOne(Long agentId, Long kbId);

    /** 删库级联：知识库被删时解绑所有 Agent 对它的引用。本模块内部使用 */
    void softDeleteByKb(Long kbId);
}
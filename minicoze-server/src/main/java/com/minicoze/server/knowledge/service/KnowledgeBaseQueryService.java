package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.vo.KbBriefVO;
import java.util.List;

/**
 * 对话等其它模块读取知识库摘要信息的<b>只读契约</b>。
 *
 * <p>同一 Spring 工程内走进程内 Service 调用（跨模块只允许调对方 Service 接口，
 * 禁止引 Mapper/Entity/Impl，见 {@code docs/08-后端包结构与命名规范.md} §2.2）。
 *
 * <p>🔴 <b>本接口不做权限判断</b>：它只回答「这几个库当前还活着吗、叫什么」。
 * 调用方若要「只查自己的库」，请在调用侧按用户维度收窄入参。
 */
public interface KnowledgeBaseQueryService {

    /**
     * 按 id 集合查「可用」知识库。
     *
     * <p>不可用（不存在 / 已软删 / 非 ACTIVE）的 id 静默跳过；
     * 返回顺序与入参一致，重复 id 去重（保留首次出现的位置）。
     *
     * @param kbIds 知识库 id 集合；null / 空 → 返回空列表；超过 50 个 → 40000
     */
    List<KbBriefVO> listAvailableByIds(List<Long> kbIds);
}

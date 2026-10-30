package com.minicoze.server.conversation.service.adapter;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.minicoze.server.common.exception.agent.KnowledgeBaseMeta;
import com.minicoze.server.conversation.service.KnowledgeBasePort;
import com.minicoze.server.knowledge.service.KnowledgeBaseQueryService;
import com.minicoze.server.knowledge.vo.KbBriefVO;

/**
 * {@link KnowledgeBasePort} 实现：把核心 B 的
 * {@code KnowledgeBaseQueryService.listAvailableByIds} 返回值映射成本模块的
 * {@link KnowledgeBaseMeta}。
 *
 * 全项目里只有 {@code adapter/} 下的类允许 import 队友模块。核心 B 改方法名、
 * 改返回类型、改字段命名，都只影响本文件，装配侧
 * （{@code AgentConfigServiceImpl}）一行不用动。
 *
 * 只做只读查询，不碰绑定表：{@code agent_kb_binding} 的 DDL 归属核心 A
 * （见核心 B 的 {@code BindingTableContract}），本类拿到的 {@code kbIds} 由核心 A 的
 * {@code AgentInfo.kbs()} 下发，本模块不查也不写绑定表。
 *
 * 不做「可用性」二次判断：{@code listAvailableByIds} 的语义已经是
 * 「ACTIVE + 未软删 + 不存在/停用的静默跳过」，判定权在核心 B。这里再判一次 status
 * 就是重复定义业务规则（{@code WorkflowAdapter} 曾因重复判 status 被删过一轮，教训在这里）。
 *
 * 本类不改变顺序：核心 B 保证「返回顺序与入参一致、重复 id 去重保留首次位置」，
 * 直接按返回顺序映射，不再排序——重排会让 {@code extra.kbIds} 与工具描述里的库顺序
 * 不一致，模型看到的名字顺序和实际检索范围就对不上。
 */
@Component
public class KnowledgeBaseAdapter implements KnowledgeBasePort {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseAdapter.class);

    private final KnowledgeBaseQueryService knowledgeBaseQueryService;

    public KnowledgeBaseAdapter(KnowledgeBaseQueryService knowledgeBaseQueryService) {
        this.knowledgeBaseQueryService = knowledgeBaseQueryService;
    }

    @Override
    public List<KnowledgeBaseMeta> listBases(List<Long> kbIds) {
        // 🔴 空必须直接返回，不能退化成查全量——否则没绑知识库的 Agent 会拿到全公司知识库
        if (kbIds == null || kbIds.isEmpty()) {
            return List.of();
        }

        List<KbBriefVO> briefs = knowledgeBaseQueryService.listAvailableByIds(kbIds);
        if (briefs == null || briefs.isEmpty()) {
            // 绑定了但查不到（已删 / 已停用）是正常情况：核心 B 静默跳过，这里如实返回空
            log.info("[knowledge-adapter] kbIds={} 无可用知识库（可能已删除或停用）", kbIds.size());
            return List.of();
        }

        List<KnowledgeBaseMeta> result = new ArrayList<>(briefs.size());
        for (KbBriefVO brief : briefs) {
            if (brief == null || brief.id() == null) {
                // 核心 B 契约里 id 不会为空，但跨模块边界上宁可不信任
                log.warn("[knowledge-adapter] 知识库摘要缺 id，跳过");
                continue;
            }
            result.add(new KnowledgeBaseMeta(
                    brief.id(),
                    // name 用于生成工具描述，空串比 null 更安全（Python 侧直接拼字符串）
                    brief.name() == null ? "" : brief.name(),
                    brief.description() == null ? "" : brief.description()));
        }

        log.info("[knowledge-adapter] 知识库元数据 kbIds={} 查到={} 下发={}",
                kbIds.size(), briefs.size(), result.size());
        return result;
    }
}
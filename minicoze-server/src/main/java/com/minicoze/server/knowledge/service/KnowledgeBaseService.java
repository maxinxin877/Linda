package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.CreateKbDTO;
import com.minicoze.server.knowledge.dto.UpdateKbDTO;
import com.minicoze.server.knowledge.dto.UpdateKbRetrieveConfigDTO;
import com.minicoze.server.knowledge.dto.UpdateKbStatusDTO;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.vo.ChunkConfigVO;
import com.minicoze.server.knowledge.vo.KbStatsVO;
import com.minicoze.server.knowledge.vo.KbVO;
import com.minicoze.server.knowledge.vo.PageVO;
import java.util.List;

/** 知识库头 CRUD（review/11 §2.1–2.5）。 */
public interface KnowledgeBaseService {

    KbVO create(CreateKbDTO dto);

    /**
     * 2.2：知识库分页列表。
     *
     * @param keyword 库名模糊匹配（大小写不敏感），空则不过滤
     * @param status  状态过滤（ACTIVE / DISABLED，大小写不敏感），空则不过滤
     * @param sort    排序字段（created_at / updated_at / name），空则 created_at
     *
     * <p>过滤与排序都在服务端做：前端过滤会破坏分页语义（后端先分页，
     * 前端筛的是页内结果，跨页的匹配项会丢）。
     *
     * <p>非法 status / sort 抛 40000，不静默兜底 —— 静默兜底会让调用方
     * 传错参数却看到「正常」的错误结果，无从察觉。
     */
    PageVO<KbVO> list(int page, int pageSize, String keyword, String status, String sort);

    /** 2.3：exists && !deleted && status=ACTIVE，否则 44001 */
    KbVO get(Long kbId);

    /**
     * 2.7：知识库统计。归属校验不要求 ACTIVE —— 停用库仍可查看数据体量。
     *
     * <p>{@code totalDocs} 是全部未软删文档数；
     * {@code KbVO.documentCount} 只数 READY，两者口径不同。
     */
    KbStatsVO stats(Long kbId);

    KbVO update(Long kbId, UpdateKbDTO dto);

    /**
     * 更新库级检索配置（topK / 阈值）。
     *
     * <p>两个字段都可空：null = 清空该库的库级值，恢复继承全局默认。
     *
     * <p>单独开端点而不塞进 {@link UpdateKbDTO}：后者的字段缺省语义是
     * 「null = 不改」，而这里要的是「null = 清空回退继承」，两者冲突。
     */
    KbVO updateRetrieveConfig(Long kbId, UpdateKbRetrieveConfigDTO dto);

    /**
     * 更新库级默认切片配置。
     *
     * <p>全空请求 = 清空库级默认，恢复「新登记文档走全局默认档」。
     *
     * <p>🔴 库级默认只影响**之后新登记**的文档：已登记文档的切片配置是快照，
     * 不会被这里的改动静默换掉 —— 要换必须对该文档显式 reparse 并传配置。
     */
    KbVO updateChunkConfig(Long kbId, com.minicoze.server.knowledge.dto.ChunkConfigDTO dto);

    /**
     * 更新库级解析配置（清洗 / 表格双版本 / 上下文增强）。
     *
     * <p>全空请求 = 清空库级值，恢复「全关」（与上线前一致）。
     *
     * <p>🔴 与切片配置同一纪律：库级默认只影响**之后新登记**的文档；
     * 已登记文档的解析配置是快照，改库级不会静默改掉它们 —— 要换必须显式 reparse。
     */
    KbVO updateParseConfig(Long kbId, com.minicoze.server.knowledge.dto.ParseConfigDTO dto);

    /**
     * 2.6：启用 / 停用知识库。
     *
     * <p>停用只改 status，库内数据保留；检索侧要求 kb.status=ACTIVE，
     * 停用后该库不再被召回，重新启用即恢复。
     *
     * <p>归属校验不要求 ACTIVE —— 否则停用后就无法再启用或删除自己的库。
     */
    KbVO updateStatus(Long kbId, UpdateKbStatusDTO dto);

    /** 2.5：软删 + 级联（documents/chunks/vectors/bindings） */
    void delete(Long kbId);

    /** 模块内其它 Service 使用：存在且 ACTIVE，否则 44001 */
    KnowledgeBaseEntity requireActive(Long kbId);

    /**
     * 归属校验：库存在、未软删，且属于当前用户；否则 44001。
     *
     * 与 {@link #requireActive} 的区别有两处，缺一不可：
     *
     * - 不要求 ACTIVE —— 停用库仍然属于创建者，仍然允许改数据
     *   （否则停用后就再也救不回这个库）；
     * - 要求归属 —— {@link #requireActive} 只判存在性，给它用等于没做归属校验，
     *   会让他人库的数据被当前用户改写。
     */
    KnowledgeBaseEntity requireOwnedByCurrentUser(Long kbId);

    /** 批量取有效库（一次 IN 查询，避免 N+1）；顺序与入参一致，缺失的库不在返回中 */
    List<KnowledgeBaseEntity> listActiveByIds(List<Long> kbIds);
}
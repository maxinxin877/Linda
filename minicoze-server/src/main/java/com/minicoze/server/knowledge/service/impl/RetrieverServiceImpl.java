package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.dto.RetrieveDTO;
import com.minicoze.server.knowledge.dto.RetrieveTestDTO;
import com.minicoze.server.knowledge.entity.AgentKbBindingEntity;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.RetrieveTraceEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.ChunkLexicalMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.service.Embedder;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.service.RetrieverService;
import com.minicoze.server.knowledge.vo.HitVO;
import com.minicoze.server.knowledge.vo.RetrieveResultVO;
import com.minicoze.server.knowledge.support.Ids;
import com.minicoze.server.knowledge.support.RetrieveDefaults;
import com.minicoze.server.knowledge.support.VectorLiteral;
import com.minicoze.server.security.CurrentUserHolder;
import com.minicoze.server.security.TraceIdContext;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 检索实现（2.11 retrieve-test / 2.12 内部 retrieve）。
 *
 * <p>冻结优先级：请求 topK/minScore &gt; 绑定行 &gt; 全局默认（5 / 默认分）。
 * <b>每个知识库用自己的 topK 与 scoreThreshold</b>：绑定行上的参数是「挂到这个 Agent
 * 的这个库」的参数，聚合成一个全局值再套到所有库上，等于让 A 库的阈值管到 B 库。
 *
 * <p>🔑 事务边界：<b>向量化和 trace 都不在检索事务里</b>。
 * 向量化是外部 HTTP（几百毫秒到数秒），包在事务里会长时间占住连接池；
 * trace 是旁路证据，独立事务写（{@link RetrieveTraceWriter}），失败不影响检索结果。
 * 检索本身只有一个短事务：{@code set_config('hnsw.iterative_scan', ...)} 必须和
 * 检索 SQL 在同一个事务里（它是事务级设置）。
 *
 * <p>多模型合并：同一向量空间内按余弦分（可比），跨向量空间用 RRF 按名次融合
 * （原始分跨模型不可比）。见 {@link HitMerger}。
 */
@Service
public class RetrieverServiceImpl implements RetrieverService {

    private static final Logger log = LoggerFactory.getLogger(RetrieverServiceImpl.class);
    private static final int DEFAULT_TOP_K = RetrieveDefaults.TOP_K;
    private static final int MAX_KB_IDS = 50;
    private static final String STATUS_ACTIVE = "ACTIVE";
    /** 检索事务超时：HNSW 扫描不该拖住连接池 */
    private static final int SEARCH_TIMEOUT_SECONDS = 15;
    /** 词法候选池上限（每个库） */
    private static final int LEXICAL_CANDIDATE_LIMIT = 200;

    private final ChunkVectorMapper chunkVectorMapper;
    private final ChunkLexicalMapper chunkLexicalMapper;
    private final LexicalQuery lexicalQuery;
    private final ScoreFusion scoreFusion;
    private final AgentKbBindingReadMapper bindingMapper;
    private final KnowledgeBaseService knowledgeBaseService;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final DirectEmbedder directEmbedder;
    private final ObjectProvider<EnvEmbedder> envEmbedderProvider;
    private final RetrieveTraceWriter traceWriter;
    private final TransactionTemplate searchTransaction;

    /** 默认最小相似度：随 Embedding 模型标定（0.35 是百炼 text-embedding-v4 的实测值），换模型要重标 */
    @Value("${minicoze.knowledge.retrieve.default-min-score:0.35}")
    private double defaultMinScore;

    /**
     * 按文档限额全局默认（E2）：每个文档最多占 N 条命中，防单一文档独占 topK。
     * 0 = 关限额（回滚开关：与现网行为一致）；库级 {@code max_hits_per_document} 可覆盖。
     */
    @Value("${minicoze.knowledge.retrieve.per-doc-limit:2}")
    private int perDocLimitDefault;

    public RetrieverServiceImpl(ChunkVectorMapper chunkVectorMapper,
                                ChunkLexicalMapper chunkLexicalMapper,
                                LexicalQuery lexicalQuery,
                                ScoreFusion scoreFusion,
                                AgentKbBindingReadMapper bindingMapper,
                                KnowledgeBaseService knowledgeBaseService,
                                KnowledgeBaseMapper knowledgeBaseMapper,
                                DirectEmbedder directEmbedder,
                                ObjectProvider<EnvEmbedder> envEmbedderProvider,
                                RetrieveTraceWriter traceWriter,
                                PlatformTransactionManager transactionManager) {
        this.chunkVectorMapper = chunkVectorMapper;
        this.chunkLexicalMapper = chunkLexicalMapper;
        this.lexicalQuery = lexicalQuery;
        this.scoreFusion = scoreFusion;
        this.bindingMapper = bindingMapper;
        this.knowledgeBaseService = knowledgeBaseService;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.directEmbedder = directEmbedder;
        this.envEmbedderProvider = envEmbedderProvider;
        this.traceWriter = traceWriter;
        this.searchTransaction = new TransactionTemplate(transactionManager);
        this.searchTransaction.setTimeout(SEARCH_TIMEOUT_SECONDS);
    }

    @Override
    public RetrieveResultVO retrieveTest(Long kbId, RetrieveTestDTO dto) {
        KnowledgeBaseEntity kb = requireOwnedKb(kbId);
        // 检索测试页的 topK / 阈值：请求没传时用库级配置，库级也没配才用全局默认。
        int topK = dto.topK() != null ? checkTopK(dto.topK())
                : (kb.getDefaultTopK() != null ? kb.getDefaultTopK() : checkTopK(null));
        double minScore = dto.minScore() != null ? checkMinScore(dto.minScore())
                : (kb.getDefaultScoreThreshold() != null
                        ? checkMinScore(kb.getDefaultScoreThreshold().doubleValue())
                        : checkMinScore(null));
        return doRetrieve(dto.query(), List.of(kb),
                Map.of(kb.getId(), new KbParams(topK, minScore, resolvePerDocLimit(kb))),
                null, topK, minScore, null, dto.hybridAlpha());
    }

    /**
     * 对外检索测试的库校验：存在、ACTIVE、且属于当前用户。
     *
     * <p>🔴 归属校验不能省：retrieve-test 会把切片全文返回给调用方，
     * 少了归属判断就能读到他人知识库的正文。这里直接查 Mapper 而不是走
     * {@code KnowledgeBaseService}，是为了让「归属」这条口径只落在一处，
     * 不受服务层语义变化影响。
     *
     * <p>内部服务通道豁免：内部身份没有 userId（principal 非数字），
     * 取不到归属主体，强行比较会把内部调用全部打成 44001。
     *
     * <p>对外一律 44001：不让调用方区分「库不存在」与「库属于别人」。
     */
    private KnowledgeBaseEntity requireOwnedKb(Long kbId) {
        // 内部服务通道豁免：内部身份没有 userId（principal 非数字），
        // 取不到归属主体，硬比会把内部调用全部打成 44001
        if (InternalCaller.isInternalService()) {
            return requireActiveKb(kbId);
        }
        // 先取用户身份再查库：否则未登录请求会因为「库不存在 / 库存在」
        // 拿到不同错误码，反过来泄露库的存在性
        Long userId = CurrentUserHolder.requireUserId();
        KnowledgeBaseEntity kb = requireActiveKb(kbId);
        if (!userId.equals(kb.getCreatedBy())) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
        }
        return kb;
    }

    /** 存在 + 未删除 + ACTIVE；对外一律 44001，不区分「不存在」与「已删除」 */
    private KnowledgeBaseEntity requireActiveKb(Long kbId) {
        KnowledgeBaseEntity kb = kbId == null ? null : knowledgeBaseMapper.selectById(kbId);
        if (kb == null || kb.getDeletedAt() != null || !STATUS_ACTIVE.equals(kb.getStatus())) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
        }
        return kb;
    }

    @Override
    public RetrieveResultVO retrieve(RetrieveDTO dto) {
        List<Long> requestedKbIds = parseKbIds(dto.kbIds());
        Long agentId = Ids.parseOrNull(dto.agentId(), "agentId");
        if (requestedKbIds.isEmpty() && agentId == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "kbIds 与 agentId 至少传一个");
        }
        int requestedTopK = dto.topK() == null ? 0 : checkTopK(dto.topK());
        double requestedMinScore = dto.minScore() == null ? -1 : checkMinScore(dto.minScore());

        List<Long> targetKbIds;
        List<KnowledgeBaseEntity> kbs;
        if (!requestedKbIds.isEmpty()) {
            // 显式传 kbIds：以请求为准；无效/已删/非 ACTIVE → 44001
            kbs = knowledgeBaseService.listActiveByIds(requestedKbIds);
            if (kbs.size() != requestedKbIds.size()) {
                throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在或已删除");
            }
            targetKbIds = requestedKbIds;
        } else {
            // 只传 agentId：取该 Agent 全部 enabled 绑定库；库被停用/删除的静默跳过（不报错）
            targetKbIds = boundKbIds(agentId);
            kbs = knowledgeBaseService.listActiveByIds(targetKbIds);
            targetKbIds = kbs.stream().map(KnowledgeBaseEntity::getId).toList();
        }
        if (targetKbIds.isEmpty()) {
            // 无可检索库：正常返回 0 命中，不报错（review/14 §5）
            writeTrace(dto.query(), List.of(), requestedTopK > 0 ? requestedTopK : DEFAULT_TOP_K,
                    requestedMinScore >= 0 ? requestedMinScore : defaultMinScore, agentId,
                    dto.conversationId(), List.of(), null, 0L, null, 0, 0);
            return new RetrieveResultVO(dto.query(), 0, null, List.of());
        }

        // 绑定行优先级（仅当请求未显式指定时生效）
        List<AgentKbBindingEntity> bindings =
                agentId == null ? List.of() : bindingMapper.selectActiveByAgent(agentId);
        int effectiveTopK = requestedTopK > 0 ? requestedTopK : resolveTopK(bindings, kbs);
        double effectiveMinScore =
                requestedMinScore >= 0 ? requestedMinScore : resolveMinScore(bindings, kbs);
        Map<Long, KbParams> params = resolveKbParams(kbs, bindings, requestedTopK, requestedMinScore);
        return doRetrieve(dto.query(), kbs, params, agentId, effectiveTopK, effectiveMinScore,
                dto.conversationId(), null);
    }

    /**
     * 每个库一套检索参数：请求级参数优先，其次绑定行上的参数，再其次库级配置，最后全局默认。
     *
     * <p>绑定行上的 topK/scoreThreshold 是「这个 Agent 挂这个库时的检索参数」，
     * 聚合成一个全局值再套到所有库上会让 A 库的阈值管到 B 库。
     *
     * <p>库级配置（{@code knowledge_base.default_top_k} / {@code default_score_threshold}）
     * 是「这个库自己的默认召回参数」，优先级在绑定行之下、全局默认之上。
     * 库级值为 NULL 时表示继承全局默认，存量库因此不需要迁移。
     */
    private Map<Long, KbParams> resolveKbParams(List<KnowledgeBaseEntity> kbs,
                                                 List<AgentKbBindingEntity> bindings,
                                                 int requestedTopK,
                                                 double requestedMinScore) {
        Map<Long, AgentKbBindingEntity> bindingByKb = new HashMap<>();
        for (AgentKbBindingEntity binding : bindings) {
            if (Boolean.TRUE.equals(binding.getEnabled())) {
                bindingByKb.putIfAbsent(binding.getKnowledgeBaseId(), binding);
            }
        }
        Map<Long, KbParams> params = new HashMap<>();
        for (KnowledgeBaseEntity kb : kbs) {
            AgentKbBindingEntity binding = bindingByKb.get(kb.getId());
            int topK = requestedTopK > 0
                    ? requestedTopK
                    : (binding != null && binding.getTopK() != null
                            ? binding.getTopK()
                            : (kb.getDefaultTopK() != null ? kb.getDefaultTopK() : DEFAULT_TOP_K));
            double minScore = requestedMinScore >= 0
                    ? requestedMinScore
                    : (binding != null && binding.getScoreThreshold() != null
                            ? binding.getScoreThreshold().doubleValue()
                            : (kb.getDefaultScoreThreshold() != null
                                    ? kb.getDefaultScoreThreshold().doubleValue() : defaultMinScore));
            params.put(kb.getId(), new KbParams(topK, minScore, resolvePerDocLimit(kb)));
        }
        return params;
    }

    /**
     * 单文档命中上限：库级 {@code max_hits_per_document} 优先，未配置继承全局
     * {@code per-doc-limit}（默认 2；配 0 = 关限额，整条输出与现网一致）。
     */
    private int resolvePerDocLimit(KnowledgeBaseEntity kb) {
        Integer kbLimit = kb.getMaxHitsPerDocument();
        return kbLimit != null ? kbLimit : perDocLimitDefault;
    }

    private RetrieveResultVO doRetrieve(String query,
                                        List<KnowledgeBaseEntity> kbs,
                                        Map<Long, KbParams> params,
                                        Long agentId,
                                        int topK,
                                        double minScore,
                                        String conversationId,
                                        Double alphaOverride) {
        long start = System.currentTimeMillis();
        List<Long> kbIds = kbs.stream().map(KnowledgeBaseEntity::getId).toList();

        // 🔴 词法路：α=0 的库直接跳过（不查词法、不归一化 → 输出与现网逐条一致）。
        //    词法查询放在检索事务之外：它是独立的普通 SELECT，不该占着检索的短事务。
        Map<Long, Double> alphaByKb = new HashMap<>();
        Map<Long, Map<Long, Double>> lexicalByKb = new HashMap<>();
        Map<Long, Map<Long, ChunkLexicalMapper.LexicalRow>> lexicalRowsByKb = new HashMap<>();
        int lexicalHitCount = 0;
        // 计数在检索事务的 lambda 里累加 → 必须用可变容器（局部变量不能被 lambda 捕获后改写）
        java.util.concurrent.atomic.AtomicInteger vectorHitCount = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger lexicalOnlyCount =
                new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger dualHitCount =
                new java.util.concurrent.atomic.AtomicInteger();
        List<String> terms = lexicalQuery.terms(query);
        for (KnowledgeBaseEntity kb : kbs) {
            double alpha = effectiveAlpha(kb, alphaOverride);
            alphaByKb.put(kb.getId(), alpha);
            if (alpha <= 0.0D || terms.isEmpty()) {
                continue;
            }
            List<ChunkLexicalMapper.LexicalRow> rows = chunkLexicalMapper.search(
                    kb.getId(), lexicalQuery.escapeAll(terms), LEXICAL_CANDIDATE_LIMIT);
            Map<Long, Double> scores = new HashMap<>();
            Map<Long, ChunkLexicalMapper.LexicalRow> rowById = new HashMap<>();
            for (ChunkLexicalMapper.LexicalRow row : rows) {
                // 词法分 = 命中词数 / 检索词总数（与 Java 侧 contains 计数等价，但不用拉正文）
                scores.put(row.getChunkId(), (double) row.getHitCount() / terms.size());
                rowById.put(row.getChunkId(), row);
            }
            lexicalByKb.put(kb.getId(), scores);
            lexicalRowsByKb.put(kb.getId(), rowById);
            lexicalHitCount += rows.size();
        }

        // 🔴 按 (模型, 维度) 分组：不同维度的向量不能互相比较
        //    （pgvector 会报 different vector dimensions），不同模型的向量也不在同一空间。
        //    每组各自向量化一次 query、再按库查询。
        Map<EmbedKey, List<KnowledgeBaseEntity>> spaces = groupByVectorSpace(kbs);

        // 🔴 向量化在事务外：外部 HTTP 几百毫秒到数秒，包在事务里会占住连接池
        Map<EmbedKey, float[]> queryVectors = new LinkedHashMap<>();
        for (EmbedKey key : spaces.keySet()) {
            queryVectors.put(key, embedQuery(key, query));
        }

        // 检索：单个短事务。set_config('hnsw.iterative_scan') 是事务级设置，
        // 必须与检索 SQL 同事务，否则开关不生效。
        Map<EmbedKey, List<HitMerger.ScoredHit>> spaceHits =
                searchTransaction.execute(status -> {
                    enableIterativeScanIfSupported();
                    Map<EmbedKey, List<HitMerger.ScoredHit>> result = new LinkedHashMap<>();
                    for (Map.Entry<EmbedKey, List<KnowledgeBaseEntity>> space : spaces.entrySet()) {
                        EmbedKey key = space.getKey();
                        float[] queryVector = queryVectors.get(key);
                        List<HitMerger.ScoredHit> hits = new ArrayList<>();
                        for (KnowledgeBaseEntity kb : space.getValue()) {
                            KbParams kbParams = params.get(kb.getId());
                            // E2 候选池扩拉：限额要在库内做多样性，向量路按名额扩拉
                            // （min(topK*4, 50)，minScore 不变），截断交给 HitMerger 的限额
                            int candidateTopK = kbParams.perDocLimit() > 0
                                    ? Math.min(kbParams.topK() * 4, 50)
                                    : kbParams.topK();
                            List<ChunkVectorMapper.HitRow> rows = chunkVectorMapper.search(
                                    VectorLiteral.of(queryVector), List.of(kb.getId()), agentId,
                                    kbParams.minScore(), candidateTopK, key.dim());
                            double alpha = alphaByKb.getOrDefault(kb.getId(), 0.0D);
                            Map<Long, Double> vectorScores = new LinkedHashMap<>();
                            for (ChunkVectorMapper.HitRow row : rows) {
                                vectorScores.put(row.getChunkId(),
                                        1.0D - (row.getDistance() == null ? 1.0D : row.getDistance()));
                            }
                            Map<Long, Double> lexicalScores =
                                    lexicalByKb.get(kb.getId()) == null
                                            ? Map.of() : lexicalByKb.get(kb.getId());
                            Map<Long, Double> fused = alpha > 0.0D
                                    ? scoreFusion.fuse(vectorScores, lexicalScores, alpha)
                                    : Map.of();
                            Map<Long, ChunkLexicalMapper.LexicalRow> lexicalRows =
                                    lexicalRowsByKb.get(kb.getId());
                            vectorHitCount.addAndGet(rows.size());
                            for (ChunkVectorMapper.HitRow row : rows) {
                                double score = vectorScores.get(row.getChunkId());
                                Double fusedScore = fused.isEmpty() ? null : fused.get(row.getChunkId());
                                Double lexicalScore = alpha > 0.0D
                                        ? lexicalScores.get(row.getChunkId()) : null;
                                if (lexicalScore != null) {
                                    dualHitCount.incrementAndGet();
                                }
                                hits.add(new HitMerger.ScoredHit(new HitVO(
                                        Ids.str(row.getChunkId()),
                                        row.getContent(),
                                        Ids.str(row.getDocumentId()),
                                        row.getDocumentName(),
                                        Ids.str(row.getKbId()),
                                        row.getKbName(),
                                        row.getPageStart(),
                                        row.getPageEnd(),
                                        score,
                                        fusedScore,
                                        lexicalScore), row.getChunkId()));
                            }
                            // 词法扩召回（3.1）：只出现在词法路的 chunk 也构命中项
                            // （文档名/页码/正文由词法查询 JOIN 回带），向量分按 0 计。
                            // α=0 时词法路根本不跑，lexicalRows 为 null，这段零执行。
                            if (lexicalRows != null) {
                                for (ChunkLexicalMapper.LexicalRow lrow : lexicalRows.values()) {
                                    if (vectorScores.containsKey(lrow.getChunkId())) {
                                        continue;
                                    }
                                    lexicalOnlyCount.incrementAndGet();
                                    Double fusedScore = fused.get(lrow.getChunkId());
                                    hits.add(new HitMerger.ScoredHit(new HitVO(
                                            Ids.str(lrow.getChunkId()),
                                            lrow.getContent(),
                                            Ids.str(lrow.getDocumentId()),
                                            lrow.getDocumentName(),
                                            Ids.str(lrow.getKbId()),
                                            lrow.getKbName(),
                                            lrow.getPageStart(),
                                            lrow.getPageEnd(),
                                            0.0D,
                                            fusedScore,
                                            lexicalByKb.get(kb.getId()).get(lrow.getChunkId())),
                                            lrow.getChunkId()));
                                }
                            }
                        }
                        // 同一向量空间内余弦分可比，直接降序；
                        // 开了混合检索时按融合分降序（融合分已含向量分）
                        hits.sort(Comparator.comparingDouble((HitMerger.ScoredHit h) -> {
                            Double fusedScore = h.hit().fusedScore();
                            return fusedScore != null ? fusedScore : h.hit().score();
                        }).reversed());
                        result.put(key, hits);
                    }
                    return result;
                });

        List<List<HitMerger.ScoredHit>> spaceLists = new ArrayList<>(spaceHits.values());
        // E2：限额按 kbId 施加（库级 > 全局），0 = 该库不限额；全 0 时输出与旧版逐条一致
        Map<String, Integer> perDocLimits = new HashMap<>();
        for (KnowledgeBaseEntity kb : kbs) {
            KbParams kbParams = params.get(kb.getId());
            if (kbParams != null && kbParams.perDocLimit() > 0) {
                perDocLimits.put(Ids.str(kb.getId()), kbParams.perDocLimit());
            }
        }
        List<HitMerger.ScoredHit> merged = HitMerger.merge(spaceLists, topK, perDocLimits);
        List<HitVO> hits = new ArrayList<>(merged.size());
        List<Long> hitChunkIds = new ArrayList<>(merged.size());
        for (HitMerger.ScoredHit item : merged) {
            hits.add(item.hit());
            hitChunkIds.add(item.chunkId());
        }
        Float top1Score = hits.isEmpty() ? null : (float) hits.get(0).score();
        long latency = System.currentTimeMillis() - start;
        if (!perDocLimits.isEmpty()) {
            log.info("[knowledge] 检索限额 kbId={} candidates={} perDocDropped={} latencyMs={}",
                    perDocLimits.keySet(), spaceLists.stream().mapToInt(List::size).sum(),
                    merged.size() - hits.size(), latency);
        }
        if (lexicalHitCount > 0) {
            log.info("[knowledge] 混合检索 lexicalOnly={} vectorOnly={} dual={} lexicalHits={} latencyMs={}",
                    lexicalOnlyCount.get(), vectorHitCount.get() - dualHitCount.get(),
                    dualHitCount.get(), lexicalHitCount, latency);
        }

        writeTrace(query, kbIds, topK, minScore, agentId, conversationId, hitChunkIds, top1Score, latency,
                maxAlpha(alphaByKb.values()), lexicalHitCount, vectorHitCount.get());
        return new RetrieveResultVO(query, hits.size(), top1Score, hits);
    }

    /**
     * 把目标库按 (embeddingModelId, embeddingDim) 分组。
     *
     * <p>同组 = 同一模型 + 同一维度 = 同一向量空间，可以放进一次查询里比。
     * ENV 兜底的库没有 modelId（为 null），靠维度区分。
     */
    private Map<EmbedKey, List<KnowledgeBaseEntity>> groupByVectorSpace(List<KnowledgeBaseEntity> kbs) {
        Map<EmbedKey, List<KnowledgeBaseEntity>> groups = new LinkedHashMap<>();
        for (KnowledgeBaseEntity kb : kbs) {
            Integer dim = kb.getEmbeddingDim();
            EmbedKey key = new EmbedKey(kb.getEmbeddingModelId(), dim == null ? 0 : dim);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(kb);
        }
        return groups;
    }

    /**
     * 开 hnsw.iterative_scan（仅 pgvector >= 0.8）。
     * <p>先查版本再开开关：事务内执行失败的 SET 会让整个事务 aborted，
     * 后续检索 SQL 一并失败，所以「探测」必须放在开启之前且本身不会报错。
     */
    private void enableIterativeScanIfSupported() {
        String version = chunkVectorMapper.pgvectorVersion();
        if (version == null || !supportsIterativeScan(version)) {
            log.debug("[knowledge] pgvector 版本 {} 不支持 hnsw.iterative_scan，跳过", version);
            return;
        }
        chunkVectorMapper.enableIterativeScan();
    }

    /** 解析 "0.8.0" / "0.10.1" 形式的扩展版本，判断是否 >= 0.8 */
    private boolean supportsIterativeScan(String version) {
        String[] parts = version.split("\\.");
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            return major > 0 || minor >= 8;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private float[] embedQuery(EmbedKey key, String query) {
        // dim 会被拼进检索 SQL（${dim} 是字符串替换），必须先卡在合法区间内
        if (!EmbeddingDims.isValid(key.dim())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "知识库冻结的向量维度非法：" + key.dim());
        }
        Embedder embedder;
        if (key.modelId() != null) {
            embedder = directEmbedder;
        } else {
            EnvEmbedder envEmbedder = envEmbedderProvider.getIfAvailable();
            if (envEmbedder == null || !envEmbedder.isEnabled()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "知识库未绑定 Embedding 模型，无法检索");
            }
            embedder = envEmbedder;
        }
        List<float[]> vectors = embedder.embed(key.modelId(), key.dim(), List.of(query));
        if (vectors.isEmpty()) {
            throw new BusinessException(ErrorCode.UPSTREAM_ERROR, "查询向量化失败");
        }
        return vectors.get(0);
    }

    /** 检索分组键：同一模型 + 同一维度 = 同一向量空间 */
    private record EmbedKey(Long modelId, int dim) {
    }

    /**
     * 单库的检索参数：topK + 最小相似度 + 单文档命中上限。
     *
     * <p>perDocLimit：0 = 不限额（回滚开关）；库级 {@code max_hits_per_document} 优先，
     * 库级未配置时继承全局 {@code per-doc-limit}。
     */
    private record KbParams(int topK, double minScore, int perDocLimit) {
    }

    private void writeTrace(String query,
                            List<Long> kbIds,
                            int topK,
                            double minScore,
                            Long agentId,
                            String conversationId,
                            List<Long> hitChunkIds,
                            Float top1Score,
                            long latencyMs,
                            Double hybridAlpha,
                            int lexicalHits,
                            int vectorHits) {
        RetrieveTraceEntity trace = new RetrieveTraceEntity();
        trace.setTraceId(traceId());
        trace.setConversationId(conversationId);
        trace.setQueryText(query);
        trace.setKbIds(jsonArray(kbIds));
        trace.setHitChunkIds(jsonArray(hitChunkIds));
        trace.setTopK(topK);
        trace.setMinScore((float) minScore);
        trace.setReturnedCount(hitChunkIds.size());
        trace.setTop1Score(top1Score);
        trace.setAgentId(agentId);
        trace.setLatencyMs((int) latencyMs);
        trace.setCreatedAt(LocalDateTime.now());
        // 观测字段：α=0 时记 null（= 纯向量），词法候选数为 0（未执行词法路）
        trace.setHybridAlpha(hybridAlpha == null ? null
                : BigDecimal.valueOf(hybridAlpha).setScale(2, java.math.RoundingMode.HALF_UP));
        trace.setLexicalHits(lexicalHits);
        trace.setVectorHits(vectorHits);
        try {
            // trace 是旁路证据：写失败不能让检索跟着失败
            traceWriter.write(trace);
        } catch (Exception e) {
            log.warn("[knowledge] retrieve_trace 写入失败 traceId={} error={}", trace.getTraceId(),
                    e.getMessage());
        }
    }

    /** trace_id 严格 32 位小写 hex */
    private String traceId() {
        String traceId = TraceIdContext.get();
        return traceId != null && traceId.length() == 32 ? traceId : TraceIdContext.newTraceId();
    }

    private String jsonArray(List<Long> ids) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(ids.get(i));
        }
        return sb.append(']').toString();
    }

    private List<Long> parseKbIds(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        if (raw.size() > MAX_KB_IDS) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "kbIds 最多 " + MAX_KB_IDS + " 个");
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (String item : raw) {
            ids.add(Ids.parse(item, "kbIds"));
        }
        return new ArrayList<>(ids);
    }

    private List<Long> boundKbIds(Long agentId) {
        List<AgentKbBindingEntity> bindings = bindingMapper.selectActiveByAgent(agentId);
        List<Long> ids = new ArrayList<>();
        for (AgentKbBindingEntity binding : bindings) {
            if (Boolean.TRUE.equals(binding.getEnabled())) {
                ids.add(binding.getKnowledgeBaseId());
            }
        }
        return ids;
    }

    /**
     * 跨库聚合的 topK（用于 trace 记录）：取各库有效值里的最大值。
     *
     * <p>有效值优先级：绑定行 > 库级 > 全局默认。取 max 是为了「库多时召回不丢」——
     * 任何一个库都可能被命中，topK 取最小会把其它库的命中挤掉。
     */
    private int resolveTopK(List<AgentKbBindingEntity> bindings, List<KnowledgeBaseEntity> kbs) {
        Map<Long, AgentKbBindingEntity> bindingByKb = new HashMap<>();
        for (AgentKbBindingEntity binding : bindings) {
            if (Boolean.TRUE.equals(binding.getEnabled())) {
                bindingByKb.putIfAbsent(binding.getKnowledgeBaseId(), binding);
            }
        }
        int max = 0;
        for (KnowledgeBaseEntity kb : kbs) {
            AgentKbBindingEntity binding = bindingByKb.get(kb.getId());
            Integer value = binding != null && binding.getTopK() != null
                    ? binding.getTopK() : kb.getDefaultTopK();
            if (value != null) {
                max = Math.max(max, value);
            }
        }
        return max > 0 ? max : DEFAULT_TOP_K;
    }

    /**
     * 跨库聚合的最小相似度（用于 trace 记录）：取各库有效值里的最小值。
     *
     * <p>有效值优先级：绑定行 > 库级 > 全局默认。取 min 是为了「阈值不放宽」——
     * 库多时用最大的阈值会把弱相关库的有效召回也过滤掉。
     */
    private double resolveMinScore(List<AgentKbBindingEntity> bindings, List<KnowledgeBaseEntity> kbs) {
        Map<Long, AgentKbBindingEntity> bindingByKb = new HashMap<>();
        for (AgentKbBindingEntity binding : bindings) {
            if (Boolean.TRUE.equals(binding.getEnabled())) {
                bindingByKb.putIfAbsent(binding.getKnowledgeBaseId(), binding);
            }
        }
        Double min = null;
        for (KnowledgeBaseEntity kb : kbs) {
            AgentKbBindingEntity binding = bindingByKb.get(kb.getId());
            Double value;
            if (binding != null && binding.getScoreThreshold() != null) {
                value = binding.getScoreThreshold().doubleValue();
            } else if (kb.getDefaultScoreThreshold() != null) {
                value = kb.getDefaultScoreThreshold().doubleValue();
            } else {
                value = null;
            }
            if (value != null) {
                min = min == null ? value : Math.min(min, value);
            }
        }
        return min == null ? defaultMinScore : min;
    }

    /**
     * 生效的混合检索权重。
     *
     * <p>🔴 请求级覆盖**只在检索测试页**生效（{@code retrieve-test}）：内部检索通道
     * （Agent 调用）不接受外部改写，否则 Agent 的检索行为可被调用方随意改变。
     *
     * <p>库级未配置时继承全局默认 0（纯向量）—— 没有评估基线就不默认开混合。
     */
    private double effectiveAlpha(KnowledgeBaseEntity kb, Double alphaOverride) {
        if (alphaOverride != null) {
            return alphaOverride;
        }
        return kb.getHybridAlpha() != null
                ? kb.getHybridAlpha().doubleValue()
                : RetrieveDefaults.HYBRID_ALPHA;
    }

    /** 多库检索时各库 α 可能不同；trace 取最大值表示「本次用到的最强混合权重」 */
    private Double maxAlpha(Collection<Double> alphas) {
        double max = 0.0D;
        for (Double alpha : alphas) {
            if (alpha != null) {
                max = Math.max(max, alpha);
            }
        }
        // α 全为 0 = 纯向量，记 null（与「未配置」同义）
        return max > 0.0D ? max : null;
    }

    private int checkTopK(Integer topK) {
        int value = topK == null ? DEFAULT_TOP_K : topK;
        if (value < 1 || value > 20) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "topK 必须为 1..20");
        }
        return value;
    }

    private double checkMinScore(Double minScore) {
        double value = minScore == null ? defaultMinScore : minScore;
        if (value < 0.0D || value > 1.0D) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "minScore 必须为 0..1");
        }
        return value;
    }

    /** 请求级 α 校验（仅检索测试页） */
    private double checkHybridAlpha(Double alpha) {
        if (alpha == null) {
            return RetrieveDefaults.HYBRID_ALPHA;
        }
        if (alpha < 0.0D || alpha > 1.0D) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "hybridAlpha 必须为 0..1");
        }
        return alpha;
    }
}

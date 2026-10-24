package com.minicoze.server.knowledge.service.impl;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import com.minicoze.server.knowledge.dto.RetrieveDTO;
import com.minicoze.server.knowledge.dto.RetrieveTestDTO;
import com.minicoze.server.knowledge.entity.AgentKbBindingEntity;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.entity.RetrieveTraceEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingMapper;
import com.minicoze.server.knowledge.mapper.ChunkVectorMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.mapper.RetrieveTraceMapper;
import com.minicoze.server.knowledge.service.Embedder;
import com.minicoze.server.knowledge.service.KnowledgeBaseService;
import com.minicoze.server.knowledge.service.RetrieverService;
import com.minicoze.server.knowledge.vo.HitVO;
import com.minicoze.server.knowledge.vo.RetrieveResultVO;
import com.minicoze.server.security.CurrentUserHolder;
import com.minicoze.server.security.TraceIdContext;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 检索实现（2.11 retrieve-test / 2.12 内部 retrieve）。
 *
 * <p>冻结优先级：请求 topK/minScore > 绑定行 > 全局默认（5 / 0.7）；
 * 多库 effectiveTopK = max(非空绑定值)，effectiveMinScore = min(非空绑定值)。
 *
 * <p>两个入口都写 retrieve_trace（trace_id 32 位 hex、conversation_id 原样、returned_count/top1_score）。
 */
@Service
public class RetrieverServiceImpl implements RetrieverService {

    private static final Logger log = LoggerFactory.getLogger(RetrieverServiceImpl.class);
    private static final int DEFAULT_TOP_K = 5;
    private static final double DEFAULT_MIN_SCORE = 0.7D;
    private static final int MAX_KB_IDS = 50;
    private static final String STATUS_ACTIVE = "ACTIVE";

    private final ChunkVectorMapper chunkVectorMapper;
    private final RetrieveTraceMapper retrieveTraceMapper;
    private final AgentKbBindingMapper bindingMapper;
    private final KnowledgeBaseService knowledgeBaseService;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final DelegateEmbedder delegateEmbedder;
    private final ObjectProvider<EnvEmbedder> envEmbedderProvider;

    public RetrieverServiceImpl(ChunkVectorMapper chunkVectorMapper,
                                RetrieveTraceMapper retrieveTraceMapper,
                                AgentKbBindingMapper bindingMapper,
                                KnowledgeBaseService knowledgeBaseService,
                                DelegateEmbedder delegateEmbedder,
                                ObjectProvider<EnvEmbedder> envEmbedderProvider,
                                KnowledgeBaseMapper knowledgeBaseMapper) {
        this.chunkVectorMapper = chunkVectorMapper;
        this.retrieveTraceMapper = retrieveTraceMapper;
        this.bindingMapper = bindingMapper;
        this.knowledgeBaseService = knowledgeBaseService;
        this.delegateEmbedder = delegateEmbedder;
        this.envEmbedderProvider = envEmbedderProvider;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
    }

    @Override
    @Transactional
    public RetrieveResultVO retrieveTest(String kbId, RetrieveTestDTO dto) {
        Long kbPk = Ids.parse(kbId, "kbId");
        KnowledgeBaseEntity kb = requireOwnedKb(kbPk);
        int topK = checkTopK(dto.topK());
        double minScore = checkMinScore(dto.minScore());
        return doRetrieve(dto.query(), List.of(kb), List.of(kb.getId()), null, topK, minScore, null);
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
        if (CurrentUserHolder.isInternalService()) {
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
    @Transactional
    public RetrieveResultVO retrieve(RetrieveDTO dto) {
        List<Long> requestedKbIds = parseKbIds(dto.kbIds());
        Long agentId = dto.agentId();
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
                    requestedMinScore >= 0 ? requestedMinScore : DEFAULT_MIN_SCORE, agentId,
                    dto.conversationId(), List.of(), null, 0L);
            return new RetrieveResultVO(dto.query(), 0, null, List.of());
        }

        // 绑定行优先级（仅当请求未显式指定时生效）
        List<AgentKbBindingEntity> bindings =
                agentId == null ? List.of() : bindingMapper.selectActiveByAgent(agentId);
        int effectiveTopK = requestedTopK > 0 ? requestedTopK : resolveTopK(bindings, targetKbIds);
        double effectiveMinScore =
                requestedMinScore >= 0 ? requestedMinScore : resolveMinScore(bindings, targetKbIds);
        return doRetrieve(dto.query(), kbs, targetKbIds, agentId, effectiveTopK, effectiveMinScore,
                dto.conversationId());
    }

    private RetrieveResultVO doRetrieve(String query,
                                        List<KnowledgeBaseEntity> kbs,
                                        List<Long> targetKbIds,
                                        Long agentId,
                                        int topK,
                                        double minScore,
                                        Long conversationId) {
        long start = System.currentTimeMillis();
        List<Long> kbIds = targetKbIds == null || targetKbIds.isEmpty()
                ? kbs.stream().map(KnowledgeBaseEntity::getId).toList()
                : targetKbIds;

        // pgvector >= 0.8：低选择率过滤（单库 / 单 agent 绑定）需 iterative_scan 保住 topK 召回
        enableIterativeScanIfSupported();

        // 🔴 按 (模型, 维度) 分组检索：不同维度的向量不能互相比较
        //    （pgvector 会报 different vector dimensions），不同模型的向量也不在同一空间。
        //    每组各自向量化一次 query、各查一次，最后按 score 合并截断。
        List<ScoredHit> scored = new ArrayList<>();
        for (Map.Entry<EmbedKey, List<Long>> group : groupByModelAndDim(kbs).entrySet()) {
            EmbedKey key = group.getKey();
            float[] queryVector = embedQuery(key, query);
            List<ChunkVectorMapper.HitRow> rows = chunkVectorMapper.search(
                    toVectorLiteral(queryVector), group.getValue(), agentId, minScore, topK, key.dim());
            for (ChunkVectorMapper.HitRow row : rows) {
                double score = 1.0D - (row.getDistance() == null ? 1.0D : row.getDistance());
                scored.add(new ScoredHit(new HitVO(
                        Ids.str(row.getChunkId()),
                        row.getContent(),
                        Ids.str(row.getDocumentId()),
                        row.getDocumentName(),
                        Ids.str(row.getKbId()),
                        row.getKbName(),
                        score), row.getChunkId()));
            }
        }
        // 各组分别按 score 降序返回，合并后需要重新排序并截断到 topK
        scored.sort(Comparator.comparingDouble((ScoredHit s) -> s.hit().score()).reversed());
        List<HitVO> hits = new ArrayList<>();
        List<Long> hitChunkIds = new ArrayList<>();
        for (ScoredHit s : scored) {
            if (hits.size() >= topK) {
                break;
            }
            hits.add(s.hit());
            hitChunkIds.add(s.chunkId());
        }
        Float top1Score = hits.isEmpty() ? null : (float) hits.get(0).score();
        long latency = System.currentTimeMillis() - start;

        writeTrace(query, kbIds, topK, minScore, agentId, conversationId, hitChunkIds, top1Score, latency);
        return new RetrieveResultVO(query, hits.size(), top1Score, hits);
    }

    /**
     * 把目标库按 (embeddingModelId, embeddingDim) 分组。
     *
     * <p>同组 = 同一模型 + 同一维度 = 同一向量空间，可以放进一次查询里比。
     * ENV 兜底的库没有 modelId（为 null），靠维度区分。
     */
    private Map<EmbedKey, List<Long>> groupByModelAndDim(List<KnowledgeBaseEntity> kbs) {
        Map<EmbedKey, List<Long>> groups = new LinkedHashMap<>();
        for (KnowledgeBaseEntity kb : kbs) {
            Integer dim = kb.getEmbeddingDim();
            EmbedKey key = new EmbedKey(kb.getEmbeddingModelId(), dim == null ? 0 : dim);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(kb.getId());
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
            embedder = delegateEmbedder;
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
    private record EmbedKey(Long modelId, int dim) {}

    /** 命中行 + 原始 chunkId（排序时必须成对移动，trace 记录的是 chunkId） */
    private record ScoredHit(HitVO hit, Long chunkId) {}

    private void writeTrace(String query,
                            List<Long> kbIds,
                            int topK,
                            double minScore,
                            Long agentId,
                            Long conversationId,
                            List<Long> hitChunkIds,
                            Float top1Score,
                            long latencyMs) {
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
        retrieveTraceMapper.insert(trace);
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

    private String toVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 8 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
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

    private int resolveTopK(List<AgentKbBindingEntity> bindings, List<Long> kbIds) {
        int max = 0;
        for (AgentKbBindingEntity binding : bindings) {
            if (!Boolean.TRUE.equals(binding.getEnabled()) || !kbIds.contains(binding.getKnowledgeBaseId())) {
                continue;
            }
            if (binding.getTopK() != null) {
                max = Math.max(max, binding.getTopK());
            }
        }
        return max > 0 ? max : DEFAULT_TOP_K;
    }

    private double resolveMinScore(List<AgentKbBindingEntity> bindings, List<Long> kbIds) {
        Double min = null;
        for (AgentKbBindingEntity binding : bindings) {
            if (!Boolean.TRUE.equals(binding.getEnabled()) || !kbIds.contains(binding.getKnowledgeBaseId())) {
                continue;
            }
            if (binding.getScoreThreshold() != null) {
                double value = binding.getScoreThreshold().doubleValue();
                min = min == null ? value : Math.min(min, value);
            }
        }
        return min == null ? DEFAULT_MIN_SCORE : min;
    }

    private int checkTopK(Integer topK) {
        int value = topK == null ? DEFAULT_TOP_K : topK;
        if (value < 1 || value > 20) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "topK 必须为 1..20");
        }
        return value;
    }

    private double checkMinScore(Double minScore) {
        double value = minScore == null ? DEFAULT_MIN_SCORE : minScore;
        if (value < 0.0D || value > 1.0D) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "minScore 必须为 0..1");
        }
        return value;
    }
}
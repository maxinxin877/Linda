import { useState, useCallback, useEffect, useRef } from 'react';
import {
  Typography,
  Input,
  InputNumber,
  Button,
  Card,
  Tag,
  Progress,
  Space,
  Tooltip,
  theme,
} from 'antd';
import { SearchOutlined, ArrowLeftOutlined } from '@ant-design/icons';
import { useParams, useNavigate, Link } from 'react-router-dom';
import { http } from '@/utils/request';
import {
  getKnowledgeBase,
  classifyUnavailableKb,
  businessCode,
  type UnavailableKind,
} from '@/api/knowledge';
import { message } from '@/utils/message';
import EmptyState from '@/components/status/EmptyState';
import LoadingState from '@/components/status/LoadingState';
import ErrorState from '@/components/status/ErrorState';

const { Title, Text } = Typography;

interface HitItem {
  chunkId: string;
  content: string;
  /** 邻窗扩展后的完整上下文；后端未开启或未返回时为 null */
  expandedContent?: string | null;
  documentId: string;
  documentName: string;
  kbId: string;
  kbName: string;
  /** 起始页（PDF 才有） */
  pageStart?: number | null;
  /** 结束页（PDF 才有） */
  pageEnd?: number | null;
  score: number;
  /** 混合融合分；null = 未启用混合检索（α=0） */
  fusedScore?: number | null;
  /** 词法分；null = 未启用混合检索（α=0） */
  lexicalScore?: number | null;
  /** 跨向量空间检索时的名次融合分；单库通常为空 */
  rrfScore?: number | null;
}

interface RetrieveResult {
  query: string;
  returnedCount: number;
  /** 0 命中时为 null */
  top1Score: number | null;
  hits: HitItem[];
}

/** 真实生效的向量模型（按 GET /models/{id} 查，不信 KbVO 的文本快照） */
interface EmbeddingModelInfo {
  id: string;
  name: string;
  modelName: string;
  embeddingDim?: number | null;
  status: string;
}

/** 检索示例：让用户一眼知道该问什么，也省得每次手打 */
const SAMPLE_QUERIES = ['我要退钱', '快递什么时候到', '怎么开发票'];

interface SearchSnapshot {
  query: string;
  topK: number;
  minScore: number | null;
  hybridAlpha: number | null;
  /** 本次检索使用的元数据过滤条件；null 表示未启用过滤 */
  filter: Record<string, unknown> | null;
  /** 保留原始输入，供修改提示和失败重试使用 */
  filterText: string;
  effectiveMinScore: number;
  effectiveAlpha: number;
}

function retrievalErrorHint(error: unknown): string {
  switch (businessCode(error)) {
    case 40401: return '向量模型不可用，请检查模型配置、启用状态与额度后重新检索。';
    case 44003: return '向量维度不一致，请检查知识库模型与索引配置。';
    case 40000: return '检索参数无效，请检查召回条数、阈值与混合权重。';
    case 42900: return '请求过于频繁，请稍后手动重新检索。';
    default: return '检索未完成，请检查网络与模型服务后重新检索。';
  }
}

/**
 * 解析元数据过滤条件。
 * 空白和空对象都表示不启用过滤；其他非对象 JSON 均视为无效。
 */
function parseMetadataFilter(value: string): {
  filter: Record<string, unknown> | null;
  error: string | null;
} {
  if (!value.trim()) {
    return { filter: null, error: null };
  }

  let parsed: unknown;

  try {
    parsed = JSON.parse(value);
  } catch {
    return {
      filter: null,
      error: 'JSON 格式不正确，请检查引号、逗号和括号。',
    };
  }

  if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
    return {
      filter: null,
      error: '过滤条件必须是 JSON 对象，例如：{"部门":"财务"}。',
    };
  }

  const filter = parsed as Record<string, unknown>;

  return {
    filter: Object.keys(filter).length > 0 ? filter : null,
    error: null,
  };
}

function KnowledgeTestPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const { token } = theme.useToken();

  const [query, setQuery] = useState('');
  const [filterText, setFilterText] = useState('');
  const [topK, setTopK] = useState(5);

  // 阈值不传，用后端标定值（KNOWLEDGE_RETRIEVE_DEFAULT_MIN_SCORE=0.35）。
  // 后端这个值是按真实百炼 text-embedding-v4 标定的：命中 query 的 top1 在 0.359~0.725，
  // 无关 query 在 0.230~0.305，间隔在 [0.305, 0.359]，取 0.35。
  // 前端写死 0.1 会让无关问题也返回一堆低分命中（实测 "今天股市怎么样" 返回 3 条 0.16~0.17）。
  // 这里的输入框是「覆盖后端默认」用的：留空 = 用后端标定值。
  const [minScore, setMinScore] = useState<number | null>(null);

  /**
   * 混合检索权重覆盖；null = 用库级配置（库级也没配就是纯向量）。
   *
   * ⚠️ 只有这个页面能覆盖 α：后端的 retrieve-test 端点单独接受这个参数，
   * Agent 的内部检索通道不接受外部改写（否则调用方能随意改变 Agent 的检索行为）。
   */
  const [hybridAlpha, setHybridAlpha] = useState<number | null>(null);

  /**
   * 本库生效的检索参数（库级配置优先，没有则继承全局默认）。
   *
   * 用来初始化上面的输入框，并告诉用户当前生效值是多少、来自哪里。
   * 用户不填就等于用库级配置，与后端的优先级链一致。
   */
  const [kbDefaults, setKbDefaults] = useState<{
    topK: number;
    minScore: number;
    hybridAlpha: number;
    sources: { topK: boolean; minScore: boolean; hybridAlpha: boolean };
  } | null>(null);

  const [loading, setLoading] = useState(false);
  const [result, setResult] = useState<RetrieveResult | null>(null);
  // 记录哪些切片正在展示邻窗扩展内容
  const [expandedChunks, setExpandedChunks] = useState<Record<string, boolean>>({});
  const [hasSearched, setHasSearched] = useState(false);
  const [failed, setFailed] = useState(false);
  const [errorHint, setErrorHint] = useState('');
  const [kbLoading, setKbLoading] = useState(true);
  const [kbLoadFailed, setKbLoadFailed] = useState(false);
  const [kbRetry, setKbRetry] = useState(0);
  const [snapshot, setSnapshot] = useState<SearchSnapshot | null>(null);

  const searchRequestRef = useRef(0);
  const searchAbortRef = useRef<AbortController | null>(null);
  const pendingSearchRef = useRef<string | null>(null);

  /** 库读不到时的成因；null = 可读。停用的库检索本来就不该跑。 */
  const [kbUnavailable, setKbUnavailable] = useState<UnavailableKind | null>(null);

  /**
   * 本库真实生效的向量模型。
   *
   * ⚠️ 检索用的 embedding 模型由知识库绑定决定，不是每次检索可选。
   * 所以这里不是「选模型」，而是告诉用户结果是用哪个模型算的。
   */
  const [modelInfo, setModelInfo] = useState<EmbeddingModelInfo | null>(null);
  const [modelReadFailed, setModelReadFailed] = useState(false);

  /**
   * 本库实际使用的向量维度。
   * 不能用模型的默认维度代替，建库时可能会选择其他维度。
   */
  const [kbDim, setKbDim] = useState<number | null>(null);

  useEffect(() => {
    if (!id) return;

    let cancelled = false;

    setKbLoading(true);
    setKbLoadFailed(false);
    setKbUnavailable(null);
    setKbDefaults(null);
    setModelInfo(null);
    setModelReadFailed(false);
    setKbDim(null);
    setResult(null);
    setExpandedChunks({}); // 新增：切换知识库时清空邻窗展开状态
    setSnapshot(null);
    setHasSearched(false);
    setFailed(false);
    setLoading(false);

    (async () => {
      try {
        // 静默：库读不到时由本页渲染准确的空态。
        const kb = await getKnowledgeBase(id, { silent: true });

        if (cancelled) return;

        // 库级配置优先，没配则继承全局默认。
        const effTopK = kb?.effectiveTopK ?? 5;
        const effMinScore = kb?.effectiveMinScore ?? 0.35;
        const effAlpha = kb?.effectiveHybridAlpha ?? 0;

        setKbDefaults({
          topK: effTopK,
          minScore: effMinScore,
          hybridAlpha: effAlpha,
          sources: {
            topK: kb.defaultTopK != null,
            minScore: kb.defaultScoreThreshold != null,
            hybridAlpha: kb.hybridAlpha != null,
          },
        });

        // 初始化输入框：直接用生效值，避免用户看着 5 其实是 8 的错觉。
        setTopK(effTopK);
        setMinScore(null);
        setHybridAlpha(null);
        setKbLoading(false);

        if (!cancelled) {
          setKbDim(kb?.embeddingDim ?? null);
        }

        if (!kb?.embeddingModelId) return;

        try {
          const m = await http.get<EmbeddingModelInfo>(
            `/models/${kb.embeddingModelId}`,
            { silent: true },
          );

          if (!cancelled) {
            setModelInfo(m);
            setModelReadFailed(false);
          }
        } catch (error) {
          if (!cancelled) {
            setModelInfo(null);
            setModelReadFailed(true);
          }

          console.error('读取知识库关联模型失败', businessCode(error), error);
        }
      } catch (error) {
        if (cancelled) return;

        if (businessCode(error) === 44001) {
          // 查自己的停用库列表来判别知识库不可用的原因。
          const kind = await classifyUnavailableKb(id);

          if (!cancelled) {
            setKbUnavailable(kind);
          }

          return;
        }

        console.error('获取向量模型信息失败', error);
        setKbLoadFailed(true);
      } finally {
        if (!cancelled) {
          setKbLoading(false);
        }
      }
    })();

    return () => {
      cancelled = true;
      searchRequestRef.current += 1;
      searchAbortRef.current?.abort();
      pendingSearchRef.current = null;
    };
  }, [id, kbRetry]);

  const handleSearch = useCallback(
    async (keyword?: string, retrySnapshot?: SearchSnapshot) => {
      if (!id || kbLoading || kbLoadFailed || !kbDefaults) return;

      const q = (retrySnapshot?.query ?? keyword ?? query).trim();

      if (!q) {
        message.warning('请输入检索内容');
        return;
      }

      if (kbUnavailable) {
        message.warning(
          kbUnavailable === 'DISABLED'
            ? '该知识库已停用，检索不参与召回'
            : '知识库不可用，无法检索',
        );

        return;
      }

      // 重试时沿用上次提交的解析结果；普通检索则校验当前输入。
      // 空输入和空对象都表示不启用过滤。
      const submittedFilterText = retrySnapshot?.filterText ?? filterText;

      const filterResult = retrySnapshot
        ? { filter: retrySnapshot.filter, error: null }
        : parseMetadataFilter(submittedFilterText);

      if (filterResult.error) {
        message.warning(filterResult.error);
        return;
      }

      const parsedFilter = filterResult.filter;

      const submitted: SearchSnapshot = retrySnapshot ?? {
        query: q,
        topK,
        minScore,
        hybridAlpha,
        filter: parsedFilter,
        filterText: submittedFilterText,
        effectiveMinScore: minScore ?? kbDefaults.minScore,
        effectiveAlpha: hybridAlpha ?? kbDefaults.hybridAlpha,
      };

      if (
        !Number.isInteger(submitted.topK)
        || submitted.topK < 1
        || submitted.topK > 20
        || (
          submitted.minScore != null
          && (
            !Number.isFinite(submitted.minScore)
            || submitted.minScore < 0
            || submitted.minScore > 1
          )
        )
        || (
          submitted.hybridAlpha != null
          && (
            !Number.isFinite(submitted.hybridAlpha)
            || submitted.hybridAlpha < 0
            || submitted.hybridAlpha > 1
          )
        )
      ) {
        message.warning('请检查参数：TopK 为 1–20 的整数，阈值与混合权重为 0–1。');
        return;
      }

      const fingerprint = JSON.stringify([id, submitted]);

      if (pendingSearchRef.current === fingerprint) return;

      const requestId = ++searchRequestRef.current;

      searchAbortRef.current?.abort();
      pendingSearchRef.current = fingerprint;

      const controller = new AbortController();
      searchAbortRef.current = controller;

      try {
        setLoading(true);
        setHasSearched(true);
        setFailed(false);
        setResult(null);
        setExpandedChunks({});
        setSnapshot(submitted);

        if (keyword) {
          setQuery(keyword);
        }

        const res = await http.post<RetrieveResult>(
          `/knowledge-bases/${id}/retrieve-test`,
          {
            query: q,
            topK: submitted.topK,

            // minScore 为空就不传这个字段，走后端默认阈值。
            ...(submitted.minScore !== null
              ? { minScore: submitted.minScore }
              : {}),

            // hybridAlpha 为空就不传，走库级配置。
            ...(submitted.hybridAlpha !== null
              ? { hybridAlpha: submitted.hybridAlpha }
              : {}),

            // 有过滤条件才传 filter。
            ...(submitted.filter && Object.keys(submitted.filter).length > 0
              ? { filter: submitted.filter }
              : {}),
          },
          { silent: true, signal: controller.signal },
        );

        if (requestId !== searchRequestRef.current) return;

        setResult(res);
      } catch (error) {
        if (requestId !== searchRequestRef.current) return;

        if (businessCode(error) === 44001) {
          const kind = await classifyUnavailableKb(id);

          if (requestId === searchRequestRef.current) {
            setKbUnavailable(kind);
          }

          return;
        }

        console.error('检索失败', error);
        setErrorHint(retrievalErrorHint(error));
        setFailed(true);
        setResult(null);
      } finally {
        if (requestId === searchRequestRef.current) {
          pendingSearchRef.current = null;
          setLoading(false);
        }
      }
    },
    [
      query,
      filterText,
      topK,
      minScore,
      hybridAlpha,
      id,
      kbUnavailable,
      kbDefaults,
      kbLoading,
      kbLoadFailed,
    ],
  );

  const hits = result?.hits || [];

  // 有结果且非 0 命中时，top1 就是第一条的分数。
  const top1 = result?.top1Score ?? null;

  // 每次输入变化都会重新校验，用于在输入框下方即时显示错误。
  const filterValidation = parseMetadataFilter(filterText);

  const draftChanged = snapshot && (
    query.trim() !== snapshot.query
    || topK !== snapshot.topK
    || minScore !== snapshot.minScore
    || hybridAlpha !== snapshot.hybridAlpha
    || filterText.trim() !== snapshot.filterText.trim()
  );

  const resetDefaults = () => {
    if (!kbDefaults) return;

    setTopK(kbDefaults.topK);
    setMinScore(null);
    setHybridAlpha(null);
  };

  return (
    <div style={{ maxWidth: 1000, margin: '0 auto' }}>
      {/* 头部：返回 + 标题 */}
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          gap: 8,
          marginBottom: 24,
        }}
      >
        <Button
          type="text"
          icon={<ArrowLeftOutlined />}
          onClick={() => navigate(-1)}
          aria-label="返回"
        />

        <Title level={2} style={{ margin: 0 }}>
          检索测试
        </Title>
      </div>

      {/* 检索输入区 */}
      <Card
        styles={{ body: { padding: 16 } }}
        style={{ borderRadius: 12, marginBottom: 24 }}
      >
        <form
          onSubmit={(event) => {
            event.preventDefault();
            void handleSearch();
          }}
          aria-label="知识库检索测试"
        >
          <label
            htmlFor="kb-test-query"
            style={{ display: 'block', marginBottom: 8 }}
          >
            测试问题
          </label>

          <Space.Compact style={{ width: '100%', marginBottom: 12 }}>
            <Input
              id="kb-test-query"
              name="query"
              size="large"
              placeholder="请输入你想测试的问题，例如：退货政策是什么？"
              prefix={<SearchOutlined />}
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              onPressEnter={(event) => {
                event.preventDefault();

                if (!event.nativeEvent.isComposing) {
                  void handleSearch();
                }
              }}
            />

            <Button
              size="large"
              type="primary"
              htmlType="submit"
              aria-busy={loading}
              disabled={kbLoading || kbLoadFailed || !!kbUnavailable}
            >
              立即检索
            </Button>
          </Space.Compact>
        </form>

        {/* 元数据过滤条件 */}
        <div style={{ marginBottom: 16 }}>
          <label
            htmlFor="kb-test-filter"
            style={{ display: 'block', marginBottom: 8 }}
          >
            元数据过滤条件（JSON，可选）
          </label>

          <Input.TextArea
            id="kb-test-filter"
            name="filter"
            value={filterText}
            onChange={(event) => setFilterText(event.target.value)}
            placeholder={'例如：{\n  "部门": "财务",\n  "年份": 2026\n}'}
            autoSize={{ minRows: 2, maxRows: 5 }}
            aria-describedby="kb-test-filter-help"
            status={filterValidation.error ? 'error' : undefined}
          />

          {filterValidation.error ? (
            <Text
              id="kb-test-filter-help"
              type="danger"
              role="alert"
              style={{
                display: 'block',
                fontSize: 12,
                marginTop: 4,
              }}
            >
              {filterValidation.error}
            </Text>
          ) : (
            <Text
              id="kb-test-filter-help"
              type="secondary"
              style={{
                display: 'block',
                fontSize: 12,
                marginTop: 4,
              }}
            >
              留空或输入空对象 {'{}'} 表示不过滤；只接受 JSON 对象。过滤采用元数据包含匹配，值的类型也必须一致。
            </Text>
          )}
        </div>

        <Space wrap size={12}>
          <Tooltip
            title={
              kbDefaults
                ? `本次最多返回的命中条数（1~20）。当前生效 ${kbDefaults.topK}，${
                    kbDefaults.sources.topK ? '来自本库配置' : '继承全局默认'
                  }`
                : '本次最多返回的命中条数（1~20）'
            }
          >
            <InputNumber
              aria-label="召回条数 TopK"
              size="small"
              min={1}
              max={20}
              step={1}
              value={topK}
              onChange={(v) => setTopK(
                typeof v === 'number' ? v : (kbDefaults?.topK ?? 5),
              )}
              addonBefore="TopK"
              style={{ width: 130 }}
            />
          </Tooltip>

          <Tooltip
            title={
              kbDefaults
                ? `相似度阈值。不同向量模型的分数分布差异很大，换模型后需重新标定。当前生效 ${kbDefaults.minScore}，${
                    kbDefaults.sources.minScore ? '来自本库配置' : '继承全局默认'
                  }`
                : '相似度阈值：留空则用后端标定值（0.35，按当前向量模型实测标定）'
            }
          >
            <InputNumber
              aria-label="相似度阈值"
              size="small"
              min={0}
              max={1}
              step={0.05}
              placeholder={kbDefaults ? String(kbDefaults.minScore) : '默认'}
              value={minScore}
              onChange={(v) => setMinScore(typeof v === 'number' ? v : null)}
              addonBefore="阈值"
              style={{ width: 150 }}
            />
          </Tooltip>

          <Tooltip
            title={
              kbDefaults
                ? `混合检索权重。0 = 纯向量；越大越看重关键词精确命中。当前生效 ${kbDefaults.hybridAlpha}，${
                    kbDefaults.sources.hybridAlpha ? '来自本库配置' : '继承全局默认'
                  }。只在本页可临时覆盖。`
                : '混合检索权重：0 = 纯向量。留空则用库级配置'
            }
          >
            <InputNumber
              aria-label="混合检索权重"
              size="small"
              min={0}
              max={1}
              step={0.05}
              placeholder={kbDefaults ? String(kbDefaults.hybridAlpha) : '默认'}
              value={hybridAlpha}
              onChange={(v) => setHybridAlpha(typeof v === 'number' ? v : null)}
              addonBefore="混合 α"
              style={{ width: 160 }}
            />
          </Tooltip>

          <Button onClick={resetDefaults} disabled={!kbDefaults}>
            恢复本库默认
          </Button>
        </Space>

        {kbDefaults && (
          <div
            data-testid="retrieve-defaults"
            style={{
              marginTop: 8,
              fontSize: 12,
              color: token.colorTextTertiary,
            }}
          >
            库默认：TopK：{kbDefaults.topK}（
            {kbDefaults.sources.topK ? '本库配置' : '全局默认'}） /{' '}
            阈值：{kbDefaults.minScore}（
            {kbDefaults.sources.minScore ? '本库配置' : '全局默认'}） /{' '}
            混合 α：{kbDefaults.hybridAlpha}（
            {kbDefaults.sources.hybridAlpha ? '本库配置' : '全局默认'}）。
            本页修改仅用于测试，不保存到知识库。
          </div>
        )}

        <div
          style={{
            marginTop: 12,
            fontSize: 13,
            color: token.colorTextTertiary,
          }}
        >
          试试：
          {SAMPLE_QUERIES.map((s) => (
            <Button
              key={s}
              type="link"
              size="small"
              style={{ padding: '0 8px', fontSize: 13 }}
              onClick={() => void handleSearch(s)}
              disabled={kbLoading || kbLoadFailed || !!kbUnavailable}
            >
              {s}
            </Button>
          ))}
        </div>

        {/* 本库使用的向量模型 */}
        {modelReadFailed && (
          <div role="status" style={{ marginBottom: 16 }}>
            <Text type="warning">
              当前账号无法读取知识库关联的向量模型。请联系管理员核查模型归属，或用自己的模型新建知识库。
            </Text>
          </div>
        )}

        {modelInfo && (
          <div
            style={{
              marginTop: 12,
              paddingTop: 12,
              borderTop: `1px solid ${token.colorBorderSecondary}`,
              display: 'flex',
              alignItems: 'center',
              gap: 8,
              flexWrap: 'wrap',
            }}
          >
            <Text type="secondary" style={{ fontSize: 13 }}>
              向量模型
            </Text>

            <Tag color="processing">{modelInfo.name}</Tag>

            <Text type="secondary" style={{ fontSize: 13 }}>
              {modelInfo.modelName}
              {kbDim
                ? ` · 本库 ${kbDim} 维`
                : modelInfo.embeddingDim
                  ? ` · ${modelInfo.embeddingDim} 维`
                  : ''}
            </Text>

            {modelInfo.status !== 'active' && (
              <Tag color="error">模型已停用，检索不可用</Tag>
            )}
          </div>
        )}
      </Card>

      {snapshot && !kbUnavailable && (
        <div
          data-testid="retrieve-snapshot"
          style={{ marginBottom: 16 }}
        >
          <Text type="secondary">
            {loading ? '正在检索' : '上次提交'}：
            {snapshot.query} · TopK {snapshot.topK} · 阈值{' '}
            {snapshot.effectiveMinScore} · 混合 α {snapshot.effectiveAlpha}
          </Text>

          {draftChanged && (
            <div>
              <Text type="warning">
                参数或问题已修改，以下结果仍对应上次提交。
              </Text>
            </div>
          )}
        </div>
      )}

      {/* 结果区 */}
      {kbLoading ? (
        <LoadingState mode="card" />
      ) : kbLoadFailed ? (
        <ErrorState
          title="知识库信息加载失败"
          description="请重试加载后再检索，避免使用错误的默认参数。"
          onRetry={() => setKbRetry((n) => n + 1)}
        />
      ) : loading ? (
        <LoadingState mode="card" />
      ) : kbUnavailable === 'DISABLED' ? (
        <EmptyState
          type="custom"
          title="该知识库已停用"
          description="停用后该库不再参与检索召回，检索测试不会有结果。可到详情页重新启用。"
          action={
            <Button
              type="primary"
              onClick={() => navigate(`/app/knowledge/${id}`)}
            >
              去详情页重新启用
            </Button>
          }
        />
      ) : kbUnavailable === 'MISSING' ? (
        <EmptyState
          type="custom"
          title="知识库不可用"
          description="它可能已被删除，或你没有访问权限。"
          action={
            <Button
              type="primary"
              onClick={() => navigate('/app/knowledge')}
            >
              返回知识库列表
            </Button>
          }
        />
      ) : failed ? (
        <div role="alert">
          <Text type="danger">{errorHint}</Text>

          <Space style={{ marginTop: 12 }}>
            <Button
              onClick={() => void handleSearch(undefined, snapshot ?? undefined)}
            >
              重新检索
            </Button>

            <Link to={`/app/knowledge/${id}`}>
              检查文档与切片
            </Link>
          </Space>
        </div>
      ) : !hasSearched ? (
        <EmptyState
          type="search"
          title="尚未检索"
          description="输入问题，测试你的知识库检索能力"
        />
      ) : hits.length === 0 ? (
        <EmptyState
          type="search"
          title="本次没有命中切片"
          description={
            snapshot?.filter && Object.keys(snapshot.filter).length > 0
              ? '当前启用了元数据过滤，但没有文档满足这些条件。请检查过滤字段和值（包括数据类型），或放宽过滤条件后重新检索。'
              : '请确认文档已就绪、切片已启用；也可调整问题表述或阈值，再手动检索。'
          }
          action={
            <Space>
              <Button onClick={resetDefaults}>
                恢复本库默认
              </Button>

              <Link to={`/app/knowledge/${id}`}>
                检查文档与切片
              </Link>
            </Space>
          }
        />
      ) : (
        <>
          <div
            role="status"
            aria-live="polite"
            style={{ marginBottom: 12 }}
          >
            本次命中 {hits.length} 个切片，来自{' '}
            {new Set(hits.map((hit) => hit.documentId)).size} 篇文档。
          </div>

          {/* 命中概览：把后端给的 returnedCount / top1Score 摆出来 */}
          <div
            style={{
              display: 'flex',
              gap: 12,
              marginBottom: 16,
              flexWrap: 'wrap',
            }}
          >
            <Card
              size="small"
              style={{ borderRadius: 12, flex: '0 0 140px' }}
              styles={{ body: { padding: '12px 16px' } }}
            >
              <div
                style={{
                  fontSize: 12,
                  color: token.colorTextTertiary,
                }}
              >
                命中条数
              </div>

              <div
                style={{
                  fontSize: 24,
                  fontWeight: 500,
                  color: token.colorText,
                }}
              >
                {result?.returnedCount ?? 0}
              </div>
            </Card>

            <Card
              size="small"
              style={{ borderRadius: 12, flex: '0 0 140px' }}
              styles={{ body: { padding: '12px 16px' } }}
            >
              <div
                style={{
                  fontSize: 12,
                  color: token.colorTextTertiary,
                }}
              >
                命中文档数
              </div>

              <div
                style={{
                  fontSize: 24,
                  fontWeight: 500,
                  color: token.colorText,
                }}
              >
                {new Set(hits.map((hit) => hit.documentId)).size}
              </div>
            </Card>

            <Card
              size="small"
              style={{ borderRadius: 12, flex: '0 0 160px' }}
              styles={{ body: { padding: '12px 16px' } }}
            >
              <div
                style={{
                  fontSize: 12,
                  color: token.colorTextTertiary,
                }}
              >
                最高相似度
              </div>

              <div
                style={{
                  fontSize: 24,
                  fontWeight: 500,
                  color: token.colorText,
                }}
              >
                {top1 !== null ? top1.toFixed(3) : '-'}
              </div>
            </Card>
          </div>

          <Text
            type="secondary"
            style={{
              display: 'block',
              marginBottom: 12,
              fontSize: 12,
            }}
          >
            结果可能来自文档切片或 FAQ 问答；同一文档可能贡献多条。相似度是原始向量分，开启混合检索后按融合分排序。
          </Text>

          <div
            style={{
              display: 'flex',
              flexDirection: 'column',
              gap: 12,
            }}
          >
            {hits.map((item, index) => {
              // QA 命中复用普通 HitVO，不额外提供 kind 字段；按约定识别 qa: 前缀。
              const isQaHit = item.chunkId.startsWith('qa:');
              return (
              <Card
                key={item.chunkId}
                styles={{ body: { padding: '16px 20px' } }}
                style={{ borderRadius: 12 }}
              >
                <div
                  style={{
                    display: 'flex',
                    justifyContent: 'space-between',
                    alignItems: 'center',
                    marginBottom: 12,
                    gap: 12,
                  }}
                >
                  <Space size={8}>
                    <Tag color={index === 0 ? 'success' : 'default'}>
                      Top {index + 1}
                    </Tag>

                    {isQaHit && <Tag color="purple">问答</Tag>}
                    <Text strong ellipsis style={{ maxWidth: 280 }}>
                      {isQaHit ? '问答' : item.documentName}
                    </Text>

                    {item.kbName && (
                      <Tooltip title={`知识库 ID：${item.kbId}`}>
                        <Tag color="processing">{item.kbName}</Tag>
                      </Tooltip>
                    )}

                    {item.pageStart != null && (
                      <Tag color="default">
                        第 {item.pageStart}
                        {item.pageEnd != null && item.pageEnd !== item.pageStart
                          ? `-${item.pageEnd}`
                          : ''} 页
                      </Tag>
                    )}

                    {/* 从检索结果直接跳转到对应切片 */}
                    {!isQaHit && (
                      <Link
                        to={`/app/knowledge/documents/${item.documentId}/chunks?kbId=${item.kbId}&chunkId=${item.chunkId}`}
                        style={{ fontSize: 13, whiteSpace: 'nowrap' }}
                      >
                        查看切片
                      </Link>
                    )}
                  </Space>

                  <div
                    style={{
                      width: 180,
                      textAlign: 'right',
                      flexShrink: 0,
                    }}
                  >
                    <Text
                      type="secondary"
                      style={{ fontSize: 12, marginRight: 8 }}
                    >
                      相似度
                    </Text>

                    <Tooltip title={`原始分值 ${item.score}`}>
                      <Progress
                        percent={Math.min(
                          100,
                          Math.max(0, Number((item.score * 100).toFixed(2))),
                        )}
                        size="small"
                        strokeColor={token.colorPrimary}
                        format={() => item.score.toFixed(3)}
                      />
                    </Tooltip>

                    {/* 混合检索开启时才展示融合分和词法分 */}
                    {item.fusedScore != null && (
                      <Tooltip
                        title={`融合分 = α·词法分 + (1-α)·相似度。向量分 ${item.score.toFixed(3)}，词法分 ${
                          item.lexicalScore != null
                            ? item.lexicalScore.toFixed(3)
                            : '0.000'
                        }`}
                      >
                        <div
                          style={{
                            fontSize: 12,
                            color: token.colorTextTertiary,
                            marginTop: 2,
                          }}
                        >
                          融合分 {item.fusedScore.toFixed(3)}
                          {item.lexicalScore != null
                            && ` · 词法分 ${item.lexicalScore.toFixed(3)}`}
                        </div>
                      </Tooltip>
                    )}

                    {item.rrfScore != null && (
                      <Text
                        type="secondary"
                        style={{ display: 'block', fontSize: 12 }}
                      >
                        排序依据：RRF {item.rrfScore.toFixed(3)}
                      </Text>
                    )}
                  </div>
                </div>

                {/* 邻窗扩展标识与切换按钮 */}
                {item.expandedContent != null
                  && item.expandedContent.trim() !== '' && (
                    <div
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        gap: 8,
                        marginBottom: 8,
                      }}
                    >
                      <Tag color="success">已扩展邻窗</Tag>

                      <Button
                        type="link"
                        size="small"
                        style={{ padding: 0 }}
                        onClick={() => {
                          setExpandedChunks((prev) => ({
                            ...prev,
                            [item.chunkId]: !prev[item.chunkId],
                          }));
                        }}
                      >
                        {expandedChunks[item.chunkId]
                          ? '收起扩展内容'
                          : '查看扩展内容'}
                      </Button>
                    </div>
                  )}

                {/* 默认展示原始切片，点击后才展示扩展内容 */}
                <div
                  style={{
                    fontSize: 14,
                    lineHeight: '22px',
                    color: token.colorText,
                    background: token.colorFillQuaternary,
                    padding: 12,
                    borderRadius: 8,
                    whiteSpace: 'pre-wrap',
                    wordBreak: 'break-word',
                  }}
                >
                  {expandedChunks[item.chunkId] && item.expandedContent
                    ? item.expandedContent
                    : item.content}
                </div>
              </Card>
              );
            })}
          </div>
        </>
      )}
    </div>
  );
}

export default KnowledgeTestPage;
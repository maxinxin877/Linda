import { useState, useCallback, useEffect } from 'react';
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
import { getKnowledgeBase } from '@/api/knowledge';
import { message } from '@/utils/message';
import EmptyState from '@/components/status/EmptyState';
import LoadingState from '@/components/status/LoadingState';
import ErrorState from '@/components/status/ErrorState';

const { Title, Text } = Typography;

interface HitItem {
  chunkId: string;
  content: string;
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
  /** 跨库检索的 RRF 融合排序分；单库场景为 null */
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

function KnowledgeTestPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const { token } = theme.useToken();

  const [query, setQuery] = useState('');
  const [topK, setTopK] = useState(5);
  // ⚠️ 阈值不传，用后端标定值（KNOWLEDGE_RETRIEVE_DEFAULT_MIN_SCORE=0.35）。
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
   * <p>用来初始化上面的输入框，并告诉用户当前生效值是多少、来自哪里。
   * 用户不填就等于用库级配置，与后端的优先级链一致。
   */
  const [kbDefaults, setKbDefaults] = useState<{
    topK: number;
    minScore: number;
    hybridAlpha: number;
    fromLibrary: boolean;
  } | null>(null);
  const [loading, setLoading] = useState(false);
  const [result, setResult] = useState<RetrieveResult | null>(null);
  const [hasSearched, setHasSearched] = useState(false);
  const [failed, setFailed] = useState(false);

  /**
   * 本库真实生效的向量模型。
   *
   * ⚠️ 检索用的 embedding 模型由**知识库绑定**决定，不是每次检索可选
   *    （后端 RetrieveDTO 只有 query/kbIds/topK/minScore/agentId/conversationId）。
   *    所以这里不是「选模型」，而是「告诉用户结果是用哪个模型算的」——
   *    不同模型的分数分布差异很大，调阈值时必须知道用的是哪个。
   */
  const [modelInfo, setModelInfo] = useState<EmbeddingModelInfo | null>(null);
  /**
   * 本库实际使用的向量维度。
   *
   * ⚠️ 不能用模型的默认维度代替：建库时可以在模型支持的档位里换维度，
   *    模型的默认维度不等于库的真实维度，显示错了会误导用户调阈值。
   */
  const [kbDim, setKbDim] = useState<number | null>(null);

  useEffect(() => {
    if (!id) return;
    let cancelled = false;
    (async () => {
      try {
        const kb = await getKnowledgeBase(id);
        if (cancelled) return;
        // 库级生效值：库级配置优先，没配则继承全局默认（后端已算好）
        const effTopK = kb?.effectiveTopK ?? 5;
        const effMinScore = kb?.effectiveMinScore ?? 0.35;
        const effAlpha = kb?.effectiveHybridAlpha ?? 0;
        const fromLibrary =
          kb?.defaultTopK !== null &&
          kb?.defaultTopK !== undefined &&
          kb?.defaultScoreThreshold !== null &&
          kb?.defaultScoreThreshold !== undefined;
        setKbDefaults({
          topK: effTopK,
          minScore: effMinScore,
          hybridAlpha: effAlpha,
          fromLibrary,
        });
        // 初始化输入框：直接用生效值，避免用户「看着 5 其实是 8」的错觉
        setTopK(effTopK);
        setMinScore(effMinScore);
        setHybridAlpha(null);

        if (!cancelled) setKbDim(kb?.embeddingDim ?? null);

        if (!kb?.embeddingModelId) return;
        const m = await http.get<EmbeddingModelInfo>(`/models/${kb.embeddingModelId}`);
        if (!cancelled) setModelInfo(m);
      } catch (error) {
        // 模型信息拿不到不影响检索本身，只是不展示
        console.error('获取向量模型信息失败', error);
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [id]);

  const handleSearch = useCallback(
    async (keyword?: string) => {
      const q = (keyword ?? query).trim();
      if (!q) {
        message.warning('请输入检索内容');
        return;
      }

      try {
        setLoading(true);
        setHasSearched(true);
        setFailed(false);
        if (keyword) setQuery(keyword);

        const res = await http.post<RetrieveResult>(`/knowledge-bases/${id}/retrieve-test`, {
          query: q,
          topK,
          // minScore 为空就不传这个字段，走后端默认阈值
          ...(minScore !== null ? { minScore } : {}),
          // hybridAlpha 为空就不传：走库级配置（库级也没配就是纯向量）
          ...(hybridAlpha !== null ? { hybridAlpha } : {}),
        });

        setResult(res);
      } catch (error) {
        console.error('检索失败', error);
        setFailed(true);
        setResult(null);
      } finally {
        setLoading(false);
      }
    },
    [query, topK, minScore, hybridAlpha, id]
  );

  const hits = result?.hits || [];
  // 有结果且非 0 命中时，top1 就是第一条的分数
  const top1 = result?.top1Score ?? null;

  return (
    <div style={{ maxWidth: 1000, margin: '0 auto' }}>
      {/* 头部：返回 + 标题 */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 24 }}>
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
      <Card styles={{ body: { padding: 16 } }} style={{ borderRadius: 12, marginBottom: 24 }}>
        <Space.Compact style={{ width: '100%', marginBottom: 12 }}>
          <Input
            size="large"
            placeholder="请输入你想测试的问题，例如：退货政策是什么？"
            prefix={<SearchOutlined />}
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onPressEnter={() => void handleSearch()}
          />
          <Button size="large" type="primary" loading={loading} onClick={() => void handleSearch()}>
            立即检索
          </Button>
        </Space.Compact>

        <Space wrap size={12}>
          <Tooltip
            title={
              kbDefaults
                ? `本次最多返回的命中条数（1~20）。当前生效 ${kbDefaults.topK}，${
                    kbDefaults.fromLibrary ? '来自本库配置' : '继承全局默认'
                  }`
                : '本次最多返回的命中条数（1~20）'
            }
          >
            <InputNumber
              size="small"
              min={1}
              max={20}
              step={1}
              value={topK}
              onChange={(v) => setTopK(typeof v === 'number' ? v : (kbDefaults?.topK ?? 5))}
              addonBefore="TopK"
              style={{ width: 130 }}
            />
          </Tooltip>
          <Tooltip
            title={
              kbDefaults
                ? `相似度阈值。不同向量模型的分数分布差异很大，换模型后需重新标定。当前生效 ${kbDefaults.minScore}，${
                    kbDefaults.fromLibrary ? '来自本库配置' : '继承全局默认'
                  }`
                : '相似度阈值：留空则用后端标定值（0.35，按当前向量模型实测标定）'
            }
          >
            <InputNumber
              size="small"
              min={0}
              max={1}
              step={0.05}
              placeholder="默认"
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
                    kbDefaults.fromLibrary ? '来自本库配置' : '继承全局默认'
                  }。只在本页可临时覆盖。`
                : '混合检索权重：0 = 纯向量。留空则用库级配置'
            }
          >
            <InputNumber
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
        </Space>

        {kbDefaults && (
          <div style={{ marginTop: 8, fontSize: 12, color: token.colorTextTertiary }}>
            当前生效：召回 {kbDefaults.topK} 条 / 阈值 {kbDefaults.minScore} / 混合 α{' '}
            {kbDefaults.hybridAlpha}
            （{kbDefaults.fromLibrary ? '本库配置' : '继承全局默认'}）
          </div>
        )}

        <div style={{ marginTop: 12, fontSize: 13, color: token.colorTextTertiary }}>
          试试：
          {SAMPLE_QUERIES.map((s) => (
            <Button
              key={s}
              type="link"
              size="small"
              style={{ padding: '0 8px', fontSize: 13 }}
              onClick={() => void handleSearch(s)}
            >
              {s}
            </Button>
          ))}
        </div>

        {/* 本库使用的向量模型：分数分布随模型而异，调阈值前得先知道用的是哪个 */}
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

      {/* 结果区 */}
      {loading && !result ? (
        <LoadingState mode="card" />
      ) : failed ? (
        <ErrorState type="network" onRetry={() => void handleSearch()} />
      ) : !hasSearched ? (
        <EmptyState
          type="search"
          title="尚未检索"
          description="输入问题，测试你的知识库检索能力"
        />
      ) : hits.length === 0 ? (
        <EmptyState type="search" />
      ) : (
        <>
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
              <div style={{ fontSize: 12, color: token.colorTextTertiary }}>命中条数</div>
              <div style={{ fontSize: 24, fontWeight: 500, color: token.colorText }}>
                {result?.returnedCount ?? 0}
              </div>
            </Card>
            <Card
              size="small"
              style={{ borderRadius: 12, flex: '0 0 160px' }}
              styles={{ body: { padding: '12px 16px' } }}
            >
              <div style={{ fontSize: 12, color: token.colorTextTertiary }}>最高相似度</div>
              <div style={{ fontSize: 24, fontWeight: 500, color: token.colorText }}>
                {top1 !== null ? top1.toFixed(3) : '-'}
              </div>
            </Card>
          </div>

          <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            {hits.map((item, index) => (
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
                    <Tag color={index === 0 ? 'success' : 'default'}>Top {index + 1}</Tag>
                    <Text strong ellipsis style={{ maxWidth: 280 }}>
                      {item.documentName}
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
                    {/* 从「检索到什么」直接跳到「这段切片长什么样 / 是否被禁用」。
                        同时带上 chunkId，切片页会自动定位并高亮到具体那一片 */}
                    <Link
                      to={`/app/knowledge/documents/${item.documentId}/chunks?kbId=${item.kbId}&chunkId=${item.chunkId}`}
                      style={{ fontSize: 13, whiteSpace: 'nowrap' }}
                    >
                      查看切片
                    </Link>
                  </Space>
                  <div style={{ width: 180, textAlign: 'right', flexShrink: 0 }}>
                    <Text type="secondary" style={{ fontSize: 12, marginRight: 8 }}>
                      相似度（原始分）
                    </Text>
                    <Tooltip title={`原始分值 ${item.score}`}>
                      <Progress
                        percent={Number((item.score * 100).toFixed(2))}
                        size="small"
                        strokeColor={token.colorPrimary}
                        format={(p) => (p ?? 0).toFixed(1)}
                      />
                    </Tooltip>
                    {/* 排序依据与原始相似度分开展示，避免混淆跨库/混合检索排序 */}
                    {item.rrfScore != null ? (
                      <Tooltip title="跨库检索使用 RRF 融合分作为排序依据">
                        <div style={{ fontSize: 12, color: token.colorTextTertiary, marginTop: 2 }}>
                          排序依据：RRF {item.rrfScore.toFixed(3)}
                        </div>
                      </Tooltip>
                    ) : item.fusedScore != null ? (
                      <Tooltip
                        title={`融合分 = α·词法分 + (1-α)·相似度。向量分 ${item.score.toFixed(3)}，词法分 ${
                          item.lexicalScore != null ? item.lexicalScore.toFixed(3) : '0.000'
                        }`}
                      >
                        <div style={{ fontSize: 12, color: token.colorTextTertiary, marginTop: 2 }}>
                          排序依据：融合分 {item.fusedScore.toFixed(3)}
                          {item.lexicalScore != null && ` · 词法分 ${item.lexicalScore.toFixed(3)}`}
                        </div>
                      </Tooltip>
                    ) : null}
                  </div>
                </div>

                <div
                  style={{
                    fontSize: 14,
                    lineHeight: '22px',
                    color: token.colorText,
                    // 浅填充底：走主题 token（colorFillQuaternary），不写死色值
                    background: token.colorFillQuaternary,
                    padding: 12,
                    borderRadius: 8,
                    whiteSpace: 'pre-wrap',
                    wordBreak: 'break-word',
                  }}
                >
                  {item.content}
                </div>
              </Card>
            ))}
          </div>
        </>
      )}
    </div>
  );
}

export default KnowledgeTestPage;

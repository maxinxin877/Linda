import { useState, useEffect, useCallback, useRef } from 'react';
import {
  Typography,
  Button,
  Card,
  Space,
  Tag,
  Modal,
  Form,
  Input,
  Switch,
  Tooltip,
  Pagination,
  Select,
  theme,
} from 'antd';
import { ArrowLeftOutlined, PlusOutlined } from '@ant-design/icons';
import { useParams, useNavigate, useSearchParams } from 'react-router-dom';
import { http } from '@/utils/request';
import { businessCode } from '@/api/knowledge';
import { message } from '@/utils/message';
import { ConfirmDelete } from '@/utils/confirm';
import EmptyState from '@/components/status/EmptyState';
import LoadingState from '@/components/status/LoadingState';
import ErrorState from '@/components/status/ErrorState';

const { Title, Text } = Typography;

interface ChunkItem {
  chunkId: string;
  chunkOrd: number;
  content: string;
  charCount: number;
  /** 起始页（PDF 才有） */
  pageStart?: number | null;
  /** 结束页（PDF 才有） */
  pageEnd?: number | null;
  enabled: boolean;
}

/** 每页条数（服务端分页，后端单页上限 100） */
const PAGE_SIZE = 10;

/** 切片摘要默认展示长度 */
const CHUNK_PREVIEW_LENGTH = 30;

/** 启用状态筛选选项 */
type EnabledFilter = 'all' | 'enabled' | 'disabled';

function ChunkManagePage() {
  const { docId } = useParams();
  const navigate = useNavigate();

  const [searchParams] = useSearchParams();
  const kbId = searchParams.get('kbId');
  const highlightChunkId = searchParams.get('chunkId');

  const { token } = theme.useToken();

  const [data, setData] = useState<ChunkItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  /** 业务错误（44001）：文档/库读不到，不是网络问题 */
  const [loadNotFound, setLoadNotFound] = useState(false);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(PAGE_SIZE);
  const [positionPage, setPositionPage] = useState<number | null>(null);
  const [loadedPage, setLoadedPage] = useState<string | null>(null);
  const [loadedFilter, setLoadedFilter] = useState<string | null>(null);
  const requestIdRef = useRef(0);
  const enabledTotalRequestRef = useRef(0);
  const [positionError, setPositionError] = useState<'missing' | 'network' | null>(null);
  const [positionRetry, setPositionRetry] = useState(0);
  const [positionReadyKey, setPositionReadyKey] = useState<string | null>(null);

  /** 已展开全文的切片 ID，互不影响 */
  const [expandedChunkIds, setExpandedChunkIds] = useState<Set<string>>(
    () => new Set()
  );

  // ---------- 筛选 ----------

  /** 输入框的值（每敲一个字都改它） */
  const [keywordInput, setKeywordInput] = useState('');
  /** 实际下推给后端的关键词（去抖后的值） */
  const [keyword, setKeyword] = useState('');
  const [enabledFilter, setEnabledFilter] = useState<EnabledFilter>('all');
  /** 文档内「已启用切片」的总数：列表接口的 total 是筛选后的数，要单独拿一次 */
  const [enabledTotal, setEnabledTotal] = useState<number | null>(null);
  const [documentTotal, setDocumentTotal] = useState<number | null>(null);
  const [pendingChunks, setPendingChunks] = useState<Set<string>>(() => new Set());
  const pendingChunksRef = useRef(new Set<string>());
  const submitRef = useRef(false);
  const documentGenerationRef = useRef(0);
  const [mutationVersion, setMutationVersion] = useState(0);

  const [isModalOpen, setIsModalOpen] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [editingChunk, setEditingChunk] = useState<ChunkItem | null>(null);
  const [originalContent, setOriginalContent] = useState<string>('');
  const [form] = Form.useForm();

  useEffect(() => {
    setEnabledTotal(null);
    setDocumentTotal(null);
    setPendingChunks(new Set());
    pendingChunksRef.current = new Set();
    submitRef.current = false;
    setSubmitting(false);
    setIsModalOpen(false);
    setEditingChunk(null);
    return () => { documentGenerationRef.current += 1; };
  }, [docId]);

  const beginChunkWrite = (chunkId: string) => {
    if (pendingChunksRef.current.has(chunkId)) return false;
    pendingChunksRef.current.add(chunkId);
    setPendingChunks(new Set(pendingChunksRef.current));
    return true;
  };
  const finishChunkWrite = (chunkId: string) => {
    pendingChunksRef.current.delete(chunkId);
    setPendingChunks(new Set(pendingChunksRef.current));
  };

  // ---------- 获取切片 ----------

  const fetchChunks = useCallback(async () => {
    if (!docId) return;
    // 命中跳转先拿目标页，避免默认第 1 页的响应抢在定位结果前渲染。
    if (highlightChunkId && !positionError
        && positionReadyKey !== `${docId}:${highlightChunkId}:${pageSize}`) return;
    const requestId = ++requestIdRef.current;

    try {
      setLoading(true);
      setLoadFailed(false);
      setLoadNotFound(false);
      setLoadedPage(null);
      setLoadedFilter(null);

      const res = await http.get<{ list: ChunkItem[]; total: number }>(
        `/documents/${docId}/chunks`,
        {
          // 静默：业务错误由本页渲染准确的空态，而不是弹一个红 toast
          // 再叠一个「网络异常」——44001 不是网络问题。
          silent: true,
          // 真分页 + 服务端筛选：原来「拉 100 条再本地过滤」在切片超 100 条时会漏结果，
          // 而且过滤与分页无法共存（过滤后的条数与页数都是假的）
          params: {
            page,
            pageSize,
            keyword: keyword || undefined,
            enabled: enabledFilter === 'all' ? undefined : enabledFilter === 'enabled',
          },
        }
      );

      if (requestId !== requestIdRef.current) return;
      setData(res?.list || []);
      setTotal(res?.total || 0);
      setLoadedPage(`${docId}:${page}:${pageSize}`);
      setLoadedFilter(`${keyword}:${enabledFilter}`);
    } catch (error) {
      if (requestId !== requestIdRef.current) return;
      console.error('获取切片列表失败', error);
      // 40400 = 文档不存在（文档被删 / 库已停用，文档查不到）；
      // 44001 = 知识库不存在 / 不属于当前用户。两者都不是网络问题。
      const code = businessCode(error);
      if (code === 44001 || code === 40400) {
        setLoadNotFound(true);
      } else {
        setLoadFailed(true);
      }
    } finally {
      if (requestId === requestIdRef.current) setLoading(false);
    }
  }, [docId, page, pageSize, keyword, enabledFilter,
    highlightChunkId, positionError, positionReadyKey]);

  useEffect(() => {
    void fetchChunks();
    return () => {
      // 文档、分页或筛选变化后，旧请求即使先返回也不能改写当前列表。
      requestIdRef.current += 1;
    };
  }, [fetchChunks, mutationVersion]);

  // ---------- 分页与筛选 ----------

  /**
   * 关键词去抖：改成服务端筛选后，每敲一个字母就是一次请求。
   * 300ms 是「输入停顿就提交」的常规阈值。
   */
  useEffect(() => {
    const timer = window.setTimeout(() => {
      const trimmed = keywordInput.trim();
      setKeyword((prev) => (prev === trimmed ? prev : trimmed));
    }, 300);
    return () => window.clearTimeout(timer);
  }, [keywordInput]);

  /**
   * 已启用切片的总数：pageSize=1 只取 total。
   * 切文档时拉一次，启停/删除后再拉一次 —— 否则「已启用 X / 共 Y」会与列表对不上。
   */
  const refreshEnabledTotal = useCallback(async () => {
    if (!docId) return;
    const requestId = ++enabledTotalRequestRef.current;
    try {
      const [enabled, all] = await Promise.allSettled([
        http.get<{ total: number }>(`/documents/${docId}/chunks`, {
        // 静默：这是个计数探针，拉不到就把计数置空，不值得为它弹一个红框
        silent: true,
        params: { page: 1, pageSize: 1, enabled: true },
        }),
        http.get<{ total: number }>(`/documents/${docId}/chunks`, {
          silent: true, params: { page: 1, pageSize: 1 },
        }),
      ]);
      if (requestId !== enabledTotalRequestRef.current) return;
      setEnabledTotal(enabled.status === 'fulfilled' ? enabled.value?.total ?? null : null);
      setDocumentTotal(all.status === 'fulfilled' ? all.value?.total ?? null : null);
    } catch {
      if (requestId === enabledTotalRequestRef.current) {
        setEnabledTotal(null);
        setDocumentTotal(null);
      }
    }
  }, [docId]);

  useEffect(() => {
    void refreshEnabledTotal();
    return () => {
      enabledTotalRequestRef.current += 1;
    };
  }, [refreshEnabledTotal, mutationVersion]);

  /**
   * 筛选与分页全部在服务端（后端 keyword / enabled / page / pageSize）。
   * 本地不再过滤、也不再切片 —— 真分页下本地切片会把数据切错。
   */
  const hasFilter = keyword.trim() !== '' || enabledFilter !== 'all';
  const locating = Boolean(highlightChunkId && !positionError
    && positionReadyKey !== `${docId}:${highlightChunkId}:${pageSize}`);

  // 当前页可能被删空（删到最后一页只剩 0 条）→ 回退一页，避免停在空白页
  useEffect(() => {
    if (loading) return;
    // 命中定位刚切页时，total 仍属于旧页；等目标页响应后再判断是否越界。
    if (highlightChunkId && positionError === null && (
        positionReadyKey !== `${docId}:${highlightChunkId}:${pageSize}`
        || positionPage === null
        || loadedPage !== `${docId}:${page}:${pageSize}`)) return;
    const maxPage = Math.max(1, Math.ceil(total / pageSize));
    if (page > maxPage) setPage(maxPage);
  }, [total, pageSize, page, loading, highlightChunkId, positionPage,
    positionReadyKey, positionError, loadedPage, docId]);

  // ---------- 检索命中定位 ----------

  /** 位置查询按活跃切片排序计数，软删留下的 chunkOrd 空洞不会让页码算错。 */
  useEffect(() => {
    if (!highlightChunkId || !docId) return;
    let cancelled = false;
    setPositionReadyKey(null);
    setPositionPage(null);
    setPositionError(null);
    setLoadedPage(null);
    setLoadedFilter(null);
    setKeywordInput('');
    setKeyword('');
    setEnabledFilter('all');
    http
      .get<{ page: number; chunkOrd: number }>(`/documents/${docId}/chunks/${highlightChunkId}/position`, {
        silent: true,
        params: { pageSize },
      })
      .then((res) => {
        if (cancelled) return;
        setPositionPage(res.page);
        setPage(res.page);
        setPositionReadyKey(`${docId}:${highlightChunkId}:${pageSize}`);
      })
      .catch((error) => {
        if (cancelled) return;
        console.error('定位命中切片失败', error);
        const code = businessCode(error);
        setPositionError(code === 40400 || code === 44001 ? 'missing' : 'network');
      });
    return () => {
      cancelled = true;
    };
  }, [highlightChunkId, docId, pageSize, positionRetry]);

  useEffect(() => {
    if (!highlightChunkId || positionError || loadFailed || loadNotFound
        || positionReadyKey !== `${docId}:${highlightChunkId}:${pageSize}`
        || positionPage !== page
        || loading || hasFilter
        || loadedPage !== `${docId}:${page}:${pageSize}`
        || loadedFilter !== ':all') return;
    if (!data.some((chunk) => chunk.chunkId === highlightChunkId)) {
      setPositionError('missing');
      return;
    }
    const timer = window.setTimeout(() => {
      document.getElementById(`chunk-${highlightChunkId}`)
        ?.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }, 120);
    return () => window.clearTimeout(timer);
  }, [highlightChunkId, positionError, loadFailed, loadNotFound, positionReadyKey,
    positionPage, page, pageSize,
    docId, loading, loadedPage, loadedFilter, hasFilter, data]);

  const resetFilters = () => {
    setKeywordInput('');
    setKeyword('');
    setEnabledFilter('all');
    setPage(1);
  };

  // ---------- 展开 / 收起全文 ----------

  const toggleChunkExpanded = (chunkId: string) => {
    setExpandedChunkIds((prev) => {
      const next = new Set(prev);

      if (next.has(chunkId)) {
        next.delete(chunkId);
      } else {
        next.add(chunkId);
      }

      return next;
    });
  };

  // ---------- 新增 ----------

  const handleAdd = () => {
    setEditingChunk(null);
    setOriginalContent('');
    form.resetFields();
    form.setFieldsValue({ enabled: true });
    setIsModalOpen(true);
  };

  // ---------- 编辑 ----------

  const handleEdit = (item: ChunkItem) => {
    if (pendingChunksRef.current.has(item.chunkId)) return;
    setEditingChunk(item);
    setOriginalContent(item.content);
    form.setFieldsValue({
      content: item.content,
      enabled: item.enabled,
    });
    setIsModalOpen(true);
  };

  // ---------- 提交（新增 / 编辑共用）----------

  const handleOk = async () => {
    if (submitRef.current) return;
    submitRef.current = true;
    const generation = documentGenerationRef.current;
    const chunkId = editingChunk?.chunkId;
    let acquired = false;
    try {
      const values = await form.validateFields();
      if (generation !== documentGenerationRef.current) return;
      if (chunkId) {
        acquired = beginChunkWrite(chunkId);
        if (!acquired) return;
      }
      setSubmitting(true);

      if (editingChunk) {
        await http.put(`/documents/chunks/${editingChunk.chunkId}`, {
          content: values.content,
        });

      } else {
        await http.post(`/documents/${docId}/chunks`, {
          content: values.content,
          enabled: values.enabled !== false,
        });

      }

      if (generation !== documentGenerationRef.current) return;
      message.success(editingChunk ? '保存成功' : '新增成功');
      setIsModalOpen(false);
      form.resetFields();
      setMutationVersion((n) => n + 1);
    } catch (error) {
      console.error('切片操作失败', error);
    } finally {
      if (generation === documentGenerationRef.current) {
        submitRef.current = false;
        setSubmitting(false);
        if (acquired && chunkId) finishChunkWrite(chunkId);
      }
    }
  };

  // ---------- 启用 / 禁用 ----------

  const handleToggleEnabled = async (
    item: ChunkItem,
    enabled: boolean
  ) => {
    if (!beginChunkWrite(item.chunkId)) return;
    const generation = documentGenerationRef.current;
    try {
      await http.patch(`/documents/chunks/${item.chunkId}/enabled`, {
        enabled,
      });

      if (generation !== documentGenerationRef.current) return;
      message.success(
        enabled
          ? '切片已启用'
          : '切片已禁用（不再参与检索召回）'
      );

      setMutationVersion((n) => n + 1);
    } catch (error) {
      console.error('切换切片启用状态失败', error);
    } finally {
      if (generation === documentGenerationRef.current) finishChunkWrite(item.chunkId);
    }
  };

  // ---------- 删除 ----------

  const handleDelete = (chunkId: string) => {
    if (pendingChunksRef.current.has(chunkId)) return;
    const generation = documentGenerationRef.current;
    ConfirmDelete(
      async () => {
        if (generation !== documentGenerationRef.current || !beginChunkWrite(chunkId)) return;
        try {
          await http.delete(`/documents/chunks/${chunkId}`);
          if (generation !== documentGenerationRef.current) return;
          message.success('删除成功');
          setMutationVersion((n) => n + 1);
        } catch (error) {
          console.error('删除切片失败', error);
        } finally {
          if (generation === documentGenerationRef.current) finishChunkWrite(chunkId);
        }
      },
      '确认删除该切片？',
      '删除后该切片内容与向量都会被移除，将不再参与检索召回。'
    );
  };

  return (
    <div style={{ maxWidth: 1000, margin: '0 auto' }}>
      {/* 头部：返回 + 标题 + 统计 */}
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          gap: 8,
          marginBottom: 8,
        }}
      >
        <Button
          type="text"
          icon={<ArrowLeftOutlined />}
          onClick={() =>
            kbId
              ? navigate(`/app/knowledge/${kbId}`)
              : navigate(-1)
          }
          aria-label="返回"
        />

        <Title level={2} style={{ margin: 0 }}>
          切片管理
        </Title>
      </div>

      <Text
        type="secondary"
        style={{ display: 'block', marginBottom: 24 }}
      >
          {hasFilter ? (
            <>匹配 {total} 个切片（共 {documentTotal ?? '—'} 个）</>
          ) : (
            <>共 {documentTotal ?? total} 个切片
              {enabledTotal !== null ? `，其中 ${enabledTotal} 个参与检索召回` : ''}
            </>
          )}
      </Text>

      {highlightChunkId && positionError && (
        <div role="status" style={{ marginBottom: 16 }}>
          <Text type="secondary">
            {positionError === 'missing'
              ? '目标切片不可访问或已更新，请从检索结果重新打开。'
              : '定位切片失败，请重试。'}
          </Text>
          {positionError === 'network' && (
            <Button type="link" onClick={() => setPositionRetry((count) => count + 1)}>
              重试定位
            </Button>
          )}
        </div>
      )}

      {/* 筛选工具栏 */}
      <div
        style={{
          display: 'flex',
          gap: 12,
          marginBottom: 16,
          flexWrap: 'wrap',
          alignItems: 'center',
        }}
      >
        <Input
          allowClear
          placeholder="搜索切片内容"
          value={keywordInput}
          onChange={(e) => {
            // 只改输入框，真实请求由去抖 effect 发出
            setKeywordInput(e.target.value);
            setPage(1);
          }}
          style={{ width: 260 }}
        />

        <Select
          value={enabledFilter}
          onChange={(v) => {
            setEnabledFilter(v);
            setPage(1);
          }}
          style={{ width: 140 }}
          options={[
            { value: 'all', label: '全部状态' },
            { value: 'enabled', label: '已启用' },
            { value: 'disabled', label: '已禁用' },
          ]}
        />

        {hasFilter && (
          <>
            <Text type="secondary" style={{ fontSize: 13 }}>
              匹配 {total} 个切片
            </Text>

            <Button
              type="link"
              size="small"
              onClick={resetFilters}
            >
              清除筛选
            </Button>
          </>
        )}

        <div style={{ marginLeft: 'auto' }}>
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={handleAdd}
          >
            新增切片
          </Button>
        </div>
      </div>

      {/* 切片列表 */}
      {locating || (!loadFailed && !loadNotFound && highlightChunkId
        && !positionError && loadedPage !== `${docId}:${page}:${pageSize}`)
        || (loading && data.length === 0) ? (
        <LoadingState mode="card" />
      ) : loadNotFound ? (
        <ErrorState
          type="notfound"
          title="切片不可访问"
          description="文档可能已被删除，或所属知识库已停用 / 你没有访问权限。"
          onRetry={() => void fetchChunks()}
        />
      ) : loadFailed ? (
        <ErrorState
          type="network"
          onRetry={() => void fetchChunks()}
        />
      ) : data.length === 0 && hasFilter ? (
        <EmptyState
          type="search"
          title="没有匹配的切片"
          description="换个关键词或清除筛选条件再试"
          action={
            <Button onClick={resetFilters}>清除筛选</Button>
          }
        />
      ) : data.length === 0 ? (
        <EmptyState
          type="list"
          title="暂无切片"
          description="该文档还没有生成切片"
        />
      ) : (
        <>
          <div
            style={{
              display: 'flex',
              flexDirection: 'column',
              gap: 12,
            }}
          >
            {data.map((item) => {
              const highlighted = item.chunkId === highlightChunkId;
              const expanded = expandedChunkIds.has(item.chunkId);
              const needsExpand =
                item.content.length > CHUNK_PREVIEW_LENGTH;

              const displayContent =
                expanded || !needsExpand
                  ? item.content
                  : `${item.content
                      .slice(0, CHUNK_PREVIEW_LENGTH)
                      .trimEnd()}...`;

              return (
                <Card
                  key={item.chunkId}
                  id={`chunk-${item.chunkId}`}
                  styles={{ body: { padding: '16px 20px' } }}
                  style={{
                    borderRadius: 12,
                    border: highlighted
                      ? `1px solid ${token.colorPrimary}`
                      : undefined,
                    background: highlighted
                      ? token.colorPrimaryBg
                      : undefined,
                    scrollMarginTop: 80,
                  }}
                >
                  {/* 切片信息与操作 */}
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
                      <Tag color={item.enabled ? 'blue' : 'default'}>
                        切片 #{item.chunkOrd + 1}
                      </Tag>

                      <Text type="secondary" style={{ fontSize: 12 }}>
                        {item.charCount} 字符
                      </Text>

                      {item.pageStart != null && (
                        <Tag color="default" style={{ fontSize: 12 }}>
                          第 {item.pageStart}
                          {item.pageEnd != null && item.pageEnd !== item.pageStart
                            ? `-${item.pageEnd}`
                            : ''} 页
                        </Tag>
                      )}

                      {!item.enabled && (
                        <Tag color="error">已禁用</Tag>
                      )}
                    </Space>

                    <Space size={4}>
                      <Tooltip
                        title={
                          item.enabled
                            ? '禁用后不再参与检索召回'
                            : '启用后重新参与检索召回'
                        }
                      >
                        <Switch
                          aria-label={`切片 #${item.chunkOrd + 1} 参与检索`}
                          loading={pendingChunks.has(item.chunkId)}
                          disabled={pendingChunks.has(item.chunkId)}
                          size="small"
                          checked={item.enabled}
                          onChange={(checked) =>
                            void handleToggleEnabled(item, checked)
                          }
                        />
                      </Tooltip>

                      <Button
                        type="link"
                        size="small"
                        disabled={pendingChunks.has(item.chunkId)}
                        onClick={() => handleEdit(item)}
                      >
                        编辑
                      </Button>

                      <Button
                        type="link"
                        size="small"
                        danger
                        disabled={pendingChunks.has(item.chunkId)}
                        onClick={() => handleDelete(item.chunkId)}
                      >
                        删除
                      </Button>
                    </Space>
                  </div>

                  {/* 切片正文：默认摘要，按需展开 */}
                  <div>
                    <Text
                      style={{
                        display: 'block',
                        fontSize: 14,
                        lineHeight: '22px',
                        color: token.colorText,
                        whiteSpace: 'pre-wrap',
                        wordBreak: 'break-word',
                      }}
                    >
                      {displayContent}
                    </Text>

                    {needsExpand && (
                      <Button
                        type="link"
                        size="small"
                        style={{
                          padding: 0,
                          marginTop: 6,
                          height: 'auto',
                          fontSize: 13,
                        }}
                        onClick={() =>
                          toggleChunkExpanded(item.chunkId)
                        }
                      >
                        {expanded ? '收起全文' : '展开全文'}
                      </Button>
                    )}
                  </div>
                </Card>
              );
            })}
          </div>

          {/* 分页 */}
          {total > pageSize && (
            <div
              style={{
                display: 'flex',
                justifyContent: 'flex-end',
                marginTop: 16,
              }}
            >
              <Pagination
                current={page}
                pageSize={pageSize}
                total={total}
                size="small"
                showSizeChanger
                pageSizeOptions={['10', '20', '50', '100']}
                showTotal={(t, range) =>
                  `第 ${range[0]}-${range[1]} 条 / 共 ${t} 条`
                }
                onChange={(p, ps) => {
                  setPage(p);
                  if (ps !== pageSize) {
                    setPageSize(ps);
                    setPage(1);
                  }
                }}
              />
            </div>
          )}
        </>
      )}

      {/* 新增 / 编辑弹窗 */}
      <Modal
        title={
          editingChunk
            ? `编辑切片 #${editingChunk.chunkOrd + 1}`
            : '新增切片'
        }
        open={isModalOpen}
        closable={!submitting}
        maskClosable={!submitting}
        keyboard={!submitting}
        cancelButtonProps={{ disabled: submitting }}
        onOk={handleOk}
        confirmLoading={submitting}
        onCancel={() => {
          setIsModalOpen(false);
          form.resetFields();
        }}
        okText={editingChunk ? '保存修改' : '确认新增'}
        cancelText="取消"
        width={720}
      >
        <Form
          layout="vertical"
          form={form}
          disabled={submitting}
          style={{ marginTop: 24 }}
        >
          <Form.Item
            label="切片内容"
            name="content"
            rules={[
              { required: true, message: '切片内容不能为空' },
              { whitespace: true, message: '切片内容不能只有空白字符' },
              { max: 20000, message: '切片内容不能超过 20000 字符' },
            ]}
          >
            <Input.TextArea
              rows={10}
              placeholder={
                editingChunk
                  ? '请输入修改后的切片内容...'
                  : '请输入要新增的切片内容...'
              }
              showCount
              maxLength={20000}
            />
          </Form.Item>

          {!editingChunk && (
            <Form.Item
              label="是否启用"
              name="enabled"
              valuePropName="checked"
              extra="禁用的切片不参与检索召回，内容与向量仍然保留"
            >
              <Switch
                checkedChildren="启用"
                unCheckedChildren="禁用"
              />
            </Form.Item>
          )}

          {/* 编辑态：原文对照 */}
          {editingChunk && (
            <details style={{ marginBottom: 16 }}>
              <summary
                style={{
                  fontSize: 13,
                  color: token.colorTextSecondary,
                  cursor: 'pointer',
                  marginBottom: 8,
                }}
              >
                查看修改前的原文
              </summary>

              <Text
                style={{
                  display: 'block',
                  fontSize: 13,
                  lineHeight: '22px',
                  color: token.colorTextTertiary,
                  whiteSpace: 'pre-wrap',
                  wordBreak: 'break-word',
                  background: token.colorFillQuaternary,
                  borderRadius: 8,
                  padding: 12,
                  maxHeight: 200,
                  overflow: 'auto',
                }}
              >
                {originalContent}
              </Text>
            </details>
          )}

          <div
            style={{
              fontSize: 12,
              color: token.colorTextTertiary,
            }}
          >
            {editingChunk ? (
              <>
                保存后后端会在同一事务里重算向量：会调用一次向量模型接口，可能需要几秒，
                若向量服务不可用则本次修改会失败并回滚（原文保持不变）。
                内容变化也会改变这条切片的召回表现，请确认改动符合预期。
              </>
            ) : (
              '新增的切片会追加到文档末尾，并同步写入向量。'
            )}
          </div>
        </Form>
      </Modal>
    </div>
  );
}

export default ChunkManagePage;

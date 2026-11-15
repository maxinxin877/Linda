import { useState, useEffect, useCallback, useMemo } from 'react';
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
  enabled: boolean;
}

/** 后端单页上限 100；一页取全量，前端分页 */
const MAX_CHUNKS = 100;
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
  const [page, setPage] = useState(1);

  /** 已展开全文的切片 ID，互不影响 */
  const [expandedChunkIds, setExpandedChunkIds] = useState<Set<string>>(
    () => new Set()
  );

  // ---------- 筛选 ----------

  const [keyword, setKeyword] = useState('');
  const [enabledFilter, setEnabledFilter] = useState<EnabledFilter>('all');

  const [isModalOpen, setIsModalOpen] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [editingChunk, setEditingChunk] = useState<ChunkItem | null>(null);
  const [originalContent, setOriginalContent] = useState<string>('');
  const [form] = Form.useForm();

  // ---------- 获取切片 ----------

  const fetchChunks = useCallback(async () => {
    if (!docId) return;

    try {
      setLoading(true);
      setLoadFailed(false);

      const res = await http.get<{ list: ChunkItem[]; total: number }>(
        `/documents/${docId}/chunks`,
        { params: { page: 1, pageSize: MAX_CHUNKS } }
      );

      setData(res?.list || []);
      setTotal(res?.total || 0);
    } catch (error) {
      console.error('获取切片列表失败', error);
      setLoadFailed(true);
    } finally {
      setLoading(false);
    }
  }, [docId]);

  useEffect(() => {
    void fetchChunks();
  }, [fetchChunks]);

  // ---------- 分页与筛选 ----------

  const filtered = useMemo(() => {
    const kw = keyword.trim().toLowerCase();

    return data.filter((c) => {
      if (enabledFilter === 'enabled' && !c.enabled) return false;
      if (enabledFilter === 'disabled' && c.enabled) return false;
      if (kw && !c.content.toLowerCase().includes(kw)) return false;
      return true;
    });
  }, [data, keyword, enabledFilter]);

  const paged = useMemo(() => {
    const start = (page - 1) * PAGE_SIZE;
    return filtered.slice(start, start + PAGE_SIZE);
  }, [filtered, page]);

  // 过滤后数据变少时，自动回退到有效页
  useEffect(() => {
    const maxPage = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
    if (page > maxPage) setPage(maxPage);
  }, [filtered.length, page]);

  // ---------- 检索命中定位 ----------

  useEffect(() => {
    if (!highlightChunkId || data.length === 0) return;

    const idx = data.findIndex((c) => c.chunkId === highlightChunkId);
    if (idx < 0) return;

    const targetPage = Math.floor(idx / PAGE_SIZE) + 1;

    if (targetPage !== page) {
      setPage(targetPage);
      return;
    }

    const timer = window.setTimeout(() => {
      const el = document.getElementById(`chunk-${highlightChunkId}`);
      el?.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }, 120);

    return () => window.clearTimeout(timer);
  }, [highlightChunkId, data, page]);

  const enabledCount = useMemo(
    () => data.filter((c) => c.enabled).length,
    [data]
  );

  const hasFilter = keyword.trim() !== '' || enabledFilter !== 'all';

  const resetFilters = () => {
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
    try {
      const values = await form.validateFields();
      setSubmitting(true);

      if (editingChunk) {
        await http.put(`/documents/chunks/${editingChunk.chunkId}`, {
          content: values.content,
        });

        message.success('保存成功');
      } else {
        await http.post(`/documents/${docId}/chunks`, {
          content: values.content,
          enabled: values.enabled !== false,
        });

        message.success('新增成功');
      }

      setIsModalOpen(false);
      form.resetFields();
      void fetchChunks();
    } catch (error) {
      console.error('切片操作失败', error);
    } finally {
      setSubmitting(false);
    }
  };

  // ---------- 启用 / 禁用 ----------

  const handleToggleEnabled = async (
    item: ChunkItem,
    enabled: boolean
  ) => {
    try {
      await http.patch(`/documents/chunks/${item.chunkId}/enabled`, {
        enabled,
      });

      message.success(
        enabled
          ? '切片已启用'
          : '切片已禁用（不再参与检索召回）'
      );

      void fetchChunks();
    } catch (error) {
      console.error('切换切片启用状态失败', error);
    }
  };

  // ---------- 删除 ----------

  const handleDelete = (chunkId: string) => {
    ConfirmDelete(
      async () => {
        try {
          await http.delete(`/documents/chunks/${chunkId}`);
          message.success('删除成功');
          void fetchChunks();
        } catch (error) {
          console.error('删除切片失败', error);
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
        共 {total} 个切片，其中 {enabledCount} 个参与检索召回
        {total > data.length ? `（当前加载 ${data.length} 条）` : ''}
      </Text>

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
          value={keyword}
          onChange={(e) => {
            setKeyword(e.target.value);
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
              匹配 {filtered.length} 个切片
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
      {loading && data.length === 0 ? (
        <LoadingState mode="card" />
      ) : loadFailed ? (
        <ErrorState
          type="network"
          onRetry={() => void fetchChunks()}
        />
      ) : data.length === 0 ? (
        <EmptyState
          type="list"
          title="暂无切片"
          description="该文档还没有生成切片"
        />
      ) : filtered.length === 0 ? (
        <EmptyState
          type="search"
          title="没有匹配的切片"
          description="换个关键词或清除筛选条件再试"
          action={
            <Button onClick={resetFilters}>清除筛选</Button>
          }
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
            {paged.map((item) => {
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
                        onClick={() => handleEdit(item)}
                      >
                        编辑
                      </Button>

                      <Button
                        type="link"
                        size="small"
                        danger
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
          {filtered.length > PAGE_SIZE && (
            <div
              style={{
                display: 'flex',
                justifyContent: 'flex-end',
                marginTop: 16,
              }}
            >
              <Pagination
                current={page}
                pageSize={PAGE_SIZE}
                total={filtered.length}
                size="small"
                showSizeChanger={false}
                showTotal={(t, range) =>
                  `第 ${range[0]}-${range[1]} 条 / 共 ${t} 条`
                }
                onChange={setPage}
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
          style={{ marginTop: 24 }}
        >
          <Form.Item
            label="切片内容"
            name="content"
            rules={[
              { required: true, message: '切片内容不能为空' },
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

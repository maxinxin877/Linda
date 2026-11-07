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

/** 后端单页上限 100；一页取全量，前端分页（与详情页文档列表同一口径） */
const MAX_CHUNKS = 100;
const PAGE_SIZE = 10;

/** 启用状态筛选选项 */
type EnabledFilter = 'all' | 'enabled' | 'disabled';

function ChunkManagePage() {
  const { docId } = useParams();
  const navigate = useNavigate();
  // 所属知识库 ID 从 URL 查参数拿（后端没有「单文档详情」端点，切片接口也不返回 kbId）。
  // 有它才能确定「返回」该去哪；没有就退回浏览历史。
  const [searchParams] = useSearchParams();
  const kbId = searchParams.get('kbId');
  /**
   * 检索测试页跳过来时带的 chunkId：定位到具体那一片并高亮。
   * 没有它就当普通列表看。
   */
  const highlightChunkId = searchParams.get('chunkId');
  const { token } = theme.useToken();

  const [data, setData] = useState<ChunkItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);
  const [page, setPage] = useState(1);

  // ---------- 筛选 ----------
  // 内容关键词（输入即时过滤，不打接口）
  const [keyword, setKeyword] = useState('');
  // 启用状态：全部 / 已启用 / 已禁用
  const [enabledFilter, setEnabledFilter] = useState<EnabledFilter>('all');

  const [isModalOpen, setIsModalOpen] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  // null = 新增模式；有值 = 编辑模式
  const [editingChunk, setEditingChunk] = useState<ChunkItem | null>(null);
  // 编辑时的原文快照：用于「修改前后对比」，避免用户凭记忆改
  const [originalContent, setOriginalContent] = useState<string>('');
  const [form] = Form.useForm();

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

  // ---------- 分页 ----------

  /**
   * 前端过滤：关键词（内容包含，忽略大小写）+ 启用状态。
   * 切片总量最多 100 条（后端单页上限），一次拉全量后本地过滤，无需打接口。
   */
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

  // 过滤后数据变少时（比如删到当前页为空）回退一页，避免停在空白页
  useEffect(() => {
    const maxPage = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
    if (page > maxPage) setPage(maxPage);
  }, [filtered.length, page]);

  /**
   * 定位到检索命中的那一片：
   * 1. 找到它在全量列表里的下标 → 算出它应该在哪一页 → 切过去
   * 2. 切页后滚动到视口中央并高亮
   */
  useEffect(() => {
    if (!highlightChunkId || data.length === 0) return;
    const idx = data.findIndex((c) => c.chunkId === highlightChunkId);
    if (idx < 0) return;
    const targetPage = Math.floor(idx / PAGE_SIZE) + 1;
    if (targetPage !== page) {
      setPage(targetPage);
      return; // 等切页完成，下一个 effect 会继续滚动
    }
    // 等 DOM 渲染出来再滚动
    const timer = window.setTimeout(() => {
      const el = document.getElementById(`chunk-${highlightChunkId}`);
      el?.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }, 120);
    return () => window.clearTimeout(timer);
  }, [highlightChunkId, data, page]);

  const enabledCount = useMemo(() => data.filter((c) => c.enabled).length, [data]);

  /** 是否有筛选生效（用于区分「无切片」与「筛选无结果」） */
  const hasFilter = keyword.trim() !== '' || enabledFilter !== 'all';

  const resetFilters = () => {
    setKeyword('');
    setEnabledFilter('all');
    setPage(1);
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
    form.setFieldsValue({ content: item.content, enabled: item.enabled });
    setIsModalOpen(true);
  };

  // ---------- 提交（新增 / 编辑共用）----------

  const handleOk = async () => {
    try {
      const values = await form.validateFields();
      setSubmitting(true);

      if (editingChunk) {
        // 编辑模式：PUT /documents/chunks/{chunkId}
        // 🔴 后端会在同一事务里重算向量（内容变了向量必须跟着变）
        await http.put(`/documents/chunks/${editingChunk.chunkId}`, {
          content: values.content,
        });
        message.success('保存成功');
      } else {
        // 新增模式：POST /documents/{docId}/chunks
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
      // 业务错误码（44002 状态非法 / 40400 不存在）已由 request 拦截器统一提示
      console.error('切片操作失败', error);
    } finally {
      setSubmitting(false);
    }
  };

  // ---------- 启用 / 禁用 ----------

  const handleToggleEnabled = async (item: ChunkItem, enabled: boolean) => {
    try {
      await http.patch(`/documents/chunks/${item.chunkId}/enabled`, { enabled });
      message.success(enabled ? '切片已启用' : '切片已禁用（不再参与检索召回）');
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
      <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 8 }}>
        <Button
          type="text"
          icon={<ArrowLeftOutlined />}
          onClick={() =>
            // 有 kbId 就回该库详情页；没有（直接打开 URL）退回历史，
            // 否则 navigate(-1) 会把用户带出应用。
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
      <Text type="secondary" style={{ display: 'block', marginBottom: 24 }}>
        共 {total} 个切片，其中 {enabledCount} 个参与检索召回
        {total > data.length ? `（当前加载 ${data.length} 条）` : ''}
      </Text>

      {/* 筛选工具栏：关键词 + 启用状态 */}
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
            <Button type="link" size="small" onClick={resetFilters}>
              清除筛选
            </Button>
          </>
        )}
        <div style={{ marginLeft: 'auto' }}>
          <Button type="primary" icon={<PlusOutlined />} onClick={handleAdd}>
            新增切片
          </Button>
        </div>
      </div>

      {loading && data.length === 0 ? (
        <LoadingState mode="card" />
      ) : loadFailed ? (
        <ErrorState type="network" onRetry={() => void fetchChunks()} />
      ) : data.length === 0 ? (
        <EmptyState type="list" title="暂无切片" description="该文档还没有生成切片" />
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
          <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            {paged.map((item) => {
              const highlighted = item.chunkId === highlightChunkId;
              return (
              <Card
                key={item.chunkId}
                id={`chunk-${item.chunkId}`}
                styles={{ body: { padding: '16px 20px' } }}
                style={{
                  borderRadius: 12,
                  // 检索跳转过来的那一片：主色边框 + 淡主色背景，一眼能找到
                  border: highlighted
                    ? `1px solid ${token.colorPrimary}`
                    : undefined,
                  background: highlighted ? token.colorPrimaryBg : undefined,
                  scrollMarginTop: 80,
                }}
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
                    <Tag color={item.enabled ? 'blue' : 'default'}>
                      切片 #{item.chunkOrd + 1}
                    </Tag>
                    <Text type="secondary" style={{ fontSize: 12 }}>
                      {item.charCount} 字符
                    </Text>
                    {!item.enabled && <Tag color="error">已禁用</Tag>}
                  </Space>
                  <Space size={4}>
                    <Tooltip title={item.enabled ? '禁用后不再参与检索召回' : '启用后重新参与检索召回'}>
                      <Switch
                        size="small"
                        checked={item.enabled}
                        onChange={(checked) => void handleToggleEnabled(item, checked)}
                      />
                    </Tooltip>
                    {/* 规范：文字按钮不用图标 */}
                    <Button type="link" size="small" onClick={() => handleEdit(item)}>
                      编辑
                    </Button>
                    <Button type="link" size="small" danger onClick={() => handleDelete(item.chunkId)}>
                      删除
                    </Button>
                  </Space>
                </div>
                <Text
                  style={{
                    fontSize: 14,
                    lineHeight: '22px',
                    color: token.colorText,
                    whiteSpace: 'pre-wrap',
                    wordBreak: 'break-word',
                  }}
                >
                  {item.content}
                </Text>
              </Card>
              );
            })}
          </div>

          {filtered.length > PAGE_SIZE && (
            <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 16 }}>
              <Pagination
                current={page}
                pageSize={PAGE_SIZE}
                total={filtered.length}
                size="small"
                showSizeChanger={false}
                showTotal={(t, range) => `第 ${range[0]}-${range[1]} 条 / 共 ${t} 条`}
                onChange={setPage}
              />
            </div>
          )}
        </>
      )}

      <Modal
        title={editingChunk ? `编辑切片 #${editingChunk.chunkOrd + 1}` : '新增切片'}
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
        <Form layout="vertical" form={form} style={{ marginTop: 24 }}>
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
              placeholder={editingChunk ? '请输入修改后的切片内容...' : '请输入要新增的切片内容...'}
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
              <Switch checkedChildren="启用" unCheckedChildren="禁用" />
            </Form.Item>
          )}

          {/* 编辑态：原文对照，避免用户凭记忆改 */}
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

          <div style={{ fontSize: 12, color: token.colorTextTertiary }}>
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

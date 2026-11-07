import { Button, Row, Col, Typography, Tag, Modal, Form, Input, Select, Dropdown, Pagination, Tooltip, Divider, theme } from 'antd';
import {
  DatabaseOutlined,
  PlusOutlined,
  MoreOutlined,
  EditOutlined,
  DeleteOutlined,
  PauseCircleOutlined,
} from '@ant-design/icons';
import HoverCard from '@/components/cssComponents/HoverCard';
import LoadingState from '@/components/status/LoadingState';
import EmptyState from '@/components/status/EmptyState';
import ErrorState from '@/components/status/ErrorState';
import EmbeddingProbeHint from '@/components/EmbeddingProbeHint';
import { ConfirmDelete } from '@/utils/confirm';
import { message } from '@/utils/message';
import { http, ApiError } from '@/utils/request';
import { modelApi } from '@/api/model';
import type { ModelConfig } from '@/types/model';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';

const { Title, Text } = Typography;

/** 卡片墙每页条数：xl 断点 4 列 × 3 行 */
const PAGE_SIZE = 12;

/** 搜索输入防抖：避免每次按键都打接口 */
const SEARCH_DEBOUNCE_MS = 300;

/** 与后端 KbVO 对齐（minicoze-server knowledge/vo/KbVO.java） */
interface KnowledgeBaseItem {
  kbId: string;
  name: string;
  description: string | null;
  embeddingModelId: string | null;
  embeddingModel: string | null;
  embeddingDim: number | null;
  status: string;
  /** ⚠️ 后端仅统计已 READY 的文档，见 KbVO 注释 */
  documentCount: number;
  createdAt: string;
  /** 最后更新时间：改名/改描述/状态变更/文档增删都会刷新 */
  updatedAt?: string | null;
}

/** 与后端 PageVO 对齐 */
interface PageResult<T> {
  total: number;
  page: number;
  pageSize: number;
  list: T[];
}

/** 列表排序字段（后端 SORT_FIELDS） */
type KnowledgeSort = 'created_at' | 'updated_at' | 'name';

/** 列表状态过滤（后端 KB_STATUSES） */
type KnowledgeStatusFilter = 'ACTIVE' | 'DISABLED';

/** 库状态：ACTIVE/DISABLED。规范要求状态标签必须用颜色区分 */
const KB_STATUS: Record<string, { label: string; color?: string }> = {
  ACTIVE: { label: '启用', color: 'success' },
  DISABLED: { label: '停用', color: 'default' },
};

/**
 * 时间格式化：截到分钟（去掉秒与毫秒）。
 * 后端返回的是 ISO 串（如 2026-11-04T23:32:13.894365），直接展示太长且噪声大。
 */
function formatDateTime(iso?: string | null): string {
  if (!iso) return '-';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '-';
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function KnowledgePage() {
  const navigate = useNavigate();
  // 主题令牌：规范 7.3「颜色通过 ConfigProvider 主题配置控制，业务代码不写死颜色值」
  const { token } = theme.useToken();

  const [form] = Form.useForm();

  const [data, setData] = useState<KnowledgeBaseItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);

  // 搜索与分页
  const [searchInput, setSearchInput] = useState('');
  const [keyword, setKeyword] = useState('');
  const [page, setPage] = useState(1);
  const searchTimer = useRef<number | undefined>(undefined);

  // 筛选与排序（服务端过滤/排序，见 spec §2）
  // ⚠️ 不能在前端过滤 status：后端先分页，前端筛的只是页内结果，跨页匹配项会丢。
  const [statusFilter, setStatusFilter] = useState<KnowledgeStatusFilter | ''>('');
  const [sortKey, setSortKey] = useState<KnowledgeSort>('created_at');

  // 弹窗：editing 为空表示新建
  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<KnowledgeBaseItem | null>(null);
  const [submitting, setSubmitting] = useState(false);

  // 可用向量模型：建库必填 embeddingModelId，从模型配置动态拉，
  // 写死 ID 在共享/生产环境会 40401「模型配置不存在或已删除」
  const [embeddingModels, setEmbeddingModels] = useState<ModelConfig[]>([]);
  const [modelsLoading, setModelsLoading] = useState(false);

  // ---------- 列表 ----------

  const fetchList = useCallback(async () => {
    try {
      setLoading(true);
      setLoadFailed(false);
      const res = await http.get<PageResult<KnowledgeBaseItem>>('/knowledge-bases', {
        params: {
          page,
          pageSize: PAGE_SIZE,
          keyword: keyword || undefined,
          status: statusFilter || undefined,
          sort: sortKey,
        },
      });
      setData(res?.list || []);
      setTotal(res?.total || 0);
    } catch (error) {
      console.error('获取知识库列表失败', error);
      setLoadFailed(true);
      setData([]);
      setTotal(0);
    } finally {
      setLoading(false);
    }
  }, [page, keyword, statusFilter, sortKey]);

  useEffect(() => {
    void fetchList();
  }, [fetchList]);

  // 卸载时清掉未触发的防抖计时器，避免在已卸载组件上 setState
  useEffect(() => () => window.clearTimeout(searchTimer.current), []);

  const handleSearchChange = (value: string) => {
    setSearchInput(value);
    window.clearTimeout(searchTimer.current);
    searchTimer.current = window.setTimeout(() => {
      setPage(1);
      setKeyword(value.trim());
    }, SEARCH_DEBOUNCE_MS);
  };

  // ---------- 向量模型 ----------

  const loadEmbeddingModels = useCallback(async () => {
    try {
      setModelsLoading(true);
      const res = await modelApi.listModels({
        modelType: 'embedding',
        status: 'active',
        page: 1,
        pageSize: 50,
      });
      setEmbeddingModels(res?.list || []);
    } catch (error) {
      console.error('加载向量模型失败', error);
      setEmbeddingModels([]);
    } finally {
      setModelsLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadEmbeddingModels();
  }, [loadEmbeddingModels]);

  // ---------- 新建 / 编辑 ----------

  const openCreateModal = () => {
    setEditing(null);
    setModalOpen(true);
    form.resetFields();
    void loadEmbeddingModels(); // 打开时刷新一次，保证拿到最新配置
  };

  const openEditModal = (item: KnowledgeBaseItem) => {
    setEditing(item);
    setModalOpen(true);
    form.setFieldsValue({ name: item.name, description: item.description || undefined });
  };

  const closeModal = () => {
    setModalOpen(false);
    setEditing(null);
    form.resetFields();
  };

  const handleSubmit = async () => {
    try {
      const values = await form.validateFields();
      setSubmitting(true);

      if (editing) {
        // 2.4 更新：后端 UpdateKbDTO 只接受 name/description，
        // 传 embeddingModelId/Dim 会直接 40000（换模只能整库重建）
        await http.put(`/knowledge-bases/${editing.kbId}`, {
          name: values.name,
          description: values.description,
        });
        message.success('保存成功');
      } else {
        await http.post('/knowledge-bases', {
          name: values.name,
          description: values.description,
          embeddingModelId: values.embeddingModelId,
        });
        message.success('创建成功');
      }

      closeModal();
      void fetchList();
    } catch (error) {
      // 44004 = 库名已存在。接口拦截器已弹了 toast，这里额外把错误挂到字段上，
      // 让用户直接在输入框下方看到原因，不用回头找提示。
      if (error instanceof ApiError && error.code === 44004) {
        form.setFields([{ name: 'name', errors: ['库名已存在，请换一个名称'] }]);
      } else if (!(error instanceof ApiError)) {
        console.error('保存知识库失败', error);
      }
    } finally {
      setSubmitting(false);
    }
  };

  // ---------- 启用 / 停用 ----------

  /**
   * 停用只改 status，库内文档/切片/向量保留；运行时检索要求 kb.status=ACTIVE，
   * 停用后该库不再被召回，重新启用即恢复。
   *
   * ⚠️ 停用后 GET /knowledge-bases/{id} 返回 44001（库“不可读”），
   * 所以停用后不能直接跳详情页，要提示用户去列表里重新启用。
   */
  const handleToggleStatus = async (item: KnowledgeBaseItem) => {
    const next = item.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE';
    try {
      await http.put(`/knowledge-bases/${item.kbId}/status`, { status: next });
      message.success(next === 'ACTIVE' ? '启用成功' : '停用成功');
      void fetchList();
    } catch (error) {
      console.error('切换知识库状态失败', error);
    }
  };

  const handleDelete = (item: KnowledgeBaseItem) => {
    ConfirmDelete(
      async () => {
        try {
          await http.delete(`/knowledge-bases/${item.kbId}`);
          message.success('删除成功');
          // 删掉当前页最后一条时往前退一页，避免停在空页
          if (data.length === 1 && page > 1) {
            setPage((p) => p - 1);
          } else {
            void fetchList();
          }
        } catch (error) {
          console.error('删除知识库失败', error);
          // 44009 = 资源被引用（如被 Agent 绑定）；拦截器已提示具体原因
        }
      },
      '确认删除知识库？',
      '删除后所有文档和切片将被清空，确定要继续吗？'
    );
  };

  // ---------- 渲染 ----------

  const showEmpty = !loading && !loadFailed && data.length === 0;
  // 有搜索词或状态筛选时，空态是「没找到」而不是「还没有库」——
  // 后者会引导用户去建库，但库里明明有东西（只是被筛掉了）。
  const isEmptyBySearch = showEmpty && (!!keyword || !!statusFilter);

  return (
    <div>
      {/* 顶部：标题 + 搜索 + 唯一主按钮 */}
      <div
        style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          gap: 16,
          marginBottom: 24,
          flexWrap: 'wrap',
        }}
      >
        <Title level={2} style={{ margin: 0 }}>
          我的知识库
        </Title>
        <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
          {/* 状态筛选：服务端过滤。空串 = 全部 */}
          <Select
            value={statusFilter}
            onChange={(value) => {
              setPage(1);
              setStatusFilter(value);
            }}
            style={{ width: 120 }}
            // ⚠️ 必须用 options prop，不能用 <Select.Option>：
            // antd 5.21.6 + rc-select 14.15.2 下 Option 的 label 会被当原始值处理。
            options={[
              { value: '', label: '全部状态' },
              { value: 'ACTIVE', label: '启用中' },
              { value: 'DISABLED', label: '已停用' },
            ]}
          />
          {/* 排序：服务端排序，固定三档位 */}
          <Select
            value={sortKey}
            onChange={(value) => {
              setPage(1);
              setSortKey(value);
            }}
            style={{ width: 140 }}
            options={[
              { value: 'created_at', label: '创建时间' },
              { value: 'updated_at', label: '最近更新' },
              { value: 'name', label: '名称' },
            ]}
          />
          <Input.Search
            placeholder="搜索知识库"
            allowClear
            value={searchInput}
            onChange={(e) => handleSearchChange(e.target.value)}
            onSearch={(value) => {
              window.clearTimeout(searchTimer.current);
              setPage(1);
              setKeyword(value.trim());
            }}
            style={{ width: 240 }}
          />
          <Button type="primary" size="large" icon={<PlusOutlined />} onClick={openCreateModal}>
            新建知识库
          </Button>
        </div>
      </div>

      {loading ? (
        <LoadingState mode="page" />
      ) : loadFailed ? (
        <ErrorState type="network" onRetry={() => void fetchList()} />
      ) : showEmpty ? (
        isEmptyBySearch ? (
          <EmptyState type="search" />
        ) : (
          <EmptyState
            type="list"
            action={
              <Button type="primary" icon={<PlusOutlined />} onClick={openCreateModal}>
                新建第一个知识库
              </Button>
            }
          />
        )
      ) : (
        <>
          {/* align="stretch" 是等高卡片的必要条件：antd Row 默认 align="top"，
              Col 不会拉伸，卡片高度就会跟着描述行数参差不齐 */}
          <Row gutter={[24, 24]} align="stretch">
            {data.map((item) => {
              const status = KB_STATUS[item.status] || { label: item.status };
              return (
                <Col xs={24} sm={12} lg={8} xl={6} key={item.kbId}>
                  <div
                    style={{ height: '100%', cursor: 'pointer' }}
                    onClick={() => navigate(`/app/knowledge/${item.kbId}`)}
                  >
                    <HoverCard bodyStyle={{ padding: 0, justifyContent: 'flex-start' }}>
                      <div
                        style={{
                          display: 'flex',
                          flexDirection: 'column',
                          flex: 1,
                          // HoverCard 外层已有 padding 16px/8px，这里只补到
                          // 规范要求的卡片内边距 16px（8 + 8 横向），纵向不再叠加
                          padding: '0 8px',
                          textAlign: 'left',
                        }}
                      >
                        {/* 行 1：图标 + 名称 + 操作菜单 */}
                        <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                          <DatabaseOutlined
                            style={{
                              color: item.status === 'ACTIVE' ? token.colorPrimary : token.colorTextQuaternary,
                              fontSize: 18,
                              flexShrink: 0,
                            }}
                          />
                          <div style={{ flex: 1, minWidth: 0 }}>
                            {/* 名称用真实 <Link>：键盘可达、可右键新标签打开 */}
                            <Link
                              to={`/app/knowledge/${item.kbId}`}
                              onClick={(e) => e.stopPropagation()}
                              style={{ fontSize: 16, fontWeight: 500, color: token.colorText }}
                              title={item.name}
                            >
                              <span
                                style={{
                                  display: 'block',
                                  overflow: 'hidden',
                                  textOverflow: 'ellipsis',
                                  whiteSpace: 'nowrap',
                                }}
                              >
                                {item.name}
                              </span>
                            </Link>
                          </div>
                          {/* 包一层 span 拦掉冒泡，避免点菜单把整卡的路由跳转也触发掉。
                              菜单放在 HoverCard 内部而非 <a> 内部，是合法 HTML 且键盘可达 */}
                          <span onClick={(e) => e.stopPropagation()}>
                            <Dropdown
                              trigger={['click']}
                              menu={{
                                items: [
                                  { key: 'edit', icon: <EditOutlined />, label: '编辑' },
                                  {
                                    key: 'status',
                                    icon: <PauseCircleOutlined />,
                                    label: item.status === 'ACTIVE' ? '停用' : '启用',
                                  },
                                  { type: 'divider' },
                                  {
                                    key: 'delete',
                                    icon: <DeleteOutlined />,
                                    label: '删除',
                                    danger: true,
                                  },
                                ],
                                onClick: ({ key }) => {
                                  if (key === 'edit') openEditModal(item);
                                  if (key === 'status') void handleToggleStatus(item);
                                  if (key === 'delete') handleDelete(item);
                                },
                              }}
                            >
                              <Button
                                type="text"
                                size="small"
                                icon={<MoreOutlined />}
                                aria-label="更多操作"
                              />
                            </Dropdown>
                          </span>
                        </div>

                        {/* 行 2：描述。flex:1 保证卡片等高时描述区吸收多余空间 */}
                        <div
                          style={{
                            flex: 1,
                            minHeight: 40,
                            marginTop: 8,
                            fontSize: 13,
                            lineHeight: '20px',
                            color: token.colorTextTertiary,
                            display: '-webkit-box',
                            WebkitLineClamp: 2,
                            WebkitBoxOrient: 'vertical',
                            overflow: 'hidden',
                          }}
                        >
                          {item.description || '暂无描述'}
                        </div>

                        {/* 行 3：状态 + 文档数。marginTop:auto 把底栏压到底部 */}
                        <Divider style={{ margin: '12px 0' }} />
                        <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                          <Tag color={status.color} style={{ marginInlineEnd: 0 }}>
                            {status.label}
                          </Tag>
                          <Tooltip title="仅统计已就绪（READY）的文档，完整分布见知识库详情页">
                            <Text
                              type="secondary"
                              style={{ fontSize: 12, marginLeft: 'auto', fontVariantNumeric: 'tabular-nums' }}
                            >
                              {item.documentCount || 0} 个就绪文档
                            </Text>
                          </Tooltip>
                        </div>

                        {/* 行 4：时间。更新过就显示最后更新时间，否则只显示创建时间 */}
                        <div style={{ marginTop: 8 }}>
                          <Text
                            type="secondary"
                            style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}
                          >
                            {item.updatedAt && item.updatedAt !== item.createdAt
                              ? `更新于 ${formatDateTime(item.updatedAt)}`
                              : `创建于 ${formatDateTime(item.createdAt)}`}
                          </Text>
                        </div>
                      </div>
                    </HoverCard>
                  </div>
                </Col>
              );
            })}
          </Row>

          {total > PAGE_SIZE && (
            <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 24 }}>
              <Pagination
                current={page}
                pageSize={PAGE_SIZE}
                total={total}
                showSizeChanger={false}
                onChange={setPage}
                showTotal={(t) => `共 ${t} 条`}
              />
            </div>
          )}
        </>
      )}

      {/* 新建 / 编辑弹窗 */}
      <Modal
        title={editing ? '编辑知识库' : '新建知识库'}
        open={modalOpen}
        onOk={handleSubmit}
        confirmLoading={submitting}
        onCancel={closeModal}
        okText={editing ? '保存修改' : '确认创建'}
        cancelText="取消"
        width={520}
      >
        <Form layout="vertical" form={form} style={{ marginTop: 24 }}>
          <Form.Item
            label="知识库名称"
            name="name"
            rules={[{ required: true, message: '请输入知识库名称' }]}
          >
            <Input placeholder="请输入知识库名称" maxLength={64} />
          </Form.Item>

          <Form.Item label="知识库描述" name="description">
            <Input.TextArea placeholder="请输入知识库描述（可选）" rows={3} maxLength={2000} />
          </Form.Item>

          {/* 向量服务探活：只在新建时提示（编辑时模型已冻结，不需要重探）。
              局部提示用 Alert —— 规范 4.4：局部错误用 <Alert type="error">，不用 ErrorState。 */}
          {!editing && <EmbeddingProbeHint active={modalOpen} />}
          {editing ? (
            // 2.4 明确拒绝修改向量模型：改动会导致整库向量维度不一致（44003），
            // 后端要求「换模只能整库重建」，所以这里只读展示，不给交互。
            <Form.Item label="向量模型 (Embedding Model)">
              <Input
                readOnly
                disabled
                value={
                  editing.embeddingModel
                    ? `${editing.embeddingModel}${editing.embeddingDim ? `（${editing.embeddingDim} 维）` : ''}`
                    : '未记录（存量知识库）'
                }
              />
              <Text type="secondary" style={{ fontSize: 12 }}>
                向量模型与维度创建后冻结，不可修改；如需换模请新建知识库后重新上传文档
              </Text>
            </Form.Item>
          ) : (
            <Form.Item
              label="向量模型 (Embedding Model)"
              name="embeddingModelId"
              rules={[{ required: true, message: '请选择向量模型' }]}
              extra={
                embeddingModels.length === 0 && !modelsLoading
                  ? '当前没有可用的向量模型配置，请先到「模型管理」添加并启用一个 embedding 模型'
                  : undefined
              }
            >
              <Select
                placeholder="请选择向量模型"
                loading={modelsLoading}
                notFoundContent="暂无可用向量模型"
                // ⚠️ 必须用 options prop，不能用 <Select.Option>：
                // antd 5.21.6 + rc-select 14.15.2 下，Option 的 label 会被当原始值处理，
                // 选中后框里显示的是雪花 ID（2118736767792418818）而不是模型名。
                options={embeddingModels.map((m) => ({
                  value: m.id,
                  label: `${m.name}（${m.modelName}${m.embeddingDim ? `，${m.embeddingDim}维` : ''}）`,
                }))}
              />
            </Form.Item>
          )}
        </Form>
      </Modal>
    </div>
  );
}

export default KnowledgePage;

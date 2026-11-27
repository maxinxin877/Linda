import { Button, Row, Col, Typography, Tag, Modal, Form, Input, Select, Dropdown, Pagination, Tooltip, Divider, theme, Space, Collapse } from 'antd';
import {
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
import KbIconPicker from '@/components/KbIconPicker';
import KbIconView from '@/components/KbIconView';
import CreatedKbModal from '@/components/CreatedKbModal';
import { ConfirmDelete } from '@/utils/confirm';
import { message } from '@/utils/message';
import { http, ApiError } from '@/utils/request';
import { modelApi } from '@/api/model';
import type { ModelConfig, ModelProvider } from '@/types/model';
import type { KnowledgeBaseItem, KnowledgeBaseStats, ModelEmbeddingProbe } from '@/api/knowledge';
import { getKnowledgeBaseStats, probeEmbeddingModel } from '@/api/knowledge';
import ChunkConfigForm, {
  CHUNK_CONFIG_DEFAULTS,
  chunkConfigForRequest,
  type ChunkConfigValue,
} from '@/components/knowledge/ChunkConfigForm';
import ParseConfigForm, {
  PARSE_CONFIG_DEFAULTS,
  type ParseConfigValue,
} from '@/components/knowledge/ParseConfigForm';
import RetrievalConfigPanel, {
  type RetrievalConfigValue,
} from '@/components/knowledge/RetrievalConfigPanel';
import { KB_TEMPLATES } from '@/components/knowledge/KbTemplates';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { useNavigate } from 'react-router-dom';

const { Title, Text } = Typography;

/** 卡片墙每页条数：xl 断点 4 列 × 3 行 */
const PAGE_SIZE = 12;

/** 搜索输入防抖：避免每次按键都打接口 */
const SEARCH_DEBOUNCE_MS = 300;

// 探活会真实调用模型；短期复用结果，避免反复选同一模型产生额外调用。
const MODEL_PROBE_TTL_MS = 5 * 60 * 1000;

interface ModelProbeState {
  result?: ModelEmbeddingProbe;
  checkedAt?: number;
  pending?: boolean;
  incomplete?: boolean;
}

/** 全局默认召回条数：与后端 RetrieveDefaults.TOP_K 对齐 */
const GLOBAL_DEFAULT_TOP_K = 5;

/** 全局默认最小相似度：与后端 minicoze.knowledge.retrieve.default-min-score 对齐 */
const GLOBAL_DEFAULT_MIN_SCORE = 0.35;

/** 全局默认单文档命中上限：与后端 minicoze.knowledge.retrieve.per-doc-limit 对齐 */
const GLOBAL_DEFAULT_MAX_HITS_PER_DOCUMENT = 2;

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
  // 图标选择器需要跟着表单值重渲染：用 useWatch 而不是 getFieldValue
  //（后者在 Form.Item 外部拿不到订阅，不会触发重渲染）
  const watchedIconType = Form.useWatch('iconType', form) as 'emoji' | 'image' | undefined;
  const watchedIconValue = Form.useWatch('iconValue', form) as string | undefined;
  const watchedModelId = Form.useWatch('embeddingModelId', form) as string | undefined;
  const watchedDim = Form.useWatch('embeddingDim', form) as number | undefined;

  const [data, setData] = useState<KnowledgeBaseItem[]>([]);
  const [docStats, setDocStats] = useState<Record<string, KnowledgeBaseStats>>({});
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState(false);

  // 搜索与分页
  const [searchInput, setSearchInput] = useState('');
  const [keyword, setKeyword] = useState('');
  const [page, setPage] = useState(1);
  const searchTimer = useRef<number | undefined>(undefined);
  const listRequestRef = useRef(0);

  // 筛选与排序（服务端过滤/排序，见 spec §2）
  // 不能在前端过滤 status：后端先分页，前端筛的只是页内结果，跨页匹配项会丢。
  const [statusFilter, setStatusFilter] = useState<KnowledgeStatusFilter | ''>('');
  const [sortKey, setSortKey] = useState<KnowledgeSort>('created_at');

  // 弹窗：editing 为空表示新建
  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<KnowledgeBaseItem | null>(null);
  const [submitting, setSubmitting] = useState(false);

  // 建库成功后的「下一步选择」弹窗
  const [createdKb, setCreatedKb] = useState<{ kbId: string; kbName: string } | null>(null);

  // 库级检索参数草稿：null = 继承全局默认（库里存 NULL）
  const [retrievalDraft, setRetrievalDraft] = useState<RetrievalConfigValue>({
    topK: null,
    scoreThreshold: null,
    hybridAlpha: null,
    maxHitsPerDocument: null,
    expandNeighbors: 0,
  });
  // ---------- 场景模板与高级配置（仅新建时） ----------
  /** 选中的模板 key；undefined = 未选模板 */
  const [templateKey, setTemplateKey] = useState<string | undefined>(undefined);
  /** 切分配置草稿（新建时随模板填） */
  const [chunkConfigDraft, setChunkConfigDraft] = useState<ChunkConfigValue>(CHUNK_CONFIG_DEFAULTS);
  /** 解析配置草稿（新建时随模板填） */
  const [parseConfigDraft, setParseConfigDraft] = useState<ParseConfigValue>(PARSE_CONFIG_DEFAULTS);
  /** 高级配置折叠区是否展开 */
  const [advancedOpen, setAdvancedOpen] = useState(false);

  /**
   * 用户是否在模板基础上改过配置。
   *
   * <p>改过就显示「已自定义」：提醒用户当前值已不等于模板值，
   * 但**不阻止**用户再次点模板（重新套用模板是显式动作）。
   */
  const templateCustomized = useMemo(() => {
    const tpl = KB_TEMPLATES.find((t) => t.key === templateKey);
    if (!tpl) return false;
    return (
      tpl.chunkConfig.strategy !== chunkConfigDraft.strategy ||
      tpl.chunkConfig.chunkSize !== chunkConfigDraft.chunkSize ||
      tpl.chunkConfig.overlap !== chunkConfigDraft.overlap ||
      tpl.chunkConfig.boundary !== chunkConfigDraft.boundary ||
      tpl.parseConfig.removeHeaderFooter !== parseConfigDraft.removeHeaderFooter ||
      tpl.parseConfig.removePageNumbers !== parseConfigDraft.removePageNumbers ||
      tpl.parseConfig.removeDuplicateBlocks !== parseConfigDraft.removeDuplicateBlocks ||
      tpl.parseConfig.tableDualVersion !== parseConfigDraft.tableDualVersion ||
      tpl.parseConfig.contextEnhancement !== parseConfigDraft.contextEnhancement ||
      tpl.topK !== retrievalDraft.topK ||
      tpl.scoreThreshold !== retrievalDraft.scoreThreshold ||
      tpl.hybridAlpha !== retrievalDraft.hybridAlpha ||
      tpl.maxHitsPerDocument !== retrievalDraft.maxHitsPerDocument ||
      tpl.expandNeighbors !== (retrievalDraft.expandNeighbors ?? 0)
    );
  }, [
    templateKey,
    chunkConfigDraft,
    parseConfigDraft,
    retrievalDraft,
  ]);

  // 可用向量模型：建库必填 embeddingModelId，从模型配置动态拉，
  // 写死 ID 在共享/生产环境会 40401「模型配置不存在或已删除」
  const [embeddingModels, setEmbeddingModels] = useState<ModelConfig[]>([]);
  const [modelsLoading, setModelsLoading] = useState(false);

  // 服务商信息：给模型下拉补充「协议 / 地址 / 说明」，
  // 只靠 providerName 用户判断不了这个模型走的是哪种协议、能不能配 Key
  const [providers, setProviders] = useState<ModelProvider[]>([]);

  // 每个向量模型的探活结果：建库页要能提前知道「这个模型本身通不通」，
  // 而不是只看「向量服务整体正常」—— 整体正常但某个模型的 Key 失效是很常见的
  const [modelProbes, setModelProbes] = useState<Record<string, ModelProbeState>>({});
  const probeCacheRef = useRef<Record<string, ModelProbeState>>({});
  const probeInFlightRef = useRef(new Map<string, Promise<void>>());
  const modelsRequestRef = useRef(0);
  const mountedRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      modelsRequestRef.current += 1;
    };
  }, []);

  /**
   * 当前选中的向量模型。
   *
   * <p>建库页的维度下拉、探活标记、服务商信息都从它派生。
   */
  const selectedModel = useMemo(
    () => embeddingModels.find((m) => m.id === watchedModelId),
    [embeddingModels, watchedModelId]
  );

  // updatedAt 变化意味着配置可能换过 Key/地址，不能复用旧配置的探活结论。
  const selectedProbeKey = selectedModel && watchedDim
    ? `${selectedModel.id}:${watchedDim}:${selectedModel.updatedAt ?? ''}` : '';
  const selectedProbe = modelProbes[selectedProbeKey];

  /**
   * 当前模型支持的向量维度档位。
   *
   * <p>来源：model_config.embedding_dims（CSV）。为空 = 只支持模型默认维度那一档
   * —— 上游不支持可变维度时不能凭空造档位。
   */
  const supportedDims = useMemo<number[]>(() => {
    if (!selectedModel) return [];
    const csv = selectedModel.embeddingDims;
    const dims = new Set<number>();
    if (selectedModel.embeddingDim && selectedModel.embeddingDim > 0) {
      dims.add(selectedModel.embeddingDim);
    }
    (csv || '')
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean)
      .forEach((s) => {
        const n = Number(s);
        if (Number.isFinite(n) && n > 0) dims.add(n);
      });
    return Array.from(dims).sort((a, b) => a - b);
  }, [selectedModel]);

  /** 选中的模型对应的服务商信息 */
  const selectedProvider = useMemo(
    () => providers.find((p) => p.code === selectedModel?.providerCode),
    [providers, selectedModel]
  );

  /**
   * 选了模型就把维度带出来。
   *
   * <p>默认带模型自己的默认维度；用户手动改过（form 里已有值且不等于新模型默认）
   * 则跟随新模型重置 —— 换模型后旧维度可能不在新模型的支持列表里。
   */
  useEffect(() => {
    if (editing) return;
    const modelDim = selectedModel?.embeddingDim;
    if (!modelDim) return;
    const current = form.getFieldValue('embeddingDim');
    if (current === undefined || current === null) {
      form.setFieldsValue({ embeddingDim: modelDim });
    } else if (!supportedDims.includes(current)) {
      // 切模型后旧维度可能不在新模型的支持列表里，回到该模型的默认维度
      form.setFieldsValue({ embeddingDim: modelDim });
    }
    // supportedDims 变化时也要跑：切模型会让它变
  }, [selectedModel?.id, selectedModel?.embeddingDim, supportedDims, editing, form]);


  // ---------- 列表 ----------

  const fetchList = useCallback(async () => {
    const requestId = ++listRequestRef.current;
    try {
      setLoading(true);
      setLoadFailed(false);
      setDocStats({});
      const res = await http.get<PageResult<KnowledgeBaseItem>>('/knowledge-bases', {
        params: {
          page,
          pageSize: PAGE_SIZE,
          keyword: keyword || undefined,
          status: statusFilter || undefined,
          sort: sortKey,
        },
      });
      if (requestId !== listRequestRef.current) return;
      setData(res?.list || []);
      setTotal(res?.total || 0);
    } catch (error) {
      if (requestId !== listRequestRef.current) return;
      console.error('获取知识库列表失败', error);
      setLoadFailed(true);
      setData([]);
      setTotal(0);
    } finally {
      if (requestId === listRequestRef.current) setLoading(false);
    }
  }, [page, keyword, statusFilter, sortKey]);

  useEffect(() => {
    void fetchList();
  }, [fetchList]);

  useEffect(() => {
    if (data.length === 0) return;
    let cancelled = false;
    const docs = data;
    const listRequestId = listRequestRef.current;
    void Promise.allSettled(docs.map((kb) => getKnowledgeBaseStats(kb.kbId, { silent: true })))
      .then((results) => {
        if (cancelled || listRequestId !== listRequestRef.current) return;
        const next: Record<string, KnowledgeBaseStats> = {};
        results.forEach((entry, index) => {
          if (entry.status === 'fulfilled') next[docs[index].kbId] = entry.value;
        });
        setDocStats(next);
      });
    return () => { cancelled = true; };
  }, [data]);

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
    const requestId = ++modelsRequestRef.current;
    try {
      setModelsLoading(true);
      const res = await modelApi.listModels({
        modelType: 'embedding',
        status: 'active',
        page: 1,
        pageSize: 50,
      });
      if (requestId !== modelsRequestRef.current) return;
      setEmbeddingModels(res?.list || []);
    } catch (error) {
      if (requestId !== modelsRequestRef.current) return;
      console.error('加载向量模型失败', error);
      setEmbeddingModels([]);
    } finally {
      if (requestId === modelsRequestRef.current) setModelsLoading(false);
    }
  }, []);

  /** 服务商信息：单独拉，失败不阻塞建库 */
  const loadProviders = useCallback(async () => {
    try {
      const res = await modelApi.listProviders({ status: 'active' });
      setProviders(res?.list || []);
    } catch (error) {
      console.error('加载服务商失败', error);
      setProviders([]);
    }
  }, []);

  const checkSelectedModel = useCallback((force = false) => {
    if (!selectedModel || !watchedDim || !supportedDims.includes(watchedDim)) return;
    const key = selectedProbeKey;
    if (probeInFlightRef.current.has(key)) return;
    const cached = probeCacheRef.current[key];
    if (!force && cached?.checkedAt && Date.now() - cached.checkedAt < MODEL_PROBE_TTL_MS) {
      setModelProbes((prev) => ({ ...prev, [key]: cached }));
      return;
    }
    setModelProbes((prev) => ({ ...prev, [key]: { pending: true } }));
    const task = (async () => {
      try {
        const result = await probeEmbeddingModel(selectedModel.id, watchedDim, { silent: true });
        if (!mountedRef.current) return;
        const entry = { result, checkedAt: Date.now() };
        probeCacheRef.current[key] = entry;
        setModelProbes((prev) => ({ ...prev, [key]: entry }));
      } catch {
        if (!mountedRef.current) return;
        // 网络中断只代表没有检测结果，不能断言模型不可达，也不复用旧的成功结论。
        delete probeCacheRef.current[key];
        setModelProbes((prev) => ({ ...prev, [key]: { incomplete: true } }));
      } finally {
        probeInFlightRef.current.delete(key);
      }
    })();
    probeInFlightRef.current.set(key, task);
  }, [selectedModel, watchedDim, selectedProbeKey, supportedDims]);

  useEffect(() => {
    if (modalOpen && !editing) checkSelectedModel();
  }, [modalOpen, editing, checkSelectedModel]);

  useEffect(() => {
    void loadProviders();
  }, [loadProviders]);

  // ---------- 新建 / 编辑 ----------

  const openCreateModal = () => {
    setEditing(null);
    setModalOpen(true);
    form.resetFields();
    // 建库时预填推荐值（= 全局默认），但继承时不落库：
    // 库级为 NULL 才是真正的「继承全局」，将来全局默认改了跟着变。
    form.setFieldsValue({
      iconType: 'emoji',
      iconValue: '📘',
    });
    // 检索参数：null = 继承全局默认
    setRetrievalDraft({ 
      topK: null, 
      scoreThreshold: null, 
      hybridAlpha: null, 
      maxHitsPerDocument: null,  
      expandNeighbors: 0, });
    // 模板与高级配置：每次开弹窗都回到「没选模板 + 默认档」
    setTemplateKey(undefined);
    setChunkConfigDraft(CHUNK_CONFIG_DEFAULTS);
    setParseConfigDraft(PARSE_CONFIG_DEFAULTS);
    setAdvancedOpen(false);
    void loadEmbeddingModels(); // 打开时刷新一次，保证拿到最新配置
  };

  /**
   * 选模板：一次性填切分/解析/检索三组值。
   *
   *  模板只是**预填**：用户改过的值会在重新点模板时被覆盖（这是预期的
   * 「重新套用模板」语义），所以模板选择器在用户改过配置后显示「已自定义」。
   */
  const applyTemplate = (key: string) => {
    const tpl = KB_TEMPLATES.find((t) => t.key === key);
    if (!tpl) return;
    setTemplateKey(key);
    setChunkConfigDraft(tpl.chunkConfig);
    setParseConfigDraft(tpl.parseConfig);
    setRetrievalDraft({
      topK: tpl.topK,
      scoreThreshold: tpl.scoreThreshold,
      hybridAlpha: tpl.hybridAlpha,
      maxHitsPerDocument: tpl.maxHitsPerDocument,
      expandNeighbors: tpl.expandNeighbors,
    });
    setAdvancedOpen(true);
  };

  const openEditModal = (item: KnowledgeBaseItem) => {
    setEditing(item);
    setModalOpen(true);
    // 编辑态：库级参数为空 = 继承全局；有值 = 库级自定义
    // 用**库级值**而不是生效值填草稿：继承就是继承，不能因为开了一次弹窗
    // 就把「继承全局」变成「写死一个具体值」。
    setRetrievalDraft({
      topK: item.defaultTopK ?? null,
      scoreThreshold: item.defaultScoreThreshold ?? null,
      hybridAlpha: item.hybridAlpha ?? null,
      maxHitsPerDocument: item.maxHitsPerDocument ?? null,
      expandNeighbors: item.expandNeighbors ?? 0,
    });
    form.setFieldsValue({
      name: item.name,
      description: item.description || undefined,
      iconType: item.iconType || 'emoji',
      iconValue: item.iconValue || '📘',
    });
    // 编辑态不套模板：已有库的配置不能被模板悄悄改掉
    setTemplateKey(undefined);
    setChunkConfigDraft(CHUNK_CONFIG_DEFAULTS);
    setParseConfigDraft(PARSE_CONFIG_DEFAULTS);
    setAdvancedOpen(false);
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
        // 2.4 更新：后端 UpdateKbDTO 只接受 name/description/icon，
        // 传 embeddingModelId/Dim 会直接 40000（换模只能整库重建）
        await http.put(`/knowledge-bases/${editing.kbId}`, {
          name: values.name,
          description: values.description,
          iconType: values.iconType,
          iconValue: values.iconValue,
        });
        // 库级检索参数走独立端点：那里 null 的语义是「清空、恢复继承」，
        // 与 updateKnowledgeBase 里「null = 不改」不同，不能合并。
        await http.put(`/knowledge-bases/${editing.kbId}/retrieve-config`, {
          topK: retrievalDraft.topK,
          scoreThreshold: retrievalDraft.scoreThreshold,
          hybridAlpha: retrievalDraft.hybridAlpha,
          maxHitsPerDocument: retrievalDraft.maxHitsPerDocument,
          expandNeighbors: retrievalDraft.expandNeighbors ?? 0,
        });
        message.success('保存成功');
        closeModal();
        void fetchList();
        return;
      }

      const created = await http.post<KnowledgeBaseItem>('/knowledge-bases', {
        name: values.name,
        description: values.description,
        embeddingModelId: values.embeddingModelId,
        // 向量维度：只在用户选了非默认档位时传；不传 = 用模型默认维度
        ...(values.embeddingDim ? { embeddingDim: values.embeddingDim } : {}),
        iconType: values.iconType,
        iconValue: values.iconValue,
        // 继承时不传（= NULL），库里存 NULL = 跟随全局默认
        ...(retrievalDraft.topK !== null ? { defaultTopK: retrievalDraft.topK } : {}),
        ...(retrievalDraft.scoreThreshold !== null
          ? { defaultScoreThreshold: retrievalDraft.scoreThreshold }
          : {}),
        ...(retrievalDraft.hybridAlpha !== null
          ? { hybridAlpha: retrievalDraft.hybridAlpha }
          : {}),
        ...(retrievalDraft.maxHitsPerDocument !== null
          ? { maxHitsPerDocument: retrievalDraft.maxHitsPerDocument }
          : {}),
          expandNeighbors: retrievalDraft.expandNeighbors ?? 0,
        // 切分配置：'inherit' 是前端专属档位，不能发给后端；
        // default / markdown 档只发 strategy（多带参数后端直接 40000）
        ...(() => {
          const payload = chunkConfigForRequest(chunkConfigDraft);
          return payload ? { chunkConfig: payload } : {};
        })(),
        // 解析配置：全关时不传（库里存 NULL = 全关，与上线前一致）
        ...(Object.values(parseConfigDraft).some(Boolean)
          ? { parseConfig: parseConfigDraft }
          : {}),
      });
      message.success('创建成功');
      closeModal();
      void fetchList();
      // 建完库直接问下一步：上传文档 / 立即检索测试 / 回到列表
      setCreatedKb({ kbId: created.kbId, kbName: created.name });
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
   * 停用后 GET /knowledge-bases/{id} 返回 44001（库“不可读”），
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
            // 必须用 options prop，不能用 <Select.Option>：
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
          <Button
            style={{height:'32px'}}
            type="primary"
            icon={<PlusOutlined />}
            aria-label="新建知识库"
            onClick={openCreateModal}
          >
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
                    data-kb-id={item.kbId}
                    style={{ height: '100%' }}
                  >
                    <HoverCard 
                      bodyStyle={{ padding: 0, justifyContent: 'flex-start' }}
                      style={{ cursor: 'pointer' }}
                        onClick={(event) => {
                          // 点击操作菜单时，不跳转详情页
                          if ((event.target as HTMLElement).closest('button, a, [role="menu"], .ant-dropdown')) 
                          {
                            return;
                          }

                          navigate(`/app/knowledge/${item.kbId}`);
                        }}                            
                    >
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
                          <KbIconView
                            iconType={item.iconType}
                            iconValue={item.iconValue}
                            muted={item.status !== 'ACTIVE'}
                          />
                          <div style={{ flex: 1, minWidth: 0 }}>
                            {/* 名称用真实 <Link>：它与操作菜单是两个独立的交互入口。 */}
                           <span
                              title={item.name}
                              style={{
                                display: 'block',
                                fontSize: 16,
                                fontWeight: 500,
                                color: token.colorText,
                                overflow: 'hidden',
                                textOverflow: 'ellipsis',
                                whiteSpace: 'nowrap',
                              }}
                            >
                              {item.name}
                          </span>
                          </div>
                          <span>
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
                                    label: (
                                      <span aria-label="kb-menu-delete">删除</span>
                                    ),
                                    danger: true,
                                  },
                                ],
                                className: 'kb-card-menu',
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
                                onClick={(event) => event.stopPropagation()}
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
                          {item.embeddingDim ? (
                            <Tooltip title="向量维度：建库后不可修改，改维度需要重建整个知识库">
                              <Tag style={{ marginInlineEnd: 0 }}>{item.embeddingDim} 维</Tag>
                            </Tooltip>
                          ) : null}
                          <Tooltip title="仅统计已就绪（READY）的文档，完整分布见知识库详情页">
                            <Text
                              type="secondary"
                              style={{ fontSize: 12, marginLeft: 'auto', fontVariantNumeric: 'tabular-nums' }}
                            >
                              {item.documentCount || 0} 个就绪文档
                            </Text>
                          </Tooltip>
                          {(docStats[item.kbId]?.failedDocs ?? 0) > 0 && (
                            <Tag color="error" style={{ marginInlineEnd: 0 }}>
                              {docStats[item.kbId].failedDocs} 个失败
                            </Tag>
                          )}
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
        okButtonProps={{ 'aria-label': editing ? '保存修改' : '确认创建' }}
        width={720}
      >
        <Form layout="vertical" form={form} style={{ marginTop: 24 }}>
          {/* 图标 + 名称：同一行 */}
          <Row gutter={12} align="top">
            <Col span={4}>
              <Form.Item
                label="图标"
                name="iconType"
                hidden
              >
                <Input />
              </Form.Item>
              <Form.Item
                label="图标"
                name="iconValue"
                hidden
              >
                <Input />
              </Form.Item>
              <Form.Item label=" " colon={false} style={{ marginBottom: 24 }}>
                <KbIconPicker
                  value={{
                    iconType: watchedIconType,
                    iconValue: watchedIconValue,
                  }}
                  onChange={(next) => {
                    form.setFieldsValue({
                      iconType: next.iconType,
                      iconValue: next.iconValue,
                    });
                  }}
                />
              </Form.Item>
            </Col>
            <Col span={20}>
              <Form.Item
                label="知识库名称"
                name="name"
                rules={[{ required: true, message: '请输入知识库名称' }]}
              >
                <Input placeholder="请输入知识库名称" maxLength={64} />
              </Form.Item>
            </Col>
          </Row>

          <Form.Item label="知识库描述" name="description">
            <Input.TextArea placeholder="请输入知识库描述（可选）" rows={3} maxLength={2000} />
          </Form.Item>

          {/* 场景模板：只给新建。模板只存在前端，选中即预填表单，用户可改。
              后端不存模板实体，它收到的永远是具体数值。 */}
          {!editing && (
            <Form.Item
              label="场景模板"
              style={{ marginBottom: 16 }}
              extra={
                templateKey ? (
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    {templateCustomized
                      ? '已自定义：当前值与模板不一致。再次点模板会覆盖你改过的值。'
                      : '已按模板填好配置，可在下方高级配置里微调。'}
                  </Text>
                ) : (
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    可选。选一个模板会一次性填好切分、解析与检索参数，之后仍可逐项修改。
                  </Text>
                )
              }
            >
              <Space.Compact style={{ width: '100%' }}>
                <Select
                  aria-label="kb-template-select"
                  placeholder="选一个场景模板（可选）"
                  value={templateKey}
                  allowClear
                  onChange={(v) => {
                    if (v) applyTemplate(v);
                    else setTemplateKey(undefined);
                  }}
                  options={KB_TEMPLATES.map((t) => ({ value: t.key, label: t.label }))}
                  optionRender={(option) => {
                    const tpl = KB_TEMPLATES.find((x) => x.key === option.value);
                    if (!tpl) return option.label;
                    return (
                      <div>
                        <div style={{ fontSize: 14 }}>{tpl.label}</div>
                        <div style={{ fontSize: 12, color: token.colorTextTertiary }}>
                          {tpl.description}
                        </div>
                      </div>
                    );
                  }}
                  style={{ width: '100%' }}
                />
                {templateKey && templateCustomized && <Tag color="warning">已自定义</Tag>}
              </Space.Compact>
            </Form.Item>
          )}

          {/* 下拉与探活都只基于当前用户可选的模型，避免平台全局计数造成口径冲突。 */}
          {!editing && !modelsLoading && (
            <Text type="secondary" style={{ display: 'block', marginBottom: 16 }}>
              {embeddingModels.length > 0
                ? `你有 ${embeddingModels.length} 个可选向量模型。请选择模型查看其探活结果。`
                : '你还没有可选向量模型，请先到模型管理添加。'}
            </Text>
          )}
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
                embeddingModels.length === 0 && !modelsLoading ? (
                  <Space size={4}>
                    <Text type="secondary" style={{ fontSize: 12 }}>
                      当前没有可用的向量模型配置
                    </Text>
                    <Link to="/app/models" style={{ fontSize: 12 }}>
                      去模型管理添加
                    </Link>
                  </Space>
                ) : selectedModel && selectedProvider ? (
                  <Space size={4} wrap style={{ fontSize: 12 }}>
                    <Text type="secondary">
                      {selectedProvider.name} · {selectedProvider.protocol} 协议
                    </Text>
                    <Text type="secondary">·</Text>
                    <Text type="secondary" style={{ wordBreak: 'break-all' }}>
                      {selectedProvider.baseUrl}
                    </Text>
                  </Space>
                ) : (
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    向量维度由模型配置决定，建库后不可修改
                  </Text>
                )
              }
            >
              <Select
                aria-label="embedding-model-select"
                placeholder="请选择向量模型"
                loading={modelsLoading}
                notFoundContent="暂无可用向量模型"
                // 必须用 options prop，不能用 <Select.Option>：
                // antd 5.21.6 + rc-select 14.15.2 下，Option 的 label 会被当原始值处理，
                // 选中后框里显示的是雪花 ID（2118736767792418818）而不是模型名。
                options={embeddingModels.map((m) => ({
                  value: m.id,
                  label: `${m.providerName ? `${m.providerName} · ` : ''}${m.name}（${m.modelName}${m.embeddingDim ? `，${m.embeddingDim}维` : ''}）`,
                }))}
                optionRender={(option) => {
                  const m = embeddingModels.find((x) => x.id === option.value);
                  if (!m) return option.label;
                  const provider = providers.find((p) => p.code === m.providerCode);
                  const probe = modelProbes[`${m.id}:${m.embeddingDim}:${m.updatedAt ?? ''}`]?.result;
                  return (
                    <div>
                      <div
                        style={{
                          fontSize: 14,
                          display: 'flex',
                          alignItems: 'center',
                          gap: 8,
                        }}
                      >
                        <span>{m.providerName ? `${m.providerName} · ` : ''}</span>
                        <span>{m.name}</span>
                        {probe && (
                          <Tag
                            color={probe.reachable ? 'success' : 'error'}
                            style={{ marginInlineEnd: 0 }}
                          >
                            {probe.reachable ? '可达' : '不可达'}
                          </Tag>
                        )}
                      </div>
                      <div style={{ fontSize: 12, color: token.colorTextTertiary }}>
                        {m.modelName}
                        {m.embeddingDim ? ` · ${m.embeddingDim} 维` : ''}
                        {provider ? ` · ${provider.protocol} 协议` : ''}
                        {m.remark ? ` · ${m.remark}` : ''}
                      </div>
                      {probe && !probe.reachable && probe.reason && (
                        <div style={{ fontSize: 12, color: token.colorError }}>
                          {probe.reason}
                        </div>
                      )}
                    </div>
                  );
                }}
              />
            </Form.Item>
          )}

          {/* 选中模型后的信息条：探活状态 + 服务商协议。
              下拉里也能看到这些，但选项不展开就看不到 —— 这里再展示一次，
              建库前就能确认「这个模型通不通、走的是什么协议」。 */}
          {!editing && selectedModel && (
            <div
              data-testid="selected-model-info"
              style={{
                marginTop: -4,
                marginBottom: 16,
                padding: 12,
                borderRadius: 8,
                background: token.colorFillAlter,
              }}
            >
              <Space size={8} wrap style={{ marginBottom: 8 }}>
                <Text style={{ fontSize: 14 }}>{selectedModel.name}</Text>
                {selectedProbe?.result && (
                  <Tag
                    color={selectedProbe.result.reachable ? 'success' : 'error'}
                    style={{ marginInlineEnd: 0 }}
                  >
                    {selectedProbe.result.reachable ? '可达' : '不可达'}
                  </Tag>
                )}
                {selectedProvider && (
                  <Tag style={{ marginInlineEnd: 0 }}>
                    {selectedProvider.name} · {selectedProvider.protocol} 协议
                  </Tag>
                )}
              </Space>
              <div role="status" aria-live="polite" style={{ marginBottom: 8 }}>
                <Space wrap>
                  <Text type={selectedProbe?.incomplete ? 'warning' : 'secondary'} style={{ fontSize: 12 }}>
                    {selectedProbe?.pending ? '正在检测所选模型与维度…'
                      : selectedProbe?.incomplete ? '检测未完成，请检查网络后重新检测。'
                        : selectedProbe?.checkedAt
                          ? `${watchedDim} 维 · 检测于 ${new Date(selectedProbe.checkedAt).toLocaleTimeString()}（5 分钟内复用；不代表持续可用）`
                          : '选择模型与维度后检测连通性。'}
                  </Text>
                  <Button size="small" loading={selectedProbe?.pending} onClick={() => checkSelectedModel(true)}>
                    重新检测
                  </Button>
                </Space>
                {selectedProbe?.result && !selectedProbe.result.reachable && (
                  <div><Text type="warning" style={{ fontSize: 12 }}>模型当前不可达，请到模型管理检查配置、额度和服务状态后重新检测。</Text>
                    <Link to="/app/models"> 去模型管理</Link></div>
                )}
              </div>
              <div style={{ fontSize: 12, color: token.colorTextTertiary, wordBreak: 'break-all' }}>
                {selectedModel.modelName}
                {selectedProvider ? ` · ${selectedProvider.baseUrl}` : ''}
                {selectedModel.remark ? ` · ${selectedModel.remark}` : ''}
              </div>
            </div>
          )}

          {/* 向量维度：只有模型支持多档维度时才有得选。
              维度一旦建库就冻结（改维度 = 整库重建），且必须与 HNSW 索引表达式一致。 */}
          {!editing && selectedModel && (
            <Form.Item
              label="向量维度"
              name="embeddingDim"
              tooltip={
                supportedDims.length > 1
                  ? '该模型支持多个维度档位。维度在建库后冻结，改维度需要重建整个知识库。'
                  : '该模型只支持一个维度档位，由模型配置决定。'
              }
              extra={
                supportedDims.length > 1 ? (
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    维度越大召回越准、存储与检索开销也越高；建库后不可修改
                  </Text>
                ) : null
              }
            >
              <Select
                aria-label="embedding-dim-select"
                placeholder="请选择向量维度"
                options={supportedDims.map((d) => ({
                  value: d,
                  label:
                    d === selectedModel.embeddingDim
                      ? `${d} 维（模型默认）`
                      : `${d} 维`,
                }))}
                disabled={supportedDims.length <= 1}
              />
            </Form.Item>
          )}

          {/* 库级检索配置：默认继承全局，改动后才落库 */}
          <Divider style={{ margin: '4px 0 16px' }} orientation="left" plain>
            检索配置
          </Divider>
          <RetrievalConfigPanel
            value={retrievalDraft}
            onChange={setRetrievalDraft}
            globalDefaults={{
              topK: GLOBAL_DEFAULT_TOP_K,
              minScore: GLOBAL_DEFAULT_MIN_SCORE,
              maxHitsPerDocument: GLOBAL_DEFAULT_MAX_HITS_PER_DOCUMENT,
            }}
            inheritText={`继承全局默认（召回 ${GLOBAL_DEFAULT_TOP_K} 条 / 阈值 ${GLOBAL_DEFAULT_MIN_SCORE}）`}
            showMaxHits
            showExpandNeighbors
          />
          <Text type="secondary" style={{ fontSize: 12, display: 'block', marginTop: 8 }}>
            优先级：请求参数 &gt; Agent 绑定时的设置 &gt; 本库配置 &gt; 全局默认
          </Text>

          {/* 高级配置：切分策略 + 解析配置（仅新建）。存量库的切分配置在详情页改，
              因为它影响已登记文档要不要重新解析。 */}
          {!editing && (
            <Collapse
              style={{ marginTop: 8 }}
              activeKey={advancedOpen ? ['advanced'] : []}
              onChange={(keys) => setAdvancedOpen(keys.length > 0)}
              items={[
                {
                  key: 'advanced',
                  label: '高级配置（切分策略 / 解析配置）',
                  children: (
                    <Space direction="vertical" size={20} style={{ width: '100%' }}>
                      <div>
                        <Text strong style={{ fontSize: 13 }}>
                          切分策略
                        </Text>
                        <div style={{ marginTop: 8 }}>
                          <ChunkConfigForm
                            value={chunkConfigDraft}
                            onChange={setChunkConfigDraft}
                          />
                        </div>
                      </div>
                      <div>
                        <Text strong style={{ fontSize: 13 }}>
                          解析配置
                        </Text>
                        <div style={{ marginTop: 8 }}>
                          <ParseConfigForm
                            value={parseConfigDraft}
                            onChange={setParseConfigDraft}
                          />
                        </div>
                      </div>
                    </Space>
                  ),
                },
              ]}
            />
          )}
        </Form>
      </Modal>

      {/* 建库成功后的下一步选择 */}
      <CreatedKbModal
        open={Boolean(createdKb)}
        info={createdKb}
        onClose={() => setCreatedKb(null)}
      />
    </div>
  );
}

export default KnowledgePage;

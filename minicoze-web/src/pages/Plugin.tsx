// minicoze-web/src/pages/Plugin.tsx
import { useEffect, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  Alert,
  Button,
  Col,
  Input,
  Pagination,
  Row,
  Select,
  Space,
  Typography,
  theme
} from 'antd';
import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { listPlugins } from '../api/plugin';
import type { PluginDetailVO, PluginStatus, PluginType, PluginVO } from '../types/plugin';
import { EmptyState, ErrorState, LoadingState } from '../components/status';
import { errorTypeOf } from '../utils/errorType';
import { message } from '../utils/message';
import CreatePluginModal from '../components/plugin/CreatePluginModal';
import PluginCard from '../components/plugin/PluginCard';
import { STATUS_LABEL, TYPE_LABEL } from '../components/plugin/pluginLabels';

const { Title, Text } = Typography;

/** 全部类型 / 全部状态：下拉里的「不筛选」用空串以外的哨兵值，避免和 undefined 混淆 */
const ALL = 'all';

function matchKeyword(plugin: PluginVO, keyword: string): boolean {
  if (!keyword) return true;
  // 前端比后端匹配得宽：后端 keyword 只 like name，这里 name / code / description 都算
  return [plugin.name, plugin.code, plugin.description ?? ''].some((field) =>
    field.toLowerCase().includes(keyword)
  );
}

function PluginPage() {
  const navigate = useNavigate();
  const { token } = theme.useToken();

  // ---- 网络真相：只有 reloadKey 会动它 ----
  const [plugins, setPlugins] = useState<PluginVO[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const [serverTotal, setServerTotal] = useState(0);
  const [createOpen, setCreateOpen] = useState(false);

  // ---- 视图状态：改这几个值一个字节的网络请求都不发 ----
  const [keyword, setKeyword] = useState('');
  const [typeFilter, setTypeFilter] = useState<PluginType | typeof ALL>(ALL);
  const [statusFilter, setStatusFilter] = useState<PluginStatus | typeof ALL>(ALL);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(8);

  useEffect(() => {
    // ignore 标记：连点两次刷新时慢响应会后到，丢弃它才不会显示上一批数据
    let ignore = false;
    setLoading(true);
    setError(null);
    listPlugins()
      .then((data) => {
        if (ignore) return;
        setPlugins(data.list ?? []);
        setServerTotal(data.total ?? 0);
      })
      .catch((err: unknown) => {
        if (!ignore) setError(err);
      })
      .finally(() => {
        if (!ignore) setLoading(false);
      });
    return () => {
      ignore = true;
    };
  }, [reloadKey]);

  const filtered = useMemo(() => {
    const lower = keyword.trim().toLowerCase();
    return plugins.filter(
      (plugin) =>
        matchKeyword(plugin, lower) &&
        (typeFilter === ALL || plugin.type === typeFilter) &&
        (statusFilter === ALL || plugin.status === statusFilter)
    );
  }, [plugins, keyword, typeFilter, statusFilter]);

  const pageSlice = useMemo(
    () => filtered.slice((page - 1) * pageSize, page * pageSize),
    [filtered, page, pageSize]
  );

  const openDetail = (id: string) => navigate(`/app/plugin/detail?id=${encodeURIComponent(id)}`);

  const handleCreated = (detail: PluginDetailVO) => {
    setCreateOpen(false);
    message.success('插件已创建');
    // 新建完直接进到它自己的详情页，省掉「回列表再找一遍」
    openDetail(detail.id);
  };

  const header = (
    <div
      style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
        gap: token.marginSM,
        flexWrap: 'wrap',
        marginBottom: token.marginMD
      }}
    >
      <Space align="baseline" size={token.marginSM}>
        <Title level={4} style={{ margin: 0 }}>
          插件市场
        </Title>
        <Text type="secondary">管理 AI 可调用的工具</Text>
      </Space>
      <Space wrap>
        {/* 纯前端过滤：不发后端。后端 keyword 只 like name，搜 code 会拿到空数组 */}
        <Input
          allowClear
          prefix={<SearchOutlined />}
          placeholder="搜索名称 / 编码 / 描述"
          value={keyword}
          onChange={(event) => {
            setKeyword(event.target.value);
            setPage(1);
          }}
          style={{ width: 240 }}
        />
        <Select
          value={typeFilter}
          onChange={(value) => {
            setTypeFilter(value);
            setPage(1);
          }}
          style={{ width: 120 }}
          options={[
            { value: ALL, label: '全部类型' },
            { value: 'builtin', label: TYPE_LABEL.builtin },
            { value: 'http', label: TYPE_LABEL.http }
          ]}
        />
        <Select
          value={statusFilter}
          onChange={(value) => {
            setStatusFilter(value);
            setPage(1);
          }}
          style={{ width: 120 }}
          options={[
            { value: ALL, label: '全部状态' },
            { value: 'active', label: STATUS_LABEL.active.text },
            { value: 'disabled', label: STATUS_LABEL.disabled.text }
          ]}
        />
        <Button type="primary" icon={<PlusOutlined />} onClick={() => setCreateOpen(true)}>
          新建插件
        </Button>
        <Button icon={<ReloadOutlined />} onClick={() => setReloadKey((key) => key + 1)}>
          刷新
        </Button>
      </Space>
    </div>
  );

  const filterActive = keyword.trim() !== '' || typeFilter !== ALL || statusFilter !== ALL;

  let content: ReactNode;
  if (loading) {
    content = <LoadingState mode="page" rows={6} />;
  } else if (error) {
    content = (
      <ErrorState
        type={errorTypeOf(error)}
        description="插件列表加载失败，请确认后端服务已启动后重试"
        onRetry={() => setReloadKey((key) => key + 1)}
      />
    );
  } else if (plugins.length === 0) {
    content = (
      <EmptyState
        type="list"
        title="还没有插件"
        description="创建第一个插件，再给它添加工具，AI 就能调用了"
        action={
          <Button type="primary" icon={<PlusOutlined />} onClick={() => setCreateOpen(true)}>
            新建插件
          </Button>
        }
      />
    );
  } else if (filtered.length === 0) {
    content = (
      <EmptyState
        type="search"
        title="没有找到匹配的插件"
        description={`没有符合当前筛选条件的插件（库里共 ${plugins.length} 个），换个关键词或放宽筛选`}
        action={
          <Button
            onClick={() => {
              setKeyword('');
              setTypeFilter(ALL);
              setStatusFilter(ALL);
              setPage(1);
            }}
          >
            清除筛选
          </Button>
        }
      />
    );
  } else {
    content = (
      <>
        {/*
          后端 listPlugins 不接收 page / pageSize，total 塞的是 list.size()，
          所以今天 serverTotal 恒等于 plugins.length，这一行不会出现。
          留着是因为她一旦把真分页补上，这里只拿到第 1 页，
          而客户端过滤会在「第 1 页的 8 条」里再筛一遍 —— 页面写着「共 8 个插件」，
          实际库里可能有 30 个。一行黄字把一个静默的数据谎言变成可见的。
        */}
        {serverTotal !== plugins.length && (
          <Alert
            style={{ marginBottom: token.marginSM }}
            type="warning"
            showIcon
            message={`后端返回 total=${serverTotal}，但只给了 ${plugins.length} 条数据`}
            description="说明后端分页已经生效，而本页的搜索/筛选只在拿到的这一页里做。需要改回服务端分页。"
          />
        )}

        <Text type="secondary" style={{ display: 'block', marginBottom: token.marginSM }}>
          {filterActive
            ? `筛选出 ${filtered.length} 个 / 共 ${plugins.length} 个插件`
            : `共 ${plugins.length} 个插件`}
        </Text>

        <Row gutter={[24, 24]} align="stretch">
          {pageSlice.map((plugin) => (
            <Col xs={24} sm={12} md={8} lg={6} key={plugin.id} style={{ display: 'flex' }}>
              <PluginCard plugin={plugin} onOpen={openDetail} />
            </Col>
          ))}
        </Row>

        <div style={{ marginTop: token.marginLG, textAlign: 'right' }}>
          <Pagination
            current={page}
            pageSize={pageSize}
            total={filtered.length}
            showSizeChanger
            pageSizeOptions={[8, 12, 24]}
            showTotal={(total) => `共 ${total} 条`}
            onChange={(nextPage, nextSize) => {
              // 每页条数变了会让总页数变小，留在原页码可能落到空页上，所以改 size 一律回第 1 页
              setPage(nextSize !== pageSize ? 1 : nextPage);
              setPageSize(nextSize);
            }}
          />
        </div>
      </>
    );
  }

  return (
    <div>
      {header}
      {content}
      <CreatePluginModal
        open={createOpen}
        onClose={() => setCreateOpen(false)}
        onCreated={handleCreated}
      />
    </div>
  );
}

export default PluginPage;

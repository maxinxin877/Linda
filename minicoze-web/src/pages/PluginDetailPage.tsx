// minicoze-web/src/pages/PluginDetailPage.tsx
import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import {
  Avatar,
  Button,
  Card,
  Descriptions,
  Modal,
  Popconfirm,
  Space,
  Typography,
  theme
} from 'antd';
import { ArrowLeftOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import {
  deletePlugin,
  deletePluginTool,
  getPluginDetail,
  updatePluginToolStatus
} from '../api/plugin';
import type { PluginDetailVO, PluginToolVO } from '../types/plugin';
import { EmptyState, ErrorState, LoadingState } from '../components/status';
import { errorTypeOf } from '../utils/errorType';
import { formatDateTime } from '../utils/formatDateTime';
import { message } from '../utils/message';
import CreateToolModal from '../components/plugin/CreateToolModal';
import EditPluginModal from '../components/plugin/EditPluginModal';
import EditToolModal from '../components/plugin/EditToolModal';
import ToolTable from '../components/plugin/ToolTable';
import ToolTestModal from '../components/plugin/ToolTestModal';
import { pluginIcon } from '../components/plugin/pluginIcons';
import { STATUS_LABEL, TYPE_LABEL } from '../components/plugin/pluginLabels';

const { Title, Text, Paragraph } = Typography;

function PluginDetailPage() {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const [searchParams] = useSearchParams();
  const pluginId = searchParams.get('id');

  const [detail, setDetail] = useState<PluginDetailVO | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const [createToolOpen, setCreateToolOpen] = useState(false);
  const [editPluginOpen, setEditPluginOpen] = useState(false);
  const [testingTool, setTestingTool] = useState<PluginToolVO | null>(null);
  const [editingTool, setEditingTool] = useState<PluginToolVO | null>(null);

  useEffect(() => {
    // 地址栏里没有 id 就没得查，直接落到空态，不发一个注定 404 的请求
    if (!pluginId) {
      setLoading(false);
      return;
    }
    let ignore = false;
    setLoading(true);
    setError(null);
    getPluginDetail(pluginId)
      .then((data) => {
        if (!ignore) setDetail(data);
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
  }, [pluginId, reloadKey]);

  const toolSummary = useMemo(() => {
    const tools = detail?.tools ?? [];
    return { total: tools.length, active: tools.filter((tool) => tool.status === 'active').length };
  }, [detail]);

  const backToList = (
    <Button icon={<ArrowLeftOutlined />} onClick={() => navigate('/app/plugin')}>
      返回插件市场
    </Button>
  );

  if (!pluginId) {
    return (
      <EmptyState
        type="custom"
        title="缺少插件 ID"
        description="请从插件列表点击卡片进入详情页"
        action={backToList}
      />
    );
  }

  if (loading) {
    return <LoadingState mode="page" rows={8} />;
  }

  if (error) {
    return (
      <ErrorState
        type={errorTypeOf(error)}
        title="插件详情加载失败"
        description="请确认后端服务已启动后重试"
        onRetry={() => setReloadKey((key) => key + 1)}
      />
    );
  }

  if (!detail) {
    return (
      <EmptyState
        type="custom"
        title="插件不存在"
        description="后端没有返回这个插件的数据，可能已被删除"
        action={backToList}
      />
    );
  }

  const status = STATUS_LABEL[detail.status];
  // 内置插件的名称/描述由种子脚本维护，后端会拒绝修改、停用与删除，
  // 所以这些入口一律不渲染 —— 灰按钮同样会让人反复去点
  const isBuiltinPlugin = detail.type === 'builtin';

  const newToolButton = (
    <Button type="primary" icon={<PlusOutlined />} onClick={() => setCreateToolOpen(true)}>
      新增工具
    </Button>
  );

  /*
   * 插件级没有「停用 / 启用」按钮，这是刻意的。
   * plugin 表没有 created_by，status 的含义是「平台把这个插件下线」——
   * 列表与详情都按 active 过滤，一旦停用就从界面彻底消失，用户再也找不到它，
   * 启停于是变成单向门。工具级停用不受影响（详情仍返回 disabled 工具，可再启用）。
   * 要做用户可自管的停用，前提是先给 plugin 加 created_by 再按归属过滤。
   */
  const handleDeletePlugin = async () => {
    try {
      await deletePlugin(detail.id);
      message.success('插件已删除');
      navigate('/app/plugin');
    } catch (err: unknown) {
      console.error('删除插件失败', err);
    }
  };

  const handleToggleToolStatus = async (tool: PluginToolVO) => {
    const next = tool.status === 'active' ? 'disabled' : 'active';
    try {
      setDetail(await updatePluginToolStatus(detail.id, tool.id, next));
      message.success(next === 'active' ? '工具已启用' : '工具已停用');
    } catch (err: unknown) {
      console.error('切换工具状态失败', err);
    }
  };

  const handleDeleteTool = (tool: PluginToolVO) => {
    /*
     * 用 Modal.confirm 而不是把 Popconfirm 塞进表格操作列：
     * 表格有横向滚动 + 展开行，气泡会跟着 fixed 列一起漂到别的位置。
     */
    Modal.confirm({
      title: `删除工具「${tool.name}」？`,
      content: '删除后 AI 不再能看到这个工具；引用它的评测数据集与工作流节点会在下次执行时报错。',
      okText: '删除',
      okButtonProps: { danger: true },
      cancelText: '取消',
      onOk: async () => {
        try {
          await deletePluginTool(detail.id, tool.id);
          message.success('工具已删除');
          setReloadKey((key) => key + 1);
        } catch (err: unknown) {
          console.error('删除工具失败', err);
        }
      }
    });
  };

  return (
    <div>
      {/*
        布局里的面包屑只能按 pathname 匹配，拿不到插件名（不为一段面包屑在布局里发异步、
        也不为它新增一个 store），所以页面内自己再给一条带名字的层级。
      */}
      <Space size={token.marginXS} style={{ marginBottom: token.marginSM }}>
        <Link to="/app/plugin">插件市场</Link>
        <Text type="secondary">/</Text>
        <Text>{detail.name}</Text>
      </Space>

      <Card style={{ marginBottom: token.marginLG, borderRadius: token.borderRadiusLG }}>
        <div
          style={{
            display: 'flex',
            alignItems: 'flex-start',
            gap: token.marginSM,
            marginBottom: token.marginMD,
            flexWrap: 'wrap'
          }}
        >
          <Avatar
            shape="square"
            size={56}
            src={detail.icon || undefined}
            icon={pluginIcon(detail)}
            style={{
              // antd Avatar 的字色默认是白色，只覆盖 backgroundColor 会让图标看不见
              color: token.colorTextSecondary,
              backgroundColor: token.colorFillSecondary,
              borderRadius: token.borderRadius
            }}
          />
          <div style={{ flex: 1, minWidth: 0 }}>
            <Title level={4} style={{ margin: 0 }}>
              {detail.name}
            </Title>
            <Text code>{detail.code}</Text>
            {status && (
              <Text type="secondary" style={{ marginLeft: token.marginSM }}>
                {TYPE_LABEL[detail.type]}插件 · {status.text}
              </Text>
            )}
          </div>
          <Space wrap>
            {!isBuiltinPlugin && (
              <>
                <Button onClick={() => setEditPluginOpen(true)}>编辑</Button>
                <Popconfirm
                  title="删除这个插件？"
                  description="会连同其下所有自建工具一起软删除，引用它的 Agent 需先解绑"
                  okText="删除"
                  okButtonProps={{ danger: true }}
                  cancelText="取消"
                  onConfirm={handleDeletePlugin}
                >
                  <Button danger>删除</Button>
                </Popconfirm>
              </>
            )}
            <Button icon={<ReloadOutlined />} onClick={() => setReloadKey((key) => key + 1)}>
              刷新
            </Button>
            {backToList}
          </Space>
        </div>

        <Paragraph style={{ marginBottom: 0 }}>{detail.description || '暂无描述'}</Paragraph>
      </Card>

      <Card
        title="基本信息"
        size="small"
        style={{ marginBottom: token.marginLG, borderRadius: token.borderRadiusLG }}
      >
        <Descriptions column={2} size="small" bordered>
          <Descriptions.Item label="编码">{detail.code}</Descriptions.Item>
          <Descriptions.Item label="类型">{TYPE_LABEL[detail.type]}</Descriptions.Item>
          <Descriptions.Item label="状态">{status.text}</Descriptions.Item>
          <Descriptions.Item label="创建时间">{formatDateTime(detail.createdAt)}</Descriptions.Item>
          <Descriptions.Item label="工具数量">
            {toolSummary.active}/{toolSummary.total}（可用/总数）
          </Descriptions.Item>
        </Descriptions>
      </Card>

      <Card
        title={`工具（${toolSummary.total}）`}
        size="small"
        extra={newToolButton}
        style={{ borderRadius: token.borderRadiusLG }}
      >
        {toolSummary.total === 0 ? (
          <EmptyState
            type="list"
            title="该插件还没有工具"
            description="这个插件下还没有工具，添加工具后 AI 才能调用它"
            action={newToolButton}
          />
        ) : (
          <ToolTable
            tools={detail.tools}
            onTest={setTestingTool}
            onEdit={setEditingTool}
            onToggleStatus={handleToggleToolStatus}
            onDelete={handleDeleteTool}
          />
        )}
      </Card>

      <CreateToolModal
        open={createToolOpen}
        pluginId={detail.id}
        pluginName={detail.name}
        onClose={() => setCreateToolOpen(false)}
        onCreated={(next) => {
          // 后端 addTool 直接回新的 detail，省掉一次重新拉取
          setDetail(next);
          setCreateToolOpen(false);
          message.success('工具已创建');
        }}
      />

      {editPluginOpen && (
        <EditPluginModal
          open
          plugin={detail}
          onClose={() => setEditPluginOpen(false)}
          onUpdated={(next) => {
            setDetail(next);
            setEditPluginOpen(false);
            message.success('插件已更新');
          }}
        />
      )}

      {editingTool && (
        <EditToolModal
          open
          pluginId={detail.id}
          tool={editingTool}
          onClose={() => setEditingTool(null)}
          onUpdated={(next) => {
            setDetail(next);
            setEditingTool(null);
            message.success('工具已更新');
          }}
        />
      )}

      {testingTool && (
        <ToolTestModal
          open
          pluginId={detail.id}
          tool={testingTool}
          onClose={() => setTestingTool(null)}
        />
      )}
    </div>
  );
}

export default PluginDetailPage;

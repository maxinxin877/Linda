// minicoze-web/src/pages/PluginDetailPage.tsx
import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import {
  Avatar,
  Button,
  Card,
  Descriptions,
  Space,
  Typography,
  theme
} from 'antd';
import { ArrowLeftOutlined, DeleteOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { deletePlugin, getPluginDetail } from '../api/plugin';
import type { PluginDetailVO, PluginToolVO } from '../types/plugin';
import { EmptyState, ErrorState, LoadingState } from '../components/status';
import { confirmDelete } from '../components/status/confirmDelete';
import { errorTypeOf } from '../utils/errorType';
import { formatDateTime } from '../utils/formatDateTime';
import { message } from '../utils/message';
import CreateToolModal from '../components/plugin/CreateToolModal';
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
  const [testingTool, setTestingTool] = useState<PluginToolVO | null>(null);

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

  const removePlugin = () => {
    // 提示与 loading 都由 confirmDelete 统一处理，这里不再自己弹一次
    confirmDelete({
      title: `删除插件「${detail.name}」？`,
      content:
        '软删除：这个插件和它名下的工具会从列表里消失，已经产生的调用流水保留。' +
        '若仍被 Agent 绑定，后端会拒绝删除，需要先到 Agent 编辑页解绑。',
      onOk: async () => {
        await deletePlugin(detail.id);
        navigate('/app/plugin');
      }
    });
  };

  const newToolButton = (
    <Button type="primary" icon={<PlusOutlined />} onClick={() => setCreateToolOpen(true)}>
      新增工具
    </Button>
  );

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
          {/*
            删除只对自建（custom）插件渲染：内置插件由种子脚本维护，后端 40300 直接拒，
            按钮摆出来等于必然失败。设计稿上的「编辑」「停用」后端仍然没有接口，
            所以那两个照旧一个都不渲染，不做禁用占位。
          */}
          <Space>
            {detail.type === 'custom' && (
              <Button danger icon={<DeleteOutlined />} onClick={removePlugin}>
                删除插件
              </Button>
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
          <ToolTable tools={detail.tools} onTest={setTestingTool} />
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

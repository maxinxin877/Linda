// export default AppLayout;

import { useEffect, useState } from 'react';
import { Link, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { setMessageApi } from '../utils/message';
import LingDaLogo from '../assets/lingda-logo-refined.svg?react';
import {
  HomeOutlined,
  MessageOutlined,
  DatabaseOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  UserOutlined,
  FileOutlined,
  RobotOutlined,
  ApartmentOutlined,
  AppstoreOutlined,
  ApiOutlined,
  CloudServerOutlined,
  SettingOutlined,
  LogoutOutlined,
  KeyOutlined,
  NodeIndexOutlined,
} from '@ant-design/icons';
import { App as AntdApp, Avatar, Button, ConfigProvider, Dropdown, Layout, Menu, theme, Breadcrumb } from 'antd';
import { setModalApi } from '@/utils/confirm';
import { useAuthStore } from '../store';

const { Header, Content, Sider } = Layout;

function PanelLeftToggleIcon({ collapsed }: { collapsed: boolean }) {
  return (
    <svg
      viewBox="0 0 24 24"
      width="18"
      height="18"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <rect x="3" y="3" width="18" height="18" rx="2" />
      <path d="M9 3v18" />
      {collapsed ? <path d="m14 9 3 3-3 3" /> : <path d="m17 9-3 3 3 3" />}
    </svg>
  );
}

/**
 * 后台布局框架
 * 
 * 职责：
 * 1. 布局：侧边栏 + 顶栏 + 内容区（Outlet）
 * 2. 菜单：根据路径渲染对话记录 / 知识库目录 / 功能导航
 * 3. 面包屑：根据路径动态生成，可点击返回
 * 4. 全局 message：把 AntD 的 message 实例交给 utils/message.ts
 * 
 * 使用方式：作为 /app 路由的父级 element，所有后台页面共用此布局。
 */

function AppLayout() {
  const { message, modal } = AntdApp.useApp();
  const location = useLocation();
  const navigate = useNavigate();
  const { user, logout, fetchCurrentUser } = useAuthStore();
  const isChatRoute =
    location.pathname === '/app' ||
    location.pathname === '/app/conversation' ||
    location.pathname === '/app/chat' ||
    location.pathname.startsWith('/app/chat/');

  const [collapsed, setCollapsed] = useState(false);

  const {
    token: { colorBgContainer, borderRadiusLG },
  } = theme.useToken();

  // 全局消息与弹窗实例
  useEffect(() => {
    setMessageApi(message);
    setModalApi(modal);

    return () => setModalApi(null);
  }, [message, modal]);

  // 校准当前用户信息
  useEffect(() => {
    void fetchCurrentUser();
  }, [fetchCurrentUser]);

  // 侧边栏菜单
  const menuItems = (() => {

    return [
      {
        key: '/app/home',
        icon: <HomeOutlined />,
        label: <Link to="/app/home">工作台</Link>,
      },
      {
        key: '/app/chat',
        icon: <MessageOutlined />,
        label: <Link to="/app/chat">对话</Link>,
      },
      {
        key: '/app/traces',
        icon: <NodeIndexOutlined />,
        label: <Link to="/app/traces">链路追踪</Link>,
      },
      {
        key: '/app/agents',
        icon: <RobotOutlined />,
        label: <Link to="/app/agents">Agent 搭建</Link>,
      },
      {
        key: '/app/models',
        icon: <CloudServerOutlined />,
        label: <Link to="/app/models">模型管理</Link>,
      },
      {
        key: '/app/knowledge',
        icon: <DatabaseOutlined />,
        label: <Link to="/app/knowledge">知识库</Link>,
      },
      {
        key: '/app/files',
        icon: <FileOutlined />,
        label: <Link to="/app/files">文件资源</Link>,
      },
      {
        key: '/app/workflow',
        icon: <ApartmentOutlined />,
        label: <Link to="/app/workflow">工作流</Link>,
      },
      {
        key: '/app/plugin',
        icon: <AppstoreOutlined />,
        label: <Link to="/app/plugin">插件市场</Link>,
      },
      {
        key: '/app/openapi',
        icon: <ApiOutlined />,
        label: <Link to="/app/openapi">开放平台</Link>,
      },
      {
        key: '/app/keys',
        icon: <KeyOutlined />,
        label: <Link to="/app/keys">API Key</Link>,
      },
      {
        key: '/app/settings',
        icon: <SettingOutlined />,
        label: <Link to="/app/settings">设置</Link>,
      },
    ];
  })();

  // 面包屑
  function getBreadcrumbItems(pathname: string) {
    if (pathname === '/app') {
      return [{ title: '首页' }];
    }

    if (pathname === '/app/conversation' || pathname === '/app/chat') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '对话' },
      ];
    }

    if (pathname === '/app/home') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '工作台' },
      ];
    }

    if (pathname === '/app/agents') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: 'Agent搭建' },
      ];
    }

    if (pathname === '/app/knowledge') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '知识库' },
      ];
    }

    if (pathname.startsWith('/app/knowledge/')) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/knowledge">知识库</Link> },
        { title: '知识库详情' },
      ];
    }
    if (pathname === '/app/files' || pathname.startsWith('/app/files/')) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '文件资源' },
      ];
    }

    if (pathname === '/app/workflow') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '工作流' },
      ];
    }

    if (pathname === '/app/plugin') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '插件市场' },
      ];
    }

    if (pathname === '/app/plugin/eval') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/plugin">插件市场</Link> },
        { title: '插件评测' },
      ];
    }

    // 必须排在下面那条 /app/plugin/ 兜底之前：评测页也在 /app/plugin/ 下面，
    // 走到那条兜底就会被显示成「插件详情」
    if (pathname.startsWith('/app/plugin/eval')) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/plugin">插件市场</Link> },
        { title: <Link to="/app/plugin/eval">插件评测</Link> },
        { title: '评测集' },
      ];
    }

    if (pathname.startsWith('/app/plugin/')) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/plugin">插件市场</Link> },
        { title: '插件详情' },
      ];
    }

    if (pathname === '/app/openapi') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '开放平台' },
      ];
    }

    // 文档 / 试用 / SDK 都是开放平台下的二级页，面包屑带上级入口可返回
    if (
      pathname === '/app/sdk' ||
      pathname === '/app/docs' ||
      pathname === '/app/try'
    ) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/openapi">开放平台</Link> },
        { title: pathname === '/app/docs' ? 'API 文档' : pathname === '/app/try' ? 'API 试用' : 'SDK' },
      ];
    }

    if (pathname.startsWith('/app/traces/')) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/traces">链路追踪</Link> },
        { title: '链路详情' },
      ];
    }

    if (pathname === '/app/traces') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '链路追踪' },
      ];
    }

    if (pathname === '/app/keys') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/openapi">开放平台</Link> },
        { title: 'API Key' },
      ];
    }

    if (pathname === '/app/settings') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '设置' },
      ];
    }

    return [{ title: '首页' }];
  }

  // const resetRoute = useResetRoute();
  const userDropdown = (
    <ConfigProvider
      theme={{
        components: {
          Dropdown: {
            // 菜单项 hover 时背景色 = 樱花粉
            controlItemBgHover: '#1e88e5'
          }
        }
      }}
    >
      <Dropdown
        menu={{
          items: [
            {
              key: 'profile',
              icon: <UserOutlined />,
              label: '个人中心'
            },
            {
              type: 'divider'
            },
            {
              key: 'logout',
              icon: <LogoutOutlined />,
              label: '退出登录'
            }
          ],
          onClick: async ({ key }) => {
            if (key === 'profile') {
              navigate('/app/profile');
            } else if (key === 'logout') {
              await logout();
              navigate('/login');
            }
          }
        }}
        placement="bottomRight"
      >
        <div
          className="app-layout__user-trigger"
          style={{
            display: 'flex',
            alignItems: 'center',
            gap: 8,
            cursor: 'pointer',
            padding: '0 8px'
          }}
        >
          <Avatar
            size="small"
            src={user?.avatar}
            icon={<UserOutlined />}
          />
          <span className="app-layout__user-name">
            {user?.nickname || user?.username || user?.email || '未登录'}
          </span>
        </div>
      </Dropdown>
    </ConfigProvider>
  );

  return (
    <Layout
      className={isChatRoute ? 'app-layout app-layout--chat' : 'app-layout'}
      style={{ minHeight: '100vh' }}
    >
      <Sider
        trigger={null}
        collapsible
        collapsed={collapsed}
        // 宽度与折叠宽度沿用原版 176/64：侧栏里要放下 6 个中文菜单项，
        // 再窄会挤成两行
        width={176}
        collapsedWidth={64}
        className={isChatRoute ? 'app-layout__sider--chat' : undefined}
        style={{
          background: isChatRoute ? 'var(--surface-sunken)' : 'var(--surface-page)',
          borderRight: '1px solid var(--line-default)',
          overflow: 'hidden',
          // 主菜单固定在左侧：页面是整页滚动，Sider 默认会跟着滚走，
          // 菜单一滚就找不到了。
          // alignSelf: flex-start 是关键 —— 不加的话 flex 会把它拉伸到容器高度，
          // sticky 就失去意义。
          // 对话页是独立全屏布局、自身不滚动，不加这层固定。
          ...(isChatRoute
            ? {}
            : {
                position: 'sticky',
                top: 0,
                alignSelf: 'flex-start',
                height: '100vh'
              })
        }}
      >
        <div className={isChatRoute ? 'app-layout__sider-inner--chat' : undefined}>
          <div
            className={isChatRoute ? 'app-layout__brand--chat' : undefined}
            style={
              isChatRoute
                ? undefined
                : {
                    height: 60,
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    padding: collapsed ? 8 : '0 12px',
                    overflow: 'hidden'
                  }
            }
          >
            {/* 展开态放完整横版（脸 + miniCoze 文字）；
                折叠态 Sider 只有 176-112=64px 宽，横版放不下，才用 viewBox 裁出左侧 80×80 的纽扣脸 */}
            {collapsed ? (
              <LingDaLogo viewBox="0 0 80 80" width={0} />
            ) : (
              <LingDaLogo width={132} height={44} />
            )}
            {isChatRoute && (
              <Button
                type="text"
                className="app-layout__panel-toggle"
                icon={<PanelLeftToggleIcon collapsed={collapsed} />}
                onClick={() => setCollapsed(!collapsed)}
                aria-label={collapsed ? '展开功能栏' : '收起功能栏'}
                title={collapsed ? '展开功能栏' : '收起功能栏'}
              />
            )}
          </div>

          <ConfigProvider
            theme={{
              components: {
                Menu: {
                  itemHeight: 40,
                  itemMarginBlock: 3,
                  itemMarginInline: 8,
                  itemPaddingInline: 12,
                  itemBorderRadius: 8,
                  iconSize: 16
                }
              }
            }}
          >
            <Menu
              mode="inline"
              selectedKeys={[
                // /app/plugin/detail 没有独立菜单项，回落到一级模块，否则点进详情侧边栏会整栏取消选中
                location.pathname.startsWith('/app/plugin/')
                  ? '/app/plugin'
                  : location.pathname
              ]}
              items={menuItems}
              className={isChatRoute ? 'app-layout__navigation--chat' : undefined}
              style={{
                background: 'transparent',
                borderInlineEnd: 'none',
                fontSize: 13,
                paddingTop: 6
              }}
            />
          </ConfigProvider>

          {isChatRoute && <div className="app-layout__user-entry">{userDropdown}</div>}
        </div>
      </Sider>

      {/* 右侧主区域（包括顶栏和内容区） */}
      <Layout
        style={
          isChatRoute
            ? { height: '100vh', minHeight: 0, minWidth: 0 }
            : { minWidth: 0 }
        }
      >
        {/* 对话页把顶栏整个让给对话页自己（它有自己的会话标题条），
            否则两层标题叠在一起 */}
        {!isChatRoute && (
          <Header
            style={{
              height: 60,
              lineHeight: '60px',
              padding: '0 4px 0 0',
              background: colorBgContainer,
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              borderBottom: '1px solid var(--line-default)',
              // 顶栏吸顶：内容滚动时面包屑与用户信息始终可见
              position: 'sticky',
              top: 0,
              zIndex: 10
            }}
          >
            {/* 折叠按钮 + 面包屑 */}
            <div style={{ display: 'flex', alignItems: 'center', gap: 8, minWidth: 0 }}>
              <Button
                type="text"
                icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
                onClick={() => setCollapsed(!collapsed)}
                style={{ fontSize: 16, width: 56, height: 60, flexShrink: 0 }}
                aria-label={collapsed ? '展开导航' : '收起导航'}
              />

              <Breadcrumb items={getBreadcrumbItems(location.pathname)} />
            </div>

            {/* 用户信息 */}
            <div style={{ display: 'flex', alignItems: 'center', paddingRight: 16, flexShrink: 0 }}>
              {userDropdown}
            </div>
          </Header>
        )}

        {/* 页面内容 */}
        <Content
          // 对话页要让内容区铺满（它自己管滚动与背景），
          // 其他页面保留 20px 卡片式留白；Agent 编辑页需要整幅铺开
          className={
            location.pathname.startsWith('/app/agents/')
              ? 'app-content-agent-edit'
              : undefined
          }
          style={
            isChatRoute
              ? {
                  margin: 0,
                  padding: 0,
                  background: 'transparent',
                  borderRadius: 0,
                  overflow: 'hidden',
                  minWidth: 0,
                  minHeight: 0
                }
              : {
                  margin: 20,
                  padding: 20,
                  background: colorBgContainer,
                  borderRadius: borderRadiusLG,
                  minWidth: 0,
                  minHeight: 0
                }
          }
        >
          <Outlet />
        </Content>
      </Layout>
    </Layout>
  );
}

export default AppLayout;

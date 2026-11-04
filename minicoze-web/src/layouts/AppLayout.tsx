// minicoze-web/src/layouts/AppLayout.tsx
// 布局：顶部导航 + 内容区；同时把 AntD <App> 的 message 实例交给工具函数。
//
// 遵循《MiniCoze UI 设计规范》：
//   §2.5 顶栏背景 #FFFFFF（由 token.colorBgContainer 控制）
//   §4.1 内容区边距 24px（token.paddingLG）
//   §7.3 不写死颜色/间距，一律取 theme token
import { useEffect } from 'react';
import { App as AntdApp, Layout, Menu, theme } from 'antd';
import { Link, Outlet, useLocation } from 'react-router-dom';
import { setMessageApi } from '../utils/message';

const { Header, Content } = Layout;

export default function AppLayout() {
  const { message } = AntdApp.useApp();
  const { token } = theme.useToken();
  const location = useLocation();

  useEffect(() => {
    setMessageApi(message);
  }, [message]);

  // 联调工具页（/try）刻意不进导航：它要求手填 API Key，普通登录用户没有，
  // 放在产品菜单里语义也不对。路由保留，直接访问 /try 即可打开。
  const navItems = [
    { key: '/', label: <Link to="/">首页</Link> },
    { key: '/chat', label: <Link to="/chat">对话</Link> },
    { key: '/keys', label: <Link to="/keys">API Key</Link> },
    { key: '/docs', label: <Link to="/docs">API 文档</Link> }
  ];

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Header
        style={{
          // 规范 §2.5：顶栏白色（不再用 AntD 默认的深色）
          background: token.colorBgContainer,
          paddingInline: token.padding,
          borderBottom: `1px solid ${token.colorBorderSecondary}`,
          display: 'flex',
          alignItems: 'center'
        }}
      >
        <Menu
          // 不写 theme="dark"：跟随全局主题（浅色），选中态由 Menu.itemSelectedBg 控制
          mode="horizontal"
          selectedKeys={[location.pathname]}
          style={{
            flex: 1,
            background: 'transparent',
            borderBottom: 'none'
          }}
          items={navItems}
        />
      </Header>
      <Content style={{ padding: token.paddingLG }}>
        <Outlet />
      </Content>
    </Layout>
  );
}

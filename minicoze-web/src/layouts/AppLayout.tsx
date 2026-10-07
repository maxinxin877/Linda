// minicoze-web/src/layouts/AppLayout.tsx
import { useEffect } from 'react';
import { App as AntdApp, Layout, Menu } from 'antd';
import { Link, Outlet, useLocation } from 'react-router-dom';
import { setMessageApi } from '../utils/message';

const { Header, Content } = Layout;

/** 布局占位：顶部导航 + 内容区；同时把 AntD <App> 的 message 实例交给工具函数 */
export default function AppLayout() {
  const { message } = AntdApp.useApp();
  const location = useLocation();

  useEffect(() => {
    setMessageApi(message);
  }, [message]);

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Header>
        <Menu
          theme="dark"
          mode="horizontal"
          selectedKeys={[location.pathname]}
          items={[
            { key: '/', label: <Link to="/">首页</Link> },
            { key: '/chat', label: <Link to="/chat">对话</Link> }
          ]}
        />
      </Header>
      <Content style={{ padding: 24 }}>
        <Outlet />
      </Content>
    </Layout>
  );
}

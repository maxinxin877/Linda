// minicoze-web/src/layouts/AppLayout.tsx
import { useEffect, useState } from 'react';
import { Link, Outlet, useLocation } from 'react-router-dom';
import { setMessageApi } from '../utils/message';
import MiniCozeLogo from '../assets/miniCoze-logo.svg?react'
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
  ControlOutlined,
  ReadOutlined
} from '@ant-design/icons';
import { App as AntdApp,Button, Layout, Menu, theme, Breadcrumb } from 'antd';
import { useResetRoute } from '@/utils/resetRoute';
import { setModalApi } from '@/utils/confirm';


const { Header, Content, Sider } = Layout;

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
  const { message,modal } = AntdApp.useApp();
  const location = useLocation();

  useEffect(() => {
    setMessageApi(message);
    setModalApi(modal);
    // 离开 AppLayout 时释放实例：否则在 AppLayout 外的页面（如登录页）调用
    // ConfirmDelete 会用到已卸载的 hook，报 “not connected to any Modal element”。
    return () => setModalApi(null);
  }, [message,modal]);

  // 控制侧边栏折叠的状态
  const [collapsed, setCollapsed] = useState(false);
  const {
    token: { colorBgContainer, borderRadiusLG },
  } = theme.useToken();

  // 侧边栏菜单（对话页面和后台系统）
  const menuItems = (() => {

    const path = location.pathname;
    // 对话页：侧边栏显示对话记录
    if (path === '/app' || path.startsWith('/app/chat')) {
      return [
        { key: '/app/chat/1', label: '对话记录 1' },
        { key: '/app/chat/2', label: '对话记录 2' },
        { key: '/app/chat/3', label: '对话记录 3' },
      ];
    }

    // 知识库：侧边栏显示知识库目录 + 文件资源
    if (path.startsWith('/app/knowledge')) {
      return [
        { 
          key: '/app/knowledge', 
          icon: <DatabaseOutlined />, 
          label: <Link to="/app/knowledge">知识库</Link>, 
        },
        {
          key: '/app/knowledge/files', 
          icon: <FileOutlined />, 
          label: <Link to="/app/knowledge/files">文件资源</Link>,
        },
      ];
    }

    // 其他模块：侧边栏显示功能导航
    return [
      { key: '/app/home', icon: <HomeOutlined />, label: <Link to="/app/home">工作台</Link> },
      { key: '/app', icon: <MessageOutlined />, label: <Link to="/app">对话</Link> },
      { key: '/app/agent', icon: <RobotOutlined />, label: <Link to="/app/agent">Agent 搭建</Link> },
      { key: '/app/knowledge', icon: <DatabaseOutlined />, label: <Link to="/app/knowledge">知识库</Link> },
      { key: '/app/knowledge/files', icon: <FileOutlined />, label: <Link to="/app/knowledge/files">文件资源</Link> },
      { key: '/app/workflow', icon: <ApartmentOutlined />, label: <Link to="/app/workflow">工作流</Link> },
      { key: '/app/plugin', icon: <AppstoreOutlined />, label: <Link to="/app/plugin">插件</Link> },
      { key: '/app/sdk', icon: <ApiOutlined />, label: <Link to="/app/sdk">API / SDK</Link> },
      { key: '/app/models', icon: <CloudServerOutlined />, label: <Link to="/app/models">模型管理</Link> },
      { key: '/app/modal-config', icon: <ControlOutlined />, label: <Link to="/app/modal-config">模型配置</Link> },
      { key: '/app/help', icon: <ReadOutlined />, label: <Link to="/app/help">帮助中心</Link> },
      { key: '/app/settings', icon: <SettingOutlined />, label: <Link to="/app/settings">设置</Link> },
    ];
  })();

  // 面包屑动态路由（点击面包屑可返回指定页面）
  function getBreadcrumbItems(pathname: string) {
    if (pathname === '/app') {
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
    if (pathname === '/app/usage') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/home">工作台</Link> },
        { title: '用量统计' },
      ];
    }
    if (pathname === '/app/agent') {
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
    if (pathname.startsWith('/app/knowledge/files')) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/knowledge">知识库</Link> },
        { title: '文件资源' },
      ];
    }
    if (/^\/app\/knowledge\/\d+$/.test(pathname)) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/knowledge">知识库</Link> },
        { title: '知识库详情' },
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
        { title: '插件' },
      ];
    }
    if (pathname === '/app/sdk') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: 'API/SDK' },
      ];
    }
    if (pathname === '/app/modal-config') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '模型配置' },
      ];
    }
    if (pathname === '/app/help') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '帮助中心' },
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

  // 重置路由
  const resetRoute = useResetRoute()
  
  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider trigger={null} collapsible collapsed={collapsed} style={{ background: '#F7F8FA' }}>
        <div style={{ height: 64, display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
          <MiniCozeLogo style={{ width: 40, height: 40 }} />
        </div>
        <Menu
          mode="inline"
          selectedKeys={[location.pathname]}
          items={menuItems}
          style={{ background: 'transparent', borderInlineEnd: 'none' }}
        />
      </Sider>

      {/* 右侧主区域（包括顶栏和内容区） */}
      <Layout>
        {/* 顶部顶栏 */}
        <Header style={{ padding: 0, background: colorBgContainer, display:'flex', alignItems:'center', justifyContent:'space-between' }}>
          {/* 左侧：折叠按钮和面包屑 */}
          <div style={{display:'flex', alignItems:'center',justifyContent:'space-between'}}>
            {/* 折叠按钮 */}
            <Button
              type="text"
              icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
              onClick={() => setCollapsed(!collapsed)}
              style={{
                fontSize: '16px',
                width: 64,
                height: 64,
              }}
            />

            {/* 面包屑 */}
            <Breadcrumb items={
              getBreadcrumbItems(location.pathname)
            }/>
          </div>

          {/* 右侧：用户头像 */}
          <div style={{display:'flex',alignItems:'center'}}>
            <Button type='text' icon={<UserOutlined/>}>用户区</Button>
          </div>
        </Header>

        <Content
          style={{
            margin: '20px 16px',
            padding: 10,
            background: colorBgContainer,
            borderRadius: borderRadiusLG,
          }}
        >
          <Outlet/>
        </Content>
      </Layout>
    </Layout>
  );

 
}

export default AppLayout;
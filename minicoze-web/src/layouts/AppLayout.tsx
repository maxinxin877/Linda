// // minicoze-web/src/layouts/AppLayout.tsx
// import { useEffect, useState } from 'react';
// import { Link, Outlet, useLocation, useNavigate } from 'react-router-dom';
// import { setMessageApi } from '../utils/message';
// import LingDaLogo from '../assets/lingda-logo-refined.svg?react'
// import {
//   HomeOutlined,
//   MessageOutlined,
//   DatabaseOutlined,
//   MenuFoldOutlined,
//   MenuUnfoldOutlined,
//   UserOutlined,
//   FileOutlined,
//   RobotOutlined,
//   ApartmentOutlined,
//   AppstoreOutlined,
//   ApiOutlined,
//   CloudServerOutlined,
//   SettingOutlined,
//   LogoutOutlined,
//   KeyOutlined,
//   NodeIndexOutlined
// } from '@ant-design/icons';
// import { App as AntdApp, Avatar, Button, ConfigProvider, Dropdown, Layout, Menu, theme, Breadcrumb } from 'antd';
// import { useResetRoute } from '@/utils/resetRoute';
// import { setModalApi } from '@/utils/confirm';
// import { useAuthStore } from '../store';


// const { Header, Content, Sider } = Layout;

// /**
//  * 后台布局框架
//  * 
//  * 职责：
//  * 1. 布局：侧边栏 + 顶栏 + 内容区（Outlet）
//  * 2. 菜单：根据路径渲染对话记录 / 知识库目录 / 功能导航
//  * 3. 面包屑：根据路径动态生成，可点击返回
//  * 4. 全局 message：把 AntD 的 message 实例交给 utils/message.ts
//  * 
//  * 使用方式：作为 /app 路由的父级 element，所有后台页面共用此布局。
//  */

// function AppLayout() {
//   const { message, modal } = AntdApp.useApp();
//   const location = useLocation();
//   const navigate = useNavigate();
//   const { user, logout, fetchCurrentUser } = useAuthStore();

//   useEffect(() => {
//     setMessageApi(message);
//     setModalApi(modal);
//     // 离开 AppLayout 时释放实例：否则在 AppLayout 外的页面（如登录页）调用
//     // ConfirmDelete 会用到已卸载的 hook，报 "not connected to any Modal element"。
//     return () => setModalApi(null);
//   }, [message, modal]);

//   // 挂载时用服务端数据校准一次身份：localStorage 里的副本可能已被后端改过
//   // （昵称/头像/个人空间），或令牌其实早已失效。失败时 fetchCurrentUser 内部
//   // 会 clearUser，请求层在刷新也失败时统一跳登录页。
//   useEffect(() => {
//     void fetchCurrentUser();
//   }, [fetchCurrentUser]);

//   // 控制侧边栏折叠的状态
//   const [collapsed, setCollapsed] = useState(false);
//   const {
//     token: { colorBgContainer, borderRadiusLG },
//   } = theme.useToken();

//   // 侧边栏菜单（对话页面和后台系统）
//   const menuItems = (() => {

//   const path = location.pathname;

//   // 知识库：侧边栏显示知识库目录 + 文件资源
//   if (path.startsWith('/app/knowledge')) {
//     return [
//       { key: '/app/knowledge', icon: <DatabaseOutlined />, label: <Link to="/app/knowledge">知识库</Link> },
//       { key: '/app/knowledge/files', icon: <FileOutlined />, label: <Link to="/app/knowledge/files">文件资源</Link> },
//     ];
//   }

//   // 其他模块：侧边栏显示功能导航
//   return [
//     { key: '/app/home', icon: <HomeOutlined />, label: <Link to="/app/home">工作台</Link> },
//     { key: '/app/chat', icon: <MessageOutlined />, label: <Link to="/app/chat">对话</Link> },
//     { key: '/app/agents', icon: <RobotOutlined />, label: <Link to="/app/agents">Agent 搭建</Link> },
//     { key: '/app/models', icon: <CloudServerOutlined />, label: <Link to="/app/models">模型管理</Link> },
//     { key: '/app/knowledge', icon: <DatabaseOutlined />, label: <Link to="/app/knowledge">知识库</Link> },
//     { key: '/app/workflow', icon: <ApartmentOutlined />, label: <Link to="/app/workflow">工作流</Link> },
//     { key: '/app/plugin', icon: <AppstoreOutlined />, label: <Link to="/app/plugin">插件市场</Link> },
//     // 文档页是核心 D 的交付物（/app/docs）；这里直接指过去，避免点进来是空白占位页
//     { key: '/app/docs', icon: <ApiOutlined />, label: <Link to="/app/docs">API / SDK</Link> },
//     { key: '/app/traces', icon: <NodeIndexOutlined />, label: <Link to="/app/traces">链路追踪</Link> },
//     // 核心 D：API Key 管理（6 接口）。/app/try 是调试工具，只挂路由不进菜单
//     { key: '/app/keys', icon: <KeyOutlined />, label: <Link to="/app/keys">API Key</Link> },
//     { key: '/app/settings', icon: <SettingOutlined />, label: <Link to="/app/settings">设置</Link> },
//     ];
//   })();

//   // 面包屑动态路由（点击面包屑可返回指定页面）
//   function getBreadcrumbItems(pathname: string) {
//     if (pathname === '/app') return [{ title: '首页' }];
//     if (pathname === '/app/conversation') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: '对话' },
//       ];
//     }
//     if (pathname === '/app/home') {
//           return [
//             { title: <Link to="/app">首页</Link> },
//             { title: '工作台' },
//           ];
//         }
//     if (pathname === '/app/chat') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: '对话' },
//       ];
//     }
//     if (pathname === '/app/agents') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: 'Agent搭建' },
//       ];
//     }
//     if (pathname === '/app/knowledge') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: '知识库' },
//       ];
//     }
//     if (pathname.startsWith('/app/knowledge/')) {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: <Link to="/app/knowledge">知识库</Link> },
//         { title: '文件资源' },
//       ];
//     }
//     if (pathname === '/app/workflow') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: '工作流' },
//       ];
//     }
//     if (pathname === '/app/plugin') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: '插件市场' },
//       ];
//     }
//     // 必须写在下面那条 startsWith 之前：if 链命中即返回，否则详情页会走到兜底分支
//     if (pathname === '/app/plugin/detail') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: <Link to="/app/plugin">插件市场</Link> },
//         { title: '插件详情' },
//       ];
//     }
//     if (pathname.startsWith('/app/plugin/')) {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: <Link to="/app/plugin">插件市场</Link> },
//         { title: '插件详情' },
//       ];
//     }
//     // /app/sdk 是历史路径，内容已与 /app/docs 相同，面包屑按同一级处理
//     if (pathname === '/app/sdk' || pathname === '/app/docs') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: 'API/SDK' },
//       ];
//     }
//     // 详情页那条必须放在列表页判断之前，否则 /app/traces/xxx 会命中列表分支
//     if (pathname.startsWith('/app/traces/')) {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: <Link to="/app/traces">链路追踪</Link> },
//         { title: '链路详情' },
//       ];
//     }
//     if (pathname === '/app/traces') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: '链路追踪' },
//       ];
//     }
//     if (pathname === '/app/keys') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: 'API Key' },
//       ];
//     }
//     if (pathname === '/app/try') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: 'API 试用' },
//       ];
//     }
//     if (pathname === '/app/settings') {
//       return [
//         { title: <Link to="/app">首页</Link> },
//         { title: '设置' },
//       ];
//     }
//     return [{ title: '首页' }];
//   }

//   // 重置路由
//   const resetRoute = useResetRoute()
  
//   return (
//     <Layout style={{ minHeight: '100vh' }}>
//       <Sider trigger={null} collapsible collapsed={collapsed} style={{ background: 'var(--surface-page)' }}>
//         <div style={{ height: 64, display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
//           {/* 展开态放完整横版（脸 + miniCoze 文字），按原图 240×80 的 3:1 比例给 168×56；
//               折叠态 Sider 只有 80px 宽，横版放不下，才用 viewBox 裁出左侧 80×80 的纽扣脸 */}
//           {collapsed ? (
//             <LingDaLogo viewBox="0 0 80 80" width={0} height={0} />
//           ) : (
//             <LingDaLogo width={140} height={45} />
//           )}
//         </div>
//         <Menu
//           mode="inline"
//           selectedKeys={[
//             // /app/plugin/detail 没有独立菜单项，回落到一级模块，否则点进详情侧边栏会整栏取消选中
//             location.pathname.startsWith('/app/plugin/') ? '/app/plugin' : location.pathname
//           ]}
//           items={menuItems}
//           style={{ background: 'transparent', borderInlineEnd: 'none' }}
//         />
//       </Sider>

//       {/* 右侧主区域（包括顶栏和内容区） */}
//       <Layout>
//         {/* 顶部顶栏 */}
//         <Header style={{ padding: 0, background: colorBgContainer, display:'flex', alignItems:'center', justifyContent:'space-between' }}>
//           {/* 左侧：折叠按钮和面包屑 */}
//           <div style={{display:'flex', alignItems:'center',justifyContent:'space-between'}}>
//             {/* 折叠按钮 */}
//             <Button
//               type="text"
//               icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
//               onClick={() => setCollapsed(!collapsed)}
//               style={{
//                 fontSize: '16px',
//                 width: 64,
//                 height: 64,
//               }}
//             />

//             {/* 面包屑 */}
//             <Breadcrumb items={
//               getBreadcrumbItems(location.pathname)
//             }/>
//           </div>

//           {/* 右侧：用户信息下拉菜单 */}
//           <div style={{display:'flex',alignItems:'center', paddingRight: 16}}>
//             <ConfigProvider
//               theme={{
//                 components: {
//                   Dropdown: {
//                     // 菜单项 hover 时背景色 = 樱花粉
//                     controlItemBgHover: '#1e88e5'
//                   }
//                 }
//               }}
//             >
//             <Dropdown
//               menu={{
//                 items: [
//                   {
//                     key: 'profile',
//                     icon: <UserOutlined />,
//                     label: '个人中心'
//                   },
//                   {
//                     type: 'divider'
//                   },
//                   {
//                     key: 'logout',
//                     icon: <LogoutOutlined />,
//                     label: '退出登录'
//                   }
//                 ],
//                 onClick: async ({ key }) => {
//                   if (key === 'profile') {
//                     navigate('/app/profile');
//                   } else if (key === 'logout') {
//                     await logout();
//                     navigate('/login');
//                   }
//                 }
//               }}
//               placement="bottomRight"
//             >
//               <div
//                 style={{
//                   display: 'flex',
//                   alignItems: 'center',
//                   gap: 8,
//                   cursor: 'pointer',
//                   padding: '0 8px'
//                 }}
//               >
//                 <Avatar
//                   size="small"
//                   src={user?.avatar}
//                   icon={<UserOutlined />}
//                 />
//                 <span>{user?.nickname || user?.username || user?.email || '未登录'}</span>


//               </div>
//             </Dropdown>
//             </ConfigProvider>
//           </div>
//         </Header>

//         <Content
//           className={location.pathname.startsWith('/app/agents/') ? 'app-content-agent-edit' : undefined}
//           style={{
//             margin: '24px 16px',
//             padding: 24,
//             background: colorBgContainer,
//             borderRadius: borderRadiusLG,
//           }}
//         >
//           <Outlet/>
//         </Content>
//       </Layout>
//     </Layout>
//   );

 
// }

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
  ExperimentOutlined,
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
    const path = location.pathname;

    // 文件资源已提到全局菜单（与知识库平级），这里不再重复放二级项。
    if (path.startsWith('/app/knowledge')) {
      return [
        {
          key: '/app/knowledge',
          icon: <DatabaseOutlined />,
          label: <Link to="/app/knowledge">知识库</Link>,
        },
      ];
    }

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
      // 文件资源与知识库平级：它是独立的一级页面，不是知识库的子页。
      // 早先藏在知识库区（仅 /app/knowledge* 才出现在侧边栏），等于其它页面找不到入口。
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
        key: '/app/eval',
        icon: <ExperimentOutlined />,
        label: <Link to="/app/eval">Agent 评测</Link>,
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

    // 文件资源是独立一级页：面包屑不能挂在「知识库」下面，那会让人以为它在库里
    if (pathname === '/app/files') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '文件资源' },
      ];
    }

    if (pathname.startsWith('/app/knowledge/')) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/knowledge">知识库</Link> },
      ];
    }

    if (pathname === '/app/workflow') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: '工作流' },
      ];
    }

    /*
     * 运行记录挂在全局布局里，面包屑给出「工作流画布」这一层：
     * workflowId 来自 URL 上下文，没有上下文时画布项不可点，避免猜路径。
     * 运行详情已并入画布，这里不再有 /workflow-runs/:runId 分支。
     */
    if (pathname === '/app/workflow-runs') {
      const workflowId = new URLSearchParams(location.search).get('workflowId');
      return [
        { title: <Link to="/app/workflow">工作流</Link> },
        workflowId
          ? { title: <Link to={`/app/workflow/${workflowId}`}>工作流画布</Link> }
          : { title: '工作流画布' },
        { title: '运行记录' },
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

    // Agent 评测：列表页两级，子页（数据集详情 / 新建实验 / 实验详情）三级。
    // 放在 /app/openapi 之前，与其它模块平级。
    if (pathname === '/app/eval') {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: 'Agent 评测' },
      ];
    }

    if (pathname.startsWith('/app/eval/datasets/')) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/eval">Agent 评测</Link> },
        { title: '评测集详情' },
      ];
    }

    if (pathname.startsWith('/app/eval/experiments/')) {
      return [
        { title: <Link to="/app">首页</Link> },
        { title: <Link to="/app/eval">Agent 评测</Link> },
        { title: pathname.endsWith('/new') ? '新建评测' : '实验详情' },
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

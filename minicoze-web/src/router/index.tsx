// minicoze-web/src/router/index.tsx
import { Suspense, lazy } from 'react';
import { createBrowserRouter, Navigate, Outlet } from 'react-router-dom';
import PageLoading from '../components/PageLoading';
import ErrorBoundary from '@/components/status/ErrorBoundary';
import { isAuthenticated, isLoginWithinWindow } from '../utils/token';

// 布局壳
const AppLayout = lazy(() => import('../layouts/AppLayout'));

// 登录 / 注册 / OAuth（基础 A）
const LoginPage = lazy(() => import('../pages/LoginPage'));
const RegisterPage = lazy(() => import('../pages/RegisterPage'));
const OAuthCallbackPage = lazy(() => import('../pages/OAuthCallbackPage'));

// /app 体系下的业务页面
const ChatPage = lazy(() => import('../pages/ChatPage'));
const HomePage = lazy(() => import('../pages/HomePage'));
const AgentPage = lazy(() => import('../pages/AgentPage'));
const AgentsPage = lazy(() => import('../pages/AgentsPage'));
const AgentEditPage = lazy(() => import('../pages/AgentEditPage'));
const ModelsPage = lazy(() => import('../pages/models/ModelsPage'));
const ModalConfigPage = lazy(() => import('../pages/ModalConfigPage'));
const KnowledgePage = lazy(() => import('../pages/KnowledgePage'));
const KnowledgeDetailPage = lazy(() => import('../pages/KnowledgeDetailPage'));
const ChunkManagePage = lazy(() => import('../pages/ChunkManagePage'));
const KnowledgeTestPage = lazy(() => import('../pages/KnowledgeTestPage'));
const FileListPage = lazy(() => import('../pages/FileListPage'));
const WorkflowPage = lazy(() => import('../pages/WorkflowPage'));
const PluginPage = lazy(() => import('../pages/Plugin'));
const PluginDetailPage = lazy(() => import('../pages/PluginDetailPage'));
const SdkPage = lazy(() => import('../pages/SdkPage'));
const SettingPage = lazy(() => import('../pages/SettingPage'));

// 个人中心（基础 A）
const ProfilePage = lazy(() => import('../pages/ProfilePage'));

// 欢迎页（独立全屏布局，不套 AppLayout）
const WelcomePage = lazy(() => import('../pages/AppWelcomePage'));

// 404
const NotFoundPage = lazy(() => import('../pages/NoFoundPage'));

/** 路由守卫：未登录时跳转到欢迎页 */
function ProtectedRoute() {
  return isAuthenticated() ? <Outlet /> : <Navigate to="/" replace />;
}

/** 反向守卫：5 分钟内已登录的用户访问登录/注册页时自动回首页；超窗则放行，允许重新登录 */
function GuestGuard() {
  return isAuthenticated() && isLoginWithinWindow() ? (
    <Navigate to="/app" replace />
  ) : (
    <Outlet />
  );
}

/** 懒加载页面包裹 Suspense */
function withSuspense(element: React.ReactNode) {
  return <Suspense fallback={<PageLoading />}>{element}</Suspense>;
}

// 核心 D：API Key 管理与开放平台联调工具
import ApiKeysPage from '@/pages/ApiKeysPage';
import ApiDocPage from '@/pages/ApiDocPage';
import ApiTryPage from '@/pages/ApiTryPage';

// 路由级错误兜底：任何页面渲染异常都落到统一错误页
const boundaryWrapper = (
  <ErrorBoundary>
    <div />
  </ErrorBoundary>
);

const router = createBrowserRouter([
  // 根路径 + 欢迎页：打开网站先落地到这里。
  // 用 index 路由而不是「再来一条 path: '/'」——两条同 path 的路由同时命中 /，
  // 只靠 score 排序 + 声明顺序解析，调整顺序或加子路由就会悄悄改掉落地页
  {
    path: '/',
    errorElement: boundaryWrapper,
    children: [
      { index: true, element: withSuspense(<WelcomePage />) },
      {
        // 无 path 的布局路由：只给子路由套访客守卫，本身不参与路径匹配
        element: withSuspense(<GuestGuard />),
        children: [
          { path: 'login', element: withSuspense(<LoginPage />) },
          { path: 'register', element: withSuspense(<RegisterPage />) }
        ]
      }
    ]
  },

  // 需要登录的业务区（/app 体系，统一套 AppLayout 布局壳）
  {
    path: '/app',
    element: withSuspense(<ProtectedRoute />),
    errorElement: boundaryWrapper,
    children: [
      {
        element: withSuspense(<AppLayout />),
        children: [
          { index: true, element: <Navigate to="/app/home" replace /> },
          { path: 'home', element: withSuspense(<HomePage />) },
          { path: 'chat', element: withSuspense(<ChatPage />) },
          { path: 'chat/:id', element: withSuspense(<ChatPage />) },
          { path: 'agent', element: withSuspense(<AgentPage />) },
          { path: 'agents', element: withSuspense(<AgentsPage />) },
          { path: 'agents/:agentId/edit', element: withSuspense(<AgentEditPage />) },
          { path: 'models', element: withSuspense(<ModelsPage />) },
          // 「模型配置」的兼容入口：与 /app/models 指向同一页面。
          // 侧栏菜单只保留「模型管理」，避免两个入口指同一页。
          { path: 'modal-config', element: withSuspense(<ModalConfigPage />) },
          { path: 'knowledge', element: withSuspense(<KnowledgePage />) },
          { path: 'knowledge/files', element: withSuspense(<FileListPage />) },
          // 静态段（files）需排在动态段（:id）之前由 React Router 自行按分值匹配，
          // 这里仍显式保持 files 在前，避免后续有人调整顺序时静默命中 :id
          { path: 'knowledge/test/:id', element: withSuspense(<KnowledgeTestPage />) },
          { path: 'knowledge/documents/:docId/chunks', element: withSuspense(<ChunkManagePage />) },
          { path: 'knowledge/:id', element: withSuspense(<KnowledgeDetailPage />) },
          { path: 'workflow', element: withSuspense(<WorkflowPage />) },
          { path: 'plugin', element: withSuspense(<PluginPage />) },
          { path: 'plugin/detail', element: withSuspense(<PluginDetailPage />) },
          { path: 'sdk', element: withSuspense(<SdkPage />) },
          { path: 'settings', element: withSuspense(<SettingPage />) },
          // 核心 D：API Key 管理、开放平台文档、联调试用页
          // ⚠️ 段名不能以 api 开头：vite 代理对 '/api' 是前缀匹配，会被转发到后端
          { path: 'keys', element: withSuspense(<ApiKeysPage />) },
          { path: 'docs', element: withSuspense(<ApiDocPage />) },
          { path: 'try', element: withSuspense(<ApiTryPage />) },
          { path: 'profile', element: withSuspense(<ProfilePage />) }
        ]
      }
    ]
  },
  // OAuth 回调
  {
    path: '/oauth',
    element: withSuspense(<GuestGuard />),
    errorElement: boundaryWrapper,
    children: [
      { path: 'callback', element: withSuspense(<OAuthCallbackPage />) }
    ]
  },
  // 404
  {
    path: '*',
    element: withSuspense(<NotFoundPage />)
  }
]);

export default router;

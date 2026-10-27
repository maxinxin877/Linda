// minicoze-web/src/router/index.tsx
import { Suspense, lazy } from 'react';
import { createBrowserRouter, Navigate, Outlet } from 'react-router-dom';
import PageLoading from '../components/PageLoading';
import { isAuthenticated } from '../utils/token';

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
const KnowledgePage = lazy(() => import('../pages/KnowledgePage'));
const FileListPage = lazy(() => import('../pages/FileListPage'));
const WorkflowPage = lazy(() => import('../pages/WorkflowPage'));
const PluginPage = lazy(() => import('../pages/Plugin'));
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

/** 反向守卫：已登录用户访问登录/注册页时自动回首页 */
function GuestGuard() {
  return isAuthenticated() ? <Navigate to="/app" replace /> : <Outlet />;
}

/** 懒加载页面包裹 Suspense */
function withSuspense(element: React.ReactNode) {
  return <Suspense fallback={<PageLoading />}>{element}</Suspense>;
}

const router = createBrowserRouter([
  // 根路径 + 欢迎页：打开网站先落地到这里
  { path: '/', element: withSuspense(<WelcomePage />) },

  // 登录 / 注册（访客守卫）
  {
    path: '/',
    element: withSuspense(<GuestGuard />),
    children: [
      { path: 'login', element: withSuspense(<LoginPage />) },
      { path: 'register', element: withSuspense(<RegisterPage />) }
    ]
  },

  // 需要登录的业务区（/app 体系，统一套 AppLayout 布局壳）
  {
    path: '/app',
    element: withSuspense(<ProtectedRoute />),
    children: [
      {
        element: withSuspense(<AppLayout />),
        children: [
          { index: true, element: <Navigate to="/app/home" replace /> },
          { path: 'home', element: withSuspense(<HomePage />) },
          { path: 'chat', element: withSuspense(<ChatPage />) },
          { path: 'agent', element: withSuspense(<AgentPage />) },
          { path: 'knowledge', element: withSuspense(<KnowledgePage />) },
          { path: 'knowledge/files', element: withSuspense(<FileListPage />) },
          { path: 'workflow', element: withSuspense(<WorkflowPage />) },
          { path: 'plugin', element: withSuspense(<PluginPage />) },
          { path: 'sdk', element: withSuspense(<SdkPage />) },
          { path: 'settings', element: withSuspense(<SettingPage />) },
          { path: 'profile', element: withSuspense(<ProfilePage />) }
        ]
      }
    ]
  },
  // OAuth 回调
  {
    path: '/oauth',
    element: withSuspense(<GuestGuard />),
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

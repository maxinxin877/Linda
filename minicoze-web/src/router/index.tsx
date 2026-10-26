// minicoze-web/src/router/index.tsx
import { Suspense, lazy } from 'react';
import { createBrowserRouter, Navigate, Outlet } from 'react-router-dom';
import PageLoading from '../components/PageLoading';
import { isAuthenticated } from '../utils/token';

const AppLayout = lazy(() => import('../layouts/AppLayout'));
const HomePage = lazy(() => import('../pages/HomePage'));
const ChatPage = lazy(() => import('../pages/ChatPage'));
const LoginPage = lazy(() => import('../pages/LoginPage'));
const RegisterPage = lazy(() => import('../pages/RegisterPage'));
const OAuthCallbackPage = lazy(() => import('../pages/OAuthCallbackPage'));
const PluginMarketPage = lazy(() => import('../pages/PluginMarketPage'));
const PluginDetailPage = lazy(() => import('../pages/PluginDetailPage'));
const ProfilePage = lazy(() => import('../pages/ProfilePage'));
const NotFoundPage = lazy(() => import('../pages/NotFoundPage'));

/** 路由守卫：未登录时跳转到登录页 */
function ProtectedRoute() {
  return isAuthenticated() ? <Outlet /> : <Navigate to="/login" replace />;
}

/** 反向守卫：已登录用户访问登录/注册页时自动回首页 */
function GuestGuard() {
  return isAuthenticated() ? <Navigate to="/" replace /> : <Outlet />;
}

/** 懒加载页面包裹 Suspense */
function withSuspense(element: React.ReactNode) {
  return <Suspense fallback={<PageLoading />}>{element}</Suspense>;
}

const router = createBrowserRouter([
  {
    path: '/',
    element: withSuspense(<ProtectedRoute />),
    children: [
      {
        element: withSuspense(<AppLayout />),
        children: [
          { index: true, element: withSuspense(<HomePage />) },
          { path: 'chat', element: withSuspense(<ChatPage />) },
          { path: 'plugins', element: withSuspense(<PluginMarketPage />) },
          { path: 'plugins/:id', element: withSuspense(<PluginDetailPage />) },
          { path: 'profile', element: withSuspense(<ProfilePage />) }
        ]
      }
    ]
  },
  {
    path: '/',
    element: withSuspense(<GuestGuard />),
    children: [
      { path: 'login', element: withSuspense(<LoginPage />) },
      { path: 'register', element: withSuspense(<RegisterPage />) }
    ]
  },
  {
    path: '/oauth',
    element: withSuspense(<GuestGuard />),
    children: [
      { path: 'callback', element: withSuspense(<OAuthCallbackPage />) }
    ]
  },
  {
    path: '*',
    element: withSuspense(<NotFoundPage />)
  }
]);

export default router;

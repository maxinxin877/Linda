
import { Suspense, lazy } from 'react';
import { createBrowserRouter, Navigate, Outlet } from 'react-router-dom';
import PageLoading from '../components/PageLoading';
import ErrorBoundary from '@/components/status/ErrorBoundary';
import { isAuthenticated, isLoginWithinWindow } from '../utils/token';

// 布局
const AppLayout = lazy(() => import('../layouts/AppLayout'));

// 登录、注册、OAuth
const LoginPage = lazy(() => import('../pages/LoginPage'));
const RegisterPage = lazy(() => import('../pages/RegisterPage'));
const OAuthCallbackPage = lazy(() => import('../pages/OAuthCallbackPage'));

// 对话页面：统一使用新对话页
const ConversationChatPage = lazy(() => import('../pages/ConversationChatPage'));

// 业务页面
const HomePage = lazy(() => import('../pages/HomePage'));
const AgentsPage = lazy(() => import('../pages/AgentsPage'));
const AgentEditPage = lazy(() => import('../pages/AgentEditPage'));
const ModelsPage = lazy(() => import('../pages/models/ModelsPage'));
const ModalConfigPage = lazy(() => import('../pages/ModalConfigPage'));
const KnowledgePage = lazy(() => import('../pages/KnowledgePage'));
const KnowledgeDetailPage = lazy(() => import('../pages/KnowledgeDetailPage'));
const ChunkManagePage = lazy(() => import('../pages/ChunkManagePage'));
const KnowledgeTestPage = lazy(() => import('../pages/KnowledgeTestPage'));
const KnowledgeEvalPage = lazy(() => import('../pages/KnowledgeEvalPage'));
const KnowledgeQaPage = lazy(() => import('../pages/KnowledgeQaPage'));
const FileListPage = lazy(() => import('../pages/FileListPage'));

// Workflow 页面
const WorkflowListPage = lazy(() => import('../pages/WorkflowListPage'));
const WorkflowEditorPage = lazy(() => import('../pages/WorkflowEditorPage'));
const WorkflowRunListPage = lazy(() => import('../pages/WorkflowRunListPage'));
const WorkflowRunDetailPage = lazy(() => import('../pages/WorkflowRunDetailPage'));

// 链路追踪：列表 + 详情（对话 / 插件 / 知识库 / 工作流）
const TraceListPage = lazy(() => import('../pages/TraceListPage'));
const TraceDetailPage = lazy(() => import('../pages/TraceDetailPage'));

const PluginPage = lazy(() => import('../pages/Plugin'));
const PluginDetailPage = lazy(() => import('../pages/PluginDetailPage'));
const PluginEvalPage = lazy(() => import('../pages/PluginEvalPage'));
const PluginEvalDetailPage = lazy(() => import('../pages/PluginEvalDetailPage'));
// Agent 评测（maxinxin 后端 16 接口）
const EvalManagePage = lazy(() => import('../pages/agentEval/EvalManagePage'));
const DatasetDetailPage = lazy(() => import('../pages/agentEval/DatasetDetailPage'));
const ExperimentCreatePage = lazy(() => import('../pages/agentEval/ExperimentCreatePage'));
const ExperimentDetailPage = lazy(() => import('../pages/agentEval/ExperimentDetailPage'));
const SdkPage = lazy(() => import('../pages/SdkPage'));
const SettingPage = lazy(() => import('../pages/SettingPage'));
const ProfilePage = lazy(() => import('../pages/ProfilePage'));
const WelcomePage = lazy(() => import('../pages/AppWelcomePage'));
const NotFoundPage = lazy(() => import('../pages/NoFoundPage'));

// API 管理与文档
import ApiPortalPage from '@/pages/ApiPortalPage';
import ApiKeysPage from '@/pages/ApiKeysPage';
import ApiDocPage from '@/pages/ApiDocPage';
import ApiTryPage from '@/pages/ApiTryPage';

// 路由守卫
function ProtectedRoute() {
  return isAuthenticated() ? <Outlet /> : <Navigate to="/" replace />;
}

function GuestGuard() {
  return isAuthenticated() && isLoginWithinWindow()
    ? <Navigate to="/app" replace />
    : <Outlet />;
}

// 懒加载包装
function withSuspense(element: React.ReactNode) {
  return <Suspense fallback={<PageLoading />}>{element}</Suspense>;
}

// 全局错误边界
const boundaryWrapper = (
  <ErrorBoundary>
    <div />
  </ErrorBoundary>
);

const router = createBrowserRouter([
  // 首页
  {
    path: '/',
    errorElement: boundaryWrapper,
    children: [
      { index: true, element: withSuspense(<WelcomePage />) },
      {
        element: withSuspense(<GuestGuard />),
        children: [
          { path: 'login', element: withSuspense(<LoginPage />) },
          { path: 'register', element: withSuspense(<RegisterPage />) },
        ],
      },
    ],
  },

  // 登录后业务区域
  {
    path: '/app',
    element: withSuspense(<ProtectedRoute />),
    errorElement: boundaryWrapper,
    children: [
      {
        path: 'workflow/:workflowId',
        element: withSuspense(<WorkflowEditorPage />),
      },
      {
        path: 'workflow-runs/:runId',
        element: withSuspense(<WorkflowRunDetailPage />),
      },
      {
        element: withSuspense(<AppLayout />),
        children: [
          // 默认进入新对话页
          { index: true, element: withSuspense(<ConversationChatPage />) },
          { path: 'conversation', element: withSuspense(<ConversationChatPage />) },
          { path: 'chat', element: withSuspense(<ConversationChatPage />) },
          { path: 'chat/:id', element: withSuspense(<ConversationChatPage />) },

          { path: 'home', element: withSuspense(<HomePage />) },
          { path: 'agent', element: <Navigate to="/app/agents" replace /> },
          { path: 'agents', element: withSuspense(<AgentsPage />) },
          { path: 'agents/:agentId/edit', element: withSuspense(<AgentEditPage />) },
          { path: 'models', element: withSuspense(<ModelsPage />) },
          { path: 'modal-config', element: withSuspense(<ModalConfigPage />) },

          { path: 'knowledge', element: withSuspense(<KnowledgePage />) },
          // 文件资源已拆成独立一级页面（与知识库平级）。保留旧地址重定向，
          // 避免收藏夹/文档里的老链接 404。注意历史版本这里曾写成 /app/flies（拼错）。
          { path: 'knowledge/files', element: <Navigate to="/app/files" replace /> },
          { path: 'files', element: withSuspense(<FileListPage />) },
          { path: 'knowledge/test/:id', element: withSuspense(<KnowledgeTestPage />) },
          { path: 'knowledge/:id/eval', element: withSuspense(<KnowledgeEvalPage />) },
          { path: 'knowledge/:id/faq', element: withSuspense(<KnowledgeQaPage />) },
          { path: 'knowledge/documents/:docId/chunks', element: withSuspense(<ChunkManagePage />) },
          { path: 'knowledge/:id', element: withSuspense(<KnowledgeDetailPage />) },

          // Workflow
          { path: 'workflow', element: withSuspense(<WorkflowListPage />) },
          {
            path: 'workflow-runs',
            element: withSuspense(<WorkflowRunListPage />),
          },

          { path: 'plugin', element: withSuspense(<PluginPage />) },
          { path: 'plugin/detail', element: withSuspense(<PluginDetailPage />) },
          // 评测集 id 走 query 而不是 :id：与上面 plugin/detail?id= 同一套写法，
          // 也不会插到 knowledge/:id 这类动态段前面去抢匹配
          { path: 'plugin/eval', element: withSuspense(<PluginEvalPage />) },
          { path: 'plugin/eval/detail', element: withSuspense(<PluginEvalDetailPage />) },

          // Agent 评测：experiments/new 必须排在 experiments/:experimentId 前面，
          // 否则 "new" 会被当成动态 id 匹配掉。列表页的 tab 走 query 参数。
          { path: 'eval', element: withSuspense(<EvalManagePage />) },
          { path: 'eval/datasets/:datasetId', element: withSuspense(<DatasetDetailPage />) },
          { path: 'eval/experiments/new', element: withSuspense(<ExperimentCreatePage />) },
          { path: 'eval/experiments/:experimentId', element: withSuspense(<ExperimentDetailPage />) },

          { path: 'sdk', element: withSuspense(<SdkPage />) },
          { path: 'traces', element: withSuspense(<TraceListPage />) },
          { path: 'traces/:traceId', element: withSuspense(<TraceDetailPage />) },
          { path: 'settings', element: withSuspense(<SettingPage />) },

          // API 管理
          { path: 'openapi', element: withSuspense(<ApiPortalPage />) },
          { path: 'keys', element: withSuspense(<ApiKeysPage />) },
          { path: 'docs', element: withSuspense(<ApiDocPage />) },
          { path: 'try', element: withSuspense(<ApiTryPage />) },
          { path: 'profile', element: withSuspense(<ProfilePage />) },
        ],
      },
    ],
  },

  // OAuth 回调
  {
    path: '/oauth',
    element: withSuspense(<GuestGuard />),
    errorElement: boundaryWrapper,
    children: [
      { path: 'callback', element: withSuspense(<OAuthCallbackPage />) },
    ],
  },

  // 404
  {
    path: '*',
    element: withSuspense(<NotFoundPage />),
  },
]);

export default router;

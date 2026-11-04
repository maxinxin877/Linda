// minicoze-web/src/router/index.tsx
import { createBrowserRouter } from 'react-router-dom';
import AppLayout from '../layouts/AppLayout';
import AppWelcomePage from '@/pages/AppWelcomePage';
import ChatPage from '@/pages/ChatPage';
import HomePage from '@/pages/HomePage';
import AgentsPage from '@/pages/AgentsPage';
import AgentEditPage from '@/pages/AgentEditPage';
import AgentPage from '@/pages/AgentPage';
import ModelsPage from '@/pages/models/ModelsPage';
import WorkflowPage from '@/pages/WorkflowPage';
import SdkPage from '@/pages/SdkPage';
import PluginPage from '@/pages/Plugin';
import SettingPage from '@/pages/SettingPage';
import KnowledgePage from '@/pages/KnowledgePage';
import FileListPage from '@/pages/FileListPage';
import NoFoundPage from '@/pages/NoFoundPage';
import ErrorBoundary from '@/components/status/ErrorBoundary';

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
  // 1.欢迎页
  {
    path: '/',
    element: <AppWelcomePage />,
    errorElement: boundaryWrapper
  },

  // 2.后台系统
  {
    path: 'app',
    element: <AppLayout />,
    errorElement: boundaryWrapper,
    children: [
      // 对话页，独立入口
      { index: true, element: <ChatPage /> },
      { path: 'agents', element: <AgentsPage /> },
      { path: 'agents/:agentId/edit', element: <AgentEditPage /> },
      { path: 'chat/:id', element: <ChatPage /> },

      // 其他模块
      { path: 'home', element: <HomePage /> },
      { path: 'agent', element: <AgentPage /> },
      { path: 'models', element: <ModelsPage /> },
      { path: 'workflow', element: <WorkflowPage /> },
      { path: 'plugin', element: <PluginPage /> },
      { path: 'sdk', element: <SdkPage /> },
      { path: 'settings', element: <SettingPage /> },

      // 核心 D：API Key 管理、开放平台文档、联调试用页
      // ⚠️ 路径不能以 /api 开头：vite 代理对 '/api' 是前缀匹配，会被转发到后端
      { path: 'keys', element: <ApiKeysPage /> },
      { path: 'docs', element: <ApiDocPage /> },
      { path: 'try', element: <ApiTryPage /> },

      // 知识库
      {
        path: 'knowledge',
        children: [
          { index: true, element: <KnowledgePage /> },
          { path: 'files', element: <FileListPage /> }
        ]
      },

      // 404兜底页 (有侧边栏)
      { path: '*', element: <NoFoundPage /> }
    ]
  },

  // 404兜底页（无侧边栏）
  { path: '*', element: <NoFoundPage /> }
]);

export default router;

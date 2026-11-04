// minicoze-web/src/router/index.tsx
import { createBrowserRouter } from 'react-router-dom';
import AppLayout from '../layouts/AppLayout';
import ApiDocPage from '../pages/ApiDocPage';
import ApiKeysPage from '../pages/ApiKeysPage';
import ApiTryPage from '../pages/ApiTryPage';
import ChatPage from '../pages/ChatPage';
import HomePage from '../pages/HomePage';

// ⚠️ 路由名不能以 /api 开头：vite 的 proxy 对 '/api' 是前缀匹配，
//    /api-keys 这类路径会被转发到后端，导致 404。
// / 首页、/chat 对话页、/keys Key 管理页、/docs 接口文档页
// /try API 试用页：联调工具，不挂顶栏导航，只能直接输入地址访问
const router = createBrowserRouter([
  {
    path: '/',
    element: <AppLayout />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'chat', element: <ChatPage /> },
      { path: 'keys', element: <ApiKeysPage /> },
      { path: 'try', element: <ApiTryPage /> },
      { path: 'docs', element: <ApiDocPage /> }
    ]
  }
]);

export default router;

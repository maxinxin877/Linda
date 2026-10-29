// minicoze-web/src/router/index.tsx
import { createBrowserRouter } from 'react-router-dom';
import AppLayout from '../layouts/AppLayout';
import ChatPage from '../pages/ChatPage';
import HomePage from '../pages/HomePage';
import AgentsPage from '../pages/AgentsPage';
import AgentEditPage from '../pages/AgentEditPage';

// 路由占位：/ 首页、/chat 对话页
const router = createBrowserRouter([
  {
    path: '/',
    element: <AppLayout />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'agents', element: <AgentsPage /> },
      { path: 'agents/:agentId/edit', element: <AgentEditPage /> },
      { path: 'chat', element: <ChatPage /> }
    ]
  }
]);

export default router;

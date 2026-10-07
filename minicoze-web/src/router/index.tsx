// minicoze-web/src/router/index.tsx
import { createBrowserRouter } from 'react-router-dom';
import AppLayout from '../layouts/AppLayout';
import ChatPage from '../pages/ChatPage';
import HomePage from '../pages/HomePage';

// 路由占位：/ 首页、/chat 对话页
const router = createBrowserRouter([
  {
    path: '/',
    element: <AppLayout />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'chat', element: <ChatPage /> }
    ]
  }
]);

export default router;

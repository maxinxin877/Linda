// minicoze-web/src/router/index.tsx
import { createBrowserRouter } from 'react-router-dom';
import AppLayout from '../layouts/AppLayout';
import ChatPage from '../pages/ChatPage';
import HomePage from '../pages/HomePage';
<<<<<<< HEAD
import AppWelcomePage from '@/pages/AppWelcomePage';
import AgentPage from '@/pages/AgentPage';
import WorkflowPage from '@/pages/WorkflowPage';
import SdkPage from '@/pages/SdkPage';
import PluginPage from '@/pages/Plugin';
import SettingPage from '@/pages/SettingPage';
import FileListPage from '@/pages/FileListPage';
import NoFoundPage from '@/pages/NoFoundPage';
import KnowledgePage from '@/pages/KnowledgePage';
import ErrorBoundary from '@/components/status/ErrorBoundary';


const boundaryWrapper = (
  <ErrorBoundary>
    <div/>
  </ErrorBoundary>
)
=======
import AgentsPage from '../pages/AgentsPage';
import AgentEditPage from '../pages/AgentEditPage';
>>>>>>> origin/feature/v0.1/g-jiayuan

// 路由占位：/ 首页、/chat 对话页
const router = createBrowserRouter([
  // 1.欢迎页
  {
    path:'/',
    element:<AppWelcomePage />,
    errorElement:boundaryWrapper
  },

  // 2.后台系统
  {
    path: 'app',                
    element: <AppLayout />,
    errorElement:boundaryWrapper,
    children: [
<<<<<<< HEAD
      // 对话页，独立入口
      { index: true, element: <ChatPage /> },         
      { path: 'chat/:id', element: <ChatPage /> },   
      
      // 其他模块
      { path:'home', element:<HomePage/> },
      { path:'agent', element:<AgentPage/> },
      { path:'workflow', element:<WorkflowPage/> },
      { path:'plugin', element:<PluginPage/> },
      { path:'sdk', element:<SdkPage/> },
      { path:'settings', element:<SettingPage/> },

      // 知识库
      {
        path:'knowledge',
        children:[
          {index:true,element:<KnowledgePage/>},
          {path:'files',element:<FileListPage/>}
        ]
      },

      // 404兜底页 (有侧边栏)
      { path:'*', element:<NoFoundPage/>}
=======
      { index: true, element: <HomePage /> },
      { path: 'agents', element: <AgentsPage /> },
      { path: 'agents/:agentId/edit', element: <AgentEditPage /> },
      { path: 'chat', element: <ChatPage /> }
>>>>>>> origin/feature/v0.1/g-jiayuan
    ]
  },

  // 404兜底页（无侧边栏）
  { path:'*',element:<NoFoundPage/> },

]);

export default router;

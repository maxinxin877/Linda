// minicoze-web/src/router/index.tsx
import { createBrowserRouter } from 'react-router-dom';
import AppLayout from '../layouts/AppLayout';
import ChatPage from '../pages/ChatPage';
import HomePage from '../pages/HomePage';
import AppWelcomePage from '@/pages/AppWelcomePage';
import AgentPage from '@/pages/AgentPage';
import WorkflowPage from '@/pages/WorkflowPage';
import SdkPage from '@/pages/SdkPage';
import PluginPage from '@/pages/PluginManagePage';
import SettingPage from '@/pages/SettingPage';
import FileListPage from '@/pages/FileListPage';
import NoFoundPage from '@/pages/NoFoundPage';
import KnowledgePage from '@/pages/KnowledgePage';
import ErrorBoundary from '@/components/status/ErrorBoundary';
import ModalConfigPage from '@/pages/ModalConfigPage';
import KnowledgeDetailPage from '@/pages/KnowledgeDetailPage';
import ChunkManagePage from '@/pages/ChunkManagePage';
import KnowledgeTestPage from '@/pages/KnowledgeTestPage';
import UsagePage from '@/pages/UsagePage';
import HelpPage from '@/pages/HelpPage';


const boundaryWrapper = (
  <ErrorBoundary>
    <div/>
  </ErrorBoundary>
)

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
      { path:'modal-config', element:<ModalConfigPage/> },
      { path:'usage', element:<UsagePage/> },
      { path: 'help', element: <HelpPage /> },

      // 知识库
      {
        path:'knowledge',
        children:[
          {index:true,element:<KnowledgePage/>},
          {path:'files',element:<FileListPage/>},
          {path:':id',element:<KnowledgeDetailPage/>},
          {path: 'documents/:docId/chunks', element: <ChunkManagePage /> },
          {path: 'test/:id', element: <KnowledgeTestPage /> } 
        ]
      },

      // 404兜底页 (有侧边栏)
      { path:'*', element:<NoFoundPage/>}
    ]
  },

  // 404兜底页（无侧边栏）
  { path:'*',element:<NoFoundPage/> },

]);

export default router;

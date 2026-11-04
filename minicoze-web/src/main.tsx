// minicoze-web/src/main.tsx
import React from 'react';
import ReactDOM from 'react-dom/client';
import { App as AntdApp, ConfigProvider } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { RouterProvider } from 'react-router-dom';
import router from './router';
import './index.css';

// AntD message 静态方法在 React 18 下告警：用 <App> 包裹根组件提供上下文实例
ReactDOM.createRoot(document.getElementById('root') as HTMLElement).render(
  <React.StrictMode>
    <ConfigProvider
      locale={zhCN}
      // 《MiniCoze UI 设计规范》§6：主题统一在这里配置，业务代码只取 token、不写死颜色
      theme={{
        token: {
          colorPrimary: '#ed9ac6',
          borderRadius: 8
        },
        components: {
          Layout: {
            siderBg: '#F7F8FA',
            headerBg: '#FFFFFF',
            bodyBg: '#FFFFFF'
          },
          Menu: {
            itemSelectedBg: '#ed9ac6',
            itemSelectedColor: '#FFFFFF',
            itemBorderRadius: 8,
            itemHoverBg: '#fce8f0'
          },
          Button: {
            primaryShadow: '0 4px 14px rgba(237, 154, 198, 0.3)'
          }
        }
      }}
    >
      <AntdApp>
        <RouterProvider router={router} />
      </AntdApp>
    </ConfigProvider>
  </React.StrictMode>
);

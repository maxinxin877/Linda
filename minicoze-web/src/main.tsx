// minicoze-web/src/main.tsx

import React from 'react';
import ReactDOM from 'react-dom/client';
import { App as AntdApp, ConfigProvider } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { RouterProvider } from 'react-router-dom';
import router from './router';
import './index.css';

ReactDOM.createRoot(document.getElementById('root') as HTMLElement).render(
  <React.StrictMode>
    <ConfigProvider 
      locale={zhCN}
      theme={{
        token: {
          // 全局主色（决定按钮、链接、选中态、开关等颜色）
          colorPrimary: '#ed9ac6', 
          // 全局圆角
          borderRadius: 8,
        },
        components: {
          // 布局组件定制
          Layout: {
            siderBg: '#F7F8FA',   // 侧边栏背景：极浅冷灰
            headerBg: '#FFFFFF',  // 顶栏背景：纯白
            bodyBg: '#FFFFFF',    // 内容区背景：纯白
          },
          // 菜单组件定制
          Menu: {
            itemSelectedBg: '#ed9ac6',    // 菜单选中时的背景色（粉色）
            itemSelectedColor: '#FFFFFF', // 菜单选中时的文字颜色（白色）
            itemBorderRadius: 8,          // 菜单项圆角
            itemHoverBg: '#fce8f0',       // 菜单悬浮时的背景色（极浅粉）
          },
          // 按钮组件定制
          Button: {
            primaryShadow: '0 4px 14px rgba(237, 154, 198, 0.3)', // 主按钮的粉色发光阴影
          },
        },
      }}
    >
      <AntdApp>
          <RouterProvider router={router} />
      </AntdApp>
    </ConfigProvider>
  </React.StrictMode>
);

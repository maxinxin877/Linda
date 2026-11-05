// minicoze-web/src/main.tsx
import React, { useEffect } from 'react';
import ReactDOM from 'react-dom/client';
import { App as AntdApp, ConfigProvider } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { RouterProvider } from 'react-router-dom';
import router from './router';
import { setMessageApi } from './utils/message';
import './index.css';

/** 尽早把 AntD <App> 提供的 message 实例注入全局工具函数，
 * 让登录/注册/OAuth 回调等不在 <AppLayout> 内的页面也能显示错误提示 */
function MessageApiInit() {
  const { message } = AntdApp.useApp();
  useEffect(() => {
    setMessageApi(message);
  }, [message]);
  return null;
}

/**
 * 全队统一主题配置，严格对齐《MiniCoze UI 设计规范 v1.0》。
 * 业务代码禁止写死颜色/圆角/字号，优先通过 theme token 或 AntD 组件默认样式消费。
 */
const theme = {
  token: {
    // 品牌色：樱花粉
    colorPrimary: '#ed9ac6',
    // 语义色
    colorSuccess: '#52C41A',
    colorWarning: '#FAAD14',
    colorError: '#FF4D4F',
    colorInfo: '#ed9ac6',
    // 全局圆角基准（按钮/输入框/弹窗等），卡片圆角在组件 token 中单独覆盖
    borderRadius: 8,
    // 中性文本色：与规范 2.4 对齐
    colorText: 'rgba(0, 0, 0, 0.88)',
    colorTextSecondary: 'rgba(0, 0, 0, 0.65)',
    colorTextTertiary: 'rgba(0, 0, 0, 0.45)',
    colorTextDisabled: 'rgba(0, 0, 0, 0.25)',
    colorLink: '#ed9ac6',
    // 背景色
    colorBgContainer: '#FFFFFF',
    colorBgLayout: '#F7F8FA'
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
    },
    Card: {
      borderRadius: 12,
      borderRadiusLG: 12
    }
  }
};

ReactDOM.createRoot(document.getElementById('root') as HTMLElement).render(
  <React.StrictMode>
    <ConfigProvider locale={zhCN} theme={theme}>
      <AntdApp>
        <MessageApiInit />
        <RouterProvider router={router} />
      </AntdApp>
    </ConfigProvider>
  </React.StrictMode>
);

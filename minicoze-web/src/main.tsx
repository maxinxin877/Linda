
import React, { useEffect } from 'react';
import ReactDOM from 'react-dom/client';
import { App as AntdApp, ConfigProvider } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { RouterProvider } from 'react-router-dom';
import router from './router';
import { setMessageApi } from './utils/message';
import './index.css';

/** 将 AntD App 提供的 message 实例注入全局工具函数 */
function MessageApiInit() {
  const { message } = AntdApp.useApp();

  useEffect(() => {
    setMessageApi(message);
  }, [message]);

  return null;
}

/** 全局主题配置 */
const theme = {
  token: {
    colorPrimary: '#ed9ac6',
    colorSuccess: '#52C41A',
    colorWarning: '#FAAD14',
    colorError: '#FF4D4F',
    colorInfo: '#ed9ac6',
    borderRadius: 8,
    colorText: 'rgba(0, 0, 0, 0.88)',
    colorTextSecondary: 'rgba(0, 0, 0, 0.65)',
    colorTextTertiary: 'rgba(0, 0, 0, 0.45)',
    colorTextDisabled: 'rgba(0, 0, 0, 0.25)',
    colorLink: '#ed9ac6',
    colorBgContainer: '#FFFFFF',
    colorBgLayout: '#F7F8FA',
  },
  components: {
    Layout: {
      siderBg: '#F7F8FA',
      headerBg: '#FFFFFF',
      bodyBg: '#FFFFFF',
    },
    Menu: {
      itemSelectedBg: '#ed9ac6',
      itemSelectedColor: '#FFFFFF',
      itemBorderRadius: 8,
      itemHoverBg: '#fce8f0',
    },
    Button: {
      primaryShadow: '0 4px 14px rgba(237, 154, 198, 0.3)',
    },
    Card: {
      borderRadius: 12,
      borderRadiusLG: 12,
    },
  },
};

ReactDOM.createRoot(document.getElementById('root') as HTMLElement).render(
  <React.StrictMode>
    <ConfigProvider locale={zhCN} theme={theme}>
      <AntdApp>
        <MessageApiInit />
        <RouterProvider router={router} />
      </AntdApp>
    </ConfigProvider>
  </React.StrictMode>,
);

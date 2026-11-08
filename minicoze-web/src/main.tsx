
import React, { useEffect } from 'react';
import ReactDOM from 'react-dom/client';
import { App as AntdApp, ConfigProvider } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { RouterProvider } from 'react-router-dom';
import router from './router';
import { setMessageApi } from './utils/message';
import { ThemeModeProvider, buildAntdTheme, useThemeMode } from './utils/themeProvider';
import './styles/theme.css';
import './index.css';

/** 将 AntD App 提供的 message 实例注入全局工具函数 */
function MessageApiInit() {
  const { message } = AntdApp.useApp();

  useEffect(() => {
    setMessageApi(message);
  }, [message]);

  return null;
}

/**
 * 主题装配。
 *
 * 拆出来是因为 useThemeMode 必须在 ThemeModeProvider 内部调用，
 * 而 ConfigProvider 需要拿到生效外观才能算 token。
 */
function ThemedApp() {
  const { resolved } = useThemeMode();

  return (
    <ConfigProvider locale={zhCN} theme={buildAntdTheme(resolved)}>
      <AntdApp>
        <MessageApiInit />
        <RouterProvider router={router} />
      </AntdApp>
    </ConfigProvider>
  );
}

ReactDOM.createRoot(document.getElementById('root') as HTMLElement).render(
  <React.StrictMode>
    <ThemeModeProvider>
      <ThemedApp />
    </ThemeModeProvider>
  </React.StrictMode>,
);

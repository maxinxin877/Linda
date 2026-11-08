import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Avatar, Button, Segmented, Switch, Tag } from 'antd';
import {
  ApiOutlined,
  BookOutlined,
  CheckCircleFilled,
  CloseCircleFilled,
  CodeOutlined,
  DesktopOutlined,
  MoonOutlined,
  SunOutlined,
  UserOutlined
} from '@ant-design/icons';
import { useAuthStore } from '../store';
import { useThemeMode } from '../utils/themeProvider';
import {
  readChatFontSize,
  readReasoningExpanded,
  writeChatFontSize,
  writeReasoningExpanded,
  type ChatFontSize,
  type ThemeMode
} from '../utils/theme';
import '../styles/SettingsPage.css';

/** 构建时间：Vite 在构建时注入，开发态没有就是 undefined */
const BUILD_TIME = typeof __BUILD_TIME__ === 'string' ? __BUILD_TIME__ : '开发模式';

type HealthState = 'checking' | 'up' | 'down';

/**
 * 设置页。
 *
 * 只放「影响整个产品行为」的偏好和只读的账号/版本信息。
 * 改昵称头像、改密码这些账号操作留在个人中心，
 * 这里只给一个跳转——同一个动作不该有两个入口。
 */
export default function SettingPage() {
  const navigate = useNavigate();
  const { user } = useAuthStore();
  const { mode, resolved, setMode } = useThemeMode();

  const [fontSize, setFontSize] = useState<ChatFontSize>(() => readChatFontSize());
  const [reasoningExpanded, setReasoningExpanded] = useState<boolean>(() => readReasoningExpanded());

  // 后端连通性：调 /api/health，失败也要如实显示，不假装正常
  const [health, setHealth] = useState<HealthState>('checking');
  const [healthCheckedAt, setHealthCheckedAt] = useState<string | null>(null);

  const checkHealth = useCallback(async () => {
    setHealth('checking');
    try {
      const response = await fetch('/api/health', { credentials: 'include' });
      const body = await response.json();
      setHealth(response.ok && body?.data?.status === 'up' ? 'up' : 'down');
    } catch {
      setHealth('down');
    } finally {
      setHealthCheckedAt(new Date().toLocaleTimeString('zh-CN', { hour12: false }));
    }
  }, []);

  useEffect(() => {
    void checkHealth();
  }, [checkHealth]);

  const onFontSizeChange = (value: ChatFontSize) => {
    setFontSize(value);
    writeChatFontSize(value);
    // 字号通过 html 属性切变量，对话页无需重挂载即可跟随
    document.documentElement.setAttribute('data-chat-font', value);
  };

  // 首屏把已保存的字号同步到 DOM，避免进对话页才生效
  useEffect(() => {
    document.documentElement.setAttribute('data-chat-font', fontSize);
  }, [fontSize]);

  const onReasoningChange = (checked: boolean) => {
    setReasoningExpanded(checked);
    writeReasoningExpanded(checked);
  };

  return (
    <div className="settings-page">
      <header className="settings-head">
        <h1 className="settings-title">设置</h1>
        <p className="settings-subtitle">这些偏好保存在本机，换台设备需要重新设置。</p>
      </header>

      <section className="settings-panel" aria-labelledby="settings-appearance">
        <h2 className="settings-panel__title" id="settings-appearance">外观</h2>

        <div className="settings-row">
          <div className="settings-row__text">
            <span className="settings-row__label">主题</span>
            <span className="settings-row__hint">
              {mode === 'system'
                ? `跟随系统，当前为${resolved === 'dark' ? '夜晚' : '白天'}`
                : '已固定为当前选择，不再跟随系统'}
            </span>
          </div>
          <Segmented<ThemeMode>
            className="settings-theme-switch"
            value={mode}
            onChange={setMode}
            options={[
              { value: 'light', label: '白天', icon: <SunOutlined /> },
              { value: 'dark', label: '夜晚', icon: <MoonOutlined /> },
              { value: 'system', label: '跟随系统', icon: <DesktopOutlined /> }
            ]}
          />
        </div>
      </section>

      <section className="settings-panel" aria-labelledby="settings-chat">
        <h2 className="settings-panel__title" id="settings-chat">对话</h2>

        <div className="settings-row">
          <div className="settings-row__text">
            <span className="settings-row__label">正文字号</span>
            <span className="settings-row__hint">只影响对话页的回答与消息文字</span>
          </div>
          <Segmented<ChatFontSize>
            value={fontSize}
            onChange={onFontSizeChange}
            options={[
              { value: 'compact', label: '紧凑' },
              { value: 'comfortable', label: '舒适' }
            ]}
          />
        </div>

        <div className="settings-row">
          <div className="settings-row__text">
            <span className="settings-row__label">默认展开思考过程</span>
            <span className="settings-row__hint">调试 Agent 时能直接看到推理链路，不必每次点开</span>
          </div>
          <Switch checked={reasoningExpanded} onChange={onReasoningChange} />
        </div>
      </section>

      <section className="settings-panel" aria-labelledby="settings-account">
        <h2 className="settings-panel__title" id="settings-account">账号</h2>

        <div className="settings-row settings-row--account">
          <div className="settings-account">
            <Avatar size={44} src={user?.avatar} icon={<UserOutlined />} />
            <div className="settings-account__text">
              <span className="settings-row__label">{user?.nickname || user?.username || '未登录'}</span>
              <span className="settings-row__hint">{user?.email || '—'}</span>
            </div>
          </div>
          <Button onClick={() => navigate('/app/profile')}>个人中心</Button>
        </div>
      </section>

      <section className="settings-panel" aria-labelledby="settings-about">
        <h2 className="settings-panel__title" id="settings-about">关于</h2>

        <div className="settings-row">
          <div className="settings-row__text">
            <span className="settings-row__label">后端服务</span>
            <span className="settings-row__hint">
              {healthCheckedAt ? `上次检查 ${healthCheckedAt}` : '正在检查…'}
            </span>
          </div>
          <div className="settings-health">
            {health === 'checking' && <Tag>检查中</Tag>}
            {health === 'up' && (
              <Tag icon={<CheckCircleFilled />} color="success">连接正常</Tag>
            )}
            {health === 'down' && (
              <Tag icon={<CloseCircleFilled />} color="error">连接失败</Tag>
            )}
            <Button size="small" onClick={() => void checkHealth()}>重新检查</Button>
          </div>
        </div>

        <div className="settings-row">
          <div className="settings-row__text">
            <span className="settings-row__label">前端构建时间</span>
            <span className="settings-row__hint">用于确认当前打开的是不是最新一版</span>
          </div>
          <span className="settings-value">{BUILD_TIME}</span>
        </div>
      </section>

      <section className="settings-panel settings-panel--quiet" aria-labelledby="settings-links">
        <h2 className="settings-panel__title" id="settings-links">更多</h2>
        <div className="settings-links">
          <button type="button" className="settings-link" onClick={() => navigate('/app/docs')}>
            <ApiOutlined />
            <span>API 文档</span>
          </button>
          <button type="button" className="settings-link" onClick={() => navigate('/app/sdk')}>
            <CodeOutlined />
            <span>SDK</span>
          </button>
          <button type="button" className="settings-link" onClick={() => navigate('/app/traces')}>
            <BookOutlined />
            <span>链路追踪</span>
          </button>
        </div>
      </section>
    </div>
  );
}

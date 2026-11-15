import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Avatar, Button, Segmented, Switch, Tag, message } from 'antd';
import {
  ApiOutlined,
  BookOutlined,
  CheckCircleFilled,
  CloseCircleFilled,
  CodeOutlined,
  DesktopOutlined,
  MoonOutlined,
  SunOutlined,
  UserOutlined,
  ReloadOutlined,
  ClockCircleOutlined,
} from '@ant-design/icons';

import { useAuthStore } from '../store';
import { useThemeMode } from '../utils/themeProvider';
import {
  readChatFontSize,
  readReasoningExpanded,
  writeChatFontSize,
  writeReasoningExpanded,
  type ChatFontSize,
  type ThemeMode,
} from '../utils/theme';

import '../styles/SettingsPage.css';

/** Vite 构建时注入；开发环境通常显示「开发模式」 */
const BUILD_TIME =
  typeof __BUILD_TIME__ === 'string' ? __BUILD_TIME__ : '开发模式';

type HealthState = 'checking' | 'up' | 'down' | 'timeout';

const HEALTH_TIMEOUT = 5000;

export default function SettingPage() {
  const navigate = useNavigate();
  const { user } = useAuthStore();
  const { mode, resolved, setMode } = useThemeMode();

  const [fontSize, setFontSize] = useState<ChatFontSize>(
    () => readChatFontSize(),
  );

  const [reasoningExpanded, setReasoningExpanded] = useState<boolean>(
    () => readReasoningExpanded(),
  );

  const [health, setHealth] = useState<HealthState>('checking');
  const [healthCheckedAt, setHealthCheckedAt] = useState<string | null>(null);

  // 使用 ref 防止短时间内重复触发健康检查
  const healthRequestRef = useRef(false);

  /**
   * 检查后端健康状态
   * 5 秒内没有响应则判定为超时
   */
  const checkHealth = useCallback(async () => {
    if (healthRequestRef.current) return;

    healthRequestRef.current = true;
    setHealth('checking');

    const controller = new AbortController();
    let isTimeout = false;

    const timeoutId = window.setTimeout(() => {
      isTimeout = true;
      controller.abort();
    }, HEALTH_TIMEOUT);

    try {
      const response = await fetch('/api/health', {
        method: 'GET',
        credentials: 'include',
        signal: controller.signal,
        headers: {
          Accept: 'application/json',
        },
      });

      if (!response.ok) {
        setHealth('down');
        return;
      }

      const body = await response.json();

      setHealth(body?.data?.status === 'up' ? 'up' : 'down');
    } catch {
      setHealth(isTimeout ? 'timeout' : 'down');
    } finally {
      window.clearTimeout(timeoutId);
      healthRequestRef.current = false;

      setHealthCheckedAt(
        new Date().toLocaleTimeString('zh-CN', {
          hour12: false,
        }),
      );
    }
  }, []);

  // 页面首次进入时自动检查
  useEffect(() => {
    void checkHealth();
  }, [checkHealth]);

  // 同步字号到 DOM，让对话页无需重新挂载即可响应
  useEffect(() => {
    document.documentElement.setAttribute('data-chat-font', fontSize);
  }, [fontSize]);

  // 主题切换
  const onThemeChange = (value: ThemeMode) => {
    setMode(value);
    message.success('主题偏好已更新');
  };

  // 对话字号切换
  const onFontSizeChange = (value: ChatFontSize) => {
    setFontSize(value);
    writeChatFontSize(value);
    document.documentElement.setAttribute('data-chat-font', value);
    message.success('对话字号已更新');
  };

  // 思考过程默认展开
  const onReasoningChange = (checked: boolean) => {
    setReasoningExpanded(checked);
    writeReasoningExpanded(checked);
    message.success(checked ? '已开启默认展开思考过程' : '已关闭默认展开思考过程');
  };

  const healthConfig = {
    checking: {
      label: '正在检查',
      color: 'processing' as const,
      icon: <ClockCircleOutlined />,
      description: '正在请求后端健康检查接口',
    },
    up: {
      label: '连接正常',
      color: 'success' as const,
      icon: <CheckCircleFilled />,
      description: '后端服务当前可以正常响应',
    },
    down: {
      label: '连接失败',
      color: 'error' as const,
      icon: <CloseCircleFilled />,
      description: '无法正常获取后端健康状态',
    },
    timeout: {
      label: '请求超时',
      color: 'warning' as const,
      icon: <ClockCircleOutlined />,
      description: `后端在 ${HEALTH_TIMEOUT / 1000} 秒内没有响应`,
    },
  }[health];

  const displayName = user?.nickname || user?.username || '未登录';

  return (
    <div className="settings-page settings-page--enterprise">
      {/* 页面标题 */}
      <header className="settings-head">
        <div>
          <div className="settings-eyebrow">PREFERENCES</div>
          <h1 className="settings-title">设置</h1>
          <p className="settings-subtitle">
            管理产品外观、对话体验和个人偏好
          </p>
        </div>
      </header>

      <div className="settings-content">
        {/* 外观设置 */}
        <section
          className="settings-panel"
          aria-labelledby="settings-appearance"
        >
          <div className="settings-panel__heading">
            <div>
              <h2 className="settings-panel__title" id="settings-appearance">
                外观
              </h2>
              <p className="settings-panel__description">
                自定义产品界面的显示方式
              </p>
            </div>
          </div>

          <div className="settings-row">
            <div className="settings-row__text">
              <span className="settings-row__label">主题模式</span>
              <span className="settings-row__hint">
                {mode === 'system'
                  ? `跟随系统设置，当前显示${resolved === 'dark' ? '深色' : '浅色'}主题`
                  : mode === 'dark'
                    ? '当前固定使用深色主题'
                    : '当前固定使用浅色主题'}
              </span>
            </div>

            <Segmented<ThemeMode>
              className="settings-theme-switch"
              value={mode}
              onChange={onThemeChange}
              options={[
                {
                  value: 'light',
                  label: (
                    <span className="settings-segment-label">
                      <SunOutlined />
                      白天
                    </span>
                  ),
                },
                {
                  value: 'dark',
                  label: (
                    <span className="settings-segment-label">
                      <MoonOutlined />
                      夜晚
                    </span>
                  ),
                },
                {
                  value: 'system',
                  label: (
                    <span className="settings-segment-label">
                      <DesktopOutlined />
                      跟随系统
                    </span>
                  ),
                },
              ]}
            />
          </div>
        </section>

        {/* 对话设置 */}
        <section className="settings-panel" aria-labelledby="settings-chat">
          <div className="settings-panel__heading">
            <div>
              <h2 className="settings-panel__title" id="settings-chat">
                对话体验
              </h2>
              <p className="settings-panel__description">
                调整 AI 对话内容的阅读和展示方式
              </p>
            </div>
          </div>

          <div className="settings-row">
            <div className="settings-row__text">
              <span className="settings-row__label">回答正文字号</span>
              <span className="settings-row__hint">
                仅影响对话页面中的回答与消息正文
              </span>
            </div>

            <Segmented<ChatFontSize>
              value={fontSize}
              onChange={onFontSizeChange}
              options={[
                { value: 'compact', label: '紧凑' },
                { value: 'comfortable', label: '舒适' },
              ]}
            />
          </div>

          <div className="settings-row">
            <div className="settings-row__text">
              <span className="settings-row__label">
                默认展开思考过程
              </span>
              <span className="settings-row__hint">
                开启后，进入对话时默认展开 Agent 的思考过程展示
              </span>
            </div>

            <Switch
              checked={reasoningExpanded}
              onChange={onReasoningChange}
              checkedChildren="开启"
              unCheckedChildren="关闭"
            />
          </div>
        </section>

        {/* 账号信息 */}
        <section className="settings-panel" aria-labelledby="settings-account">
          <div className="settings-panel__heading">
            <div>
              <h2 className="settings-panel__title" id="settings-account">
                账号信息
              </h2>
              <p className="settings-panel__description">
                当前登录账号的基本信息
              </p>
            </div>
          </div>

          <div className="settings-row settings-row--account">
            <div className="settings-account">
              <Avatar
                size={48}
                src={user?.avatar}
                icon={<UserOutlined />}
              />

              <div className="settings-account__text">
                <span className="settings-account__name">
                  {displayName}
                </span>

                {user?.username &&
                  user.username !== user.email &&
                  !user.username.includes('@') && (
                    <span className="settings-row__hint">
                      用户名：{user.username}
                    </span>
                )}

                <span className="settings-row__hint">
                  邮箱：{user?.email || (
                    user?.username?.includes('@') ? user.username : '尚未绑定邮箱'
                  )}
                </span>
              </div>
            </div>

            <Button onClick={() => navigate('/app/profile')}>
              个人中心
            </Button>
          </div>
        </section>

        {/* 系统状态与版本 */}
        <section className="settings-panel" aria-labelledby="settings-about">
          <div className="settings-panel__heading">
            <div>
              <h2 className="settings-panel__title" id="settings-about">
                系统信息
              </h2>
              <p className="settings-panel__description">
                查看服务运行状态和当前前端构建信息
              </p>
            </div>
          </div>

          <div className="settings-row">
            <div className="settings-row__text">
              <span className="settings-row__label">后端服务状态</span>
              <span className="settings-row__hint">
                {healthConfig.description}
                {healthCheckedAt && ` · 最近检查 ${healthCheckedAt}`}
              </span>
            </div>

            <div className="settings-health">
              <Tag
                icon={healthConfig.icon}
                color={healthConfig.color}
              >
                {healthConfig.label}
              </Tag>

              <Button
                size="small"
                icon={<ReloadOutlined />}
                loading={health === 'checking'}
                disabled={health === 'checking'}
                onClick={() => void checkHealth()}
              >
                重新检查
              </Button>
            </div>
          </div>

          <div className="settings-row">
            <div className="settings-row__text">
              <span className="settings-row__label">前端构建时间</span>
              <span className="settings-row__hint">
                用于确认当前运行的前端版本
              </span>
            </div>

            <span className="settings-value">{BUILD_TIME}</span>
          </div>
        </section>

        {/* 更多入口 */}
        <section
          className="settings-panel settings-panel--quiet"
          aria-labelledby="settings-links"
        >
          <div className="settings-panel__heading">
            <div>
              <h2 className="settings-panel__title" id="settings-links">
                开发者资源
              </h2>
              <p className="settings-panel__description">
                查看接口文档、开发工具和运行链路
              </p>
            </div>
          </div>

          <div className="settings-links">
            <button
              type="button"
              className="settings-link"
              onClick={() => navigate('/app/docs')}
            >
              <ApiOutlined />
              <span>API 文档</span>
            </button>

            <button
              type="button"
              className="settings-link"
              onClick={() => navigate('/app/sdk')}
            >
              <CodeOutlined />
              <span>SDK</span>
            </button>

            <button
              type="button"
              className="settings-link"
              onClick={() => navigate('/app/traces')}
            >
              <BookOutlined />
              <span>链路追踪</span>
            </button>
          </div>
        </section>

        <footer className="settings-footer">
          <span>设置修改后会即时生效</span>
          <span>部分偏好仅保存在当前浏览器</span>
        </footer>
      </div>
    </div>
  );
}

// minicoze-web/src/components/OAuthLoginButtons.tsx
import { useEffect, useState } from 'react';
import { Button, Divider, Space } from 'antd';
import { GithubOutlined, GoogleOutlined } from '@ant-design/icons';
import { http } from '../utils/request';
import { message } from '../utils/message';
import {
  ALL_PROVIDERS,
  isOAuthConfigured,
  providerLabel,
  startOAuthLogin,
  type OAuthProvider
} from '../utils/oauth';

interface Props {
  /** 按钮区域标题，默认"其他登录方式" */
  title?: string;
}

/** provider → 图标。新增 provider 时这里要补一条，否则按钮没有图标。 */
const PROVIDER_ICONS: Record<OAuthProvider, React.ReactNode> = {
  google: <GoogleOutlined />,
  github: <GithubOutlined />
};

export default function OAuthLoginButtons({ title = '其他登录方式' }: Props) {
  /**
   * 每个 provider 的后端启用状态。
   *
   * 前端环境变量配了 Client ID 还不够：后端也必须配了 client-secret 才能完成换票。
   * 两边都齐才把按钮点亮，否则点了只会跳过去再失败回来，体验更差。
   */
  const [enabled, setEnabled] = useState<Record<string, boolean>>({});

  useEffect(() => {
    // 没有任何 provider 配了前端 Client ID 时直接不发请求
    const candidates = ALL_PROVIDERS.filter((p) => isOAuthConfigured(p));
    if (candidates.length === 0) {
      setEnabled({});
      return;
    }

    let cancelled = false;
    Promise.all(
      candidates.map((provider) =>
        http
          .get<boolean>(`/auth/oauth/${provider}/configured`)
          .then((ok) => [provider, ok] as const)
          .catch(() => [provider, false] as const)
      )
    ).then((entries) => {
      if (!cancelled) {
        setEnabled(Object.fromEntries(entries));
      }
    });

    return () => {
      cancelled = true;
    };
  }, []);

  const handleClick = (provider: OAuthProvider) => {
    if (!enabled[provider]) {
      message.warning(`${providerLabel(provider)} 登录未配置或后端未启用`);
      return;
    }
    startOAuthLogin(provider);
  };

  // 一家都没配：不渲染整块区域，避免登录页出现一排点不动的灰按钮
  const visible = ALL_PROVIDERS.filter((p) => isOAuthConfigured(p));
  if (visible.length === 0) {
    return null;
  }

  return (
    <>
      <Divider plain>{title}</Divider>
      <Space direction="vertical" style={{ width: '100%' }}>
        {visible.map((provider) => (
          <Button
            key={provider}
            style={{ width: '100%' }}
            icon={PROVIDER_ICONS[provider]}
            disabled={!enabled[provider]}
            onClick={() => handleClick(provider)}
          >
            {providerLabel(provider)} 登录
          </Button>
        ))}
      </Space>
    </>
  );
}

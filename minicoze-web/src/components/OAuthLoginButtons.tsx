// minicoze-web/src/components/OAuthLoginButtons.tsx
import { useEffect, useState } from 'react';
import { Button, Divider, Space } from 'antd';
import { http } from '../utils/request';
import { message } from '../utils/message';
import { startOAuthLogin, isOAuthConfigured } from '../utils/oauth';

interface Props {
  /** 按钮标题，默认"其他登录方式" */
  title?: string;
}

export default function OAuthLoginButtons({ title = '其他登录方式' }: Props) {
  const [configured, setConfigured] = useState(false);

  useEffect(() => {
    // 前端环境变量没配时直接禁用，避免无意义请求
    if (!isOAuthConfigured()) {
      setConfigured(false);
      return;
    }
    http
      .get<boolean>('/auth/oauth/github/configured')
      .then((ok) => setConfigured(ok))
      .catch(() => setConfigured(false));
  }, []);

  const handleClick = () => {
    if (!configured) {
      message.warning('GitHub OAuth 未配置或后端未启用');
      return;
    }
    startOAuthLogin('github');
  };

  return (
    <>
      <Divider plain>{title}</Divider>
      <Space direction="vertical" style={{ width: '100%' }}>
        <Button
          style={{ width: '100%' }}
          disabled={!configured}
          onClick={handleClick}
        >
          GitHub 登录
        </Button>
      </Space>
    </>
  );
}

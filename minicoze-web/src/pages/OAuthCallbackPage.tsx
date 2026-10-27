// minicoze-web/src/pages/OAuthCallbackPage.tsx
import { useEffect, useRef } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Skeleton, theme } from 'antd';
import { useAuthStore } from '../store';
import { oauthLogin } from '../api/auth';
import { getStoredOAuthProvider, verifyOAuthState } from '../utils/oauth';
import { ErrorState } from '../components/status';

export default function OAuthCallbackPage() {
  const { token } = theme.useToken();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const { setUser, clearUser } = useAuthStore();
  const handled = useRef(false);

  const code = searchParams.get('code');
  const state = searchParams.get('state');
  const error = searchParams.get('error');
  const errorDescription = searchParams.get('error_description');

  useEffect(() => {
    if (handled.current) return;
    handled.current = true;

    // 在 effect 内部消费 provider，避免 React 18 StrictMode 双渲染导致第二次拿到 null
    const provider = getStoredOAuthProvider();

    if (error) {
      clearUser();
      navigate(`/login?error=${encodeURIComponent(errorDescription || error)}`);
      return;
    }

    if (!code || !provider) {
      clearUser();
      navigate('/login?error=OAuth 回调参数缺失');
      return;
    }

    if (!verifyOAuthState(state)) {
      clearUser();
      navigate('/login?error=OAuth state 校验失败');
      return;
    }

    const redirectUri =
      (import.meta.env.VITE_OAUTH_REDIRECT_URI as string) ||
      window.location.origin + '/oauth/callback';

    oauthLogin(provider, code, redirectUri)
      .then((user) => {
        setUser(user);
        navigate('/app');
      })
      .catch((err: any) => {
        clearUser();
        const msg = err?.message || 'OAuth 登录失败';
        navigate(`/login?error=${encodeURIComponent(msg)}`);
      });
  }, [code, state, error, errorDescription, navigate, setUser, clearUser]);

  if (error) {
    return (
      <ErrorState
        type="custom"
        title="授权失败"
        description={errorDescription || error}
        onRetry={() => navigate('/login')}
      />
    );
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', height: '100vh' }}>
      <Skeleton active paragraph={{ rows: 2 }} title={{ width: 200 }} />
      <p style={{ marginTop: 16, color: token.colorTextTertiary }}>正在完成 OAuth 登录…</p>
    </div>
  );
}

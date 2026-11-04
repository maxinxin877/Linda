// minicoze-web/src/utils/oauth.ts

export type OAuthProvider = 'github';

const STATE_KEY = 'minicoze:oauth-state';
const PROVIDER_KEY = 'minicoze:oauth-provider';

function getClientId(): string {
  return import.meta.env.VITE_GITHUB_CLIENT_ID ?? '';
}

function getRedirectUri(): string {
  return (import.meta.env.VITE_OAUTH_REDIRECT_URI as string) ?? window.location.origin + '/oauth/callback';
}

function generateState(): string {
  const state = Math.random().toString(36).slice(2) + Date.now().toString(36);
  sessionStorage.setItem(STATE_KEY, state);
  return state;
}

/**
 * 校验并消费 OAuth 回调带来的 state，防止 CSRF。
 */
export function verifyOAuthState(state: string | null): boolean {
  if (!state) return false;
  const saved = sessionStorage.getItem(STATE_KEY);
  sessionStorage.removeItem(STATE_KEY);
  return saved === state;
}

/**
 * 构造 GitHub 授权链接。
 */
function buildGitHubUrl(redirectUri: string, state: string): string {
  const clientId = getClientId();
  const params = new URLSearchParams({
    client_id: clientId,
    redirect_uri: redirectUri,
    scope: 'read:user user:email',
    state
  });
  return `https://github.com/login/oauth/authorize?${params.toString()}`;
}

/**
 * 开始 OAuth 登录流程：记录 provider，跳转授权页面。
 * @returns 是否成功发起（clientId 未配置时返回 false）
 */
export function startOAuthLogin(provider: OAuthProvider): boolean {
  const clientId = getClientId();
  if (!clientId) {
    return false;
  }

  const redirectUri = getRedirectUri();
  const state = generateState();
  sessionStorage.setItem(PROVIDER_KEY, provider);

  const url = buildGitHubUrl(redirectUri, state);

  window.location.href = url;
  return true;
}

/**
 * 从 sessionStorage 读取之前保存的 provider。
 */
export function getStoredOAuthProvider(): OAuthProvider | null {
  const p = sessionStorage.getItem(PROVIDER_KEY);
  sessionStorage.removeItem(PROVIDER_KEY);
  if (p === 'github') return p;
  return null;
}

/**
 * 判断指定 provider 是否已在环境变量中配置。
 */
export function isOAuthConfigured(): boolean {
  return !!getClientId();
}

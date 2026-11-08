// minicoze-web/src/utils/oauth.ts

export type OAuthProvider = 'github' | 'google';

const STATE_KEY = 'minicoze:oauth-state';
const PROVIDER_KEY = 'minicoze:oauth-provider';

/**
 * 各 provider 的客户端凭据与授权端点。
 *
 * 为什么把差异收敛成一张表：新增 provider 时只需要在这里加一条，
 * startOAuthLogin 不用改逻辑。之前只支持 GitHub，是因为整段流程从
 * 函数名到 endpoint 都写死成了 GitHub。
 */
interface ProviderConfig {
  /** 前端环境变量里的 Client ID */
  clientId: string;
  /** 授权页地址 */
  authorizeUrl: string;
  /** 申请的权限范围 */
  scope: string;
  /** 展示名，用于按钮与提示文案 */
  label: string;
}

function providerConfig(provider: OAuthProvider): ProviderConfig {
  switch (provider) {
    case 'google':
      return {
        clientId: import.meta.env.VITE_GOOGLE_CLIENT_ID ?? '',
        authorizeUrl: 'https://accounts.google.com/o/oauth2/v2/auth',
        // openid email profile 是 Google 获取邮箱与昵称的最小集合
        scope: 'openid email profile',
        label: 'Google'
      };
    case 'github':
    default:
      return {
        clientId: import.meta.env.VITE_GITHUB_CLIENT_ID ?? '',
        authorizeUrl: 'https://github.com/login/oauth/authorize',
        scope: 'read:user user:email',
        label: 'GitHub'
      };
  }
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
 * 构造授权链接。
 *
 * Google 与 GitHub 都用 OAuth 2.0 授权码流程，参数名一致
 * （client_id / redirect_uri / scope / state），只有端点与 scope 取值不同，
 * 所以可以共用一套拼装逻辑。
 */
function buildAuthorizeUrl(provider: OAuthProvider, redirectUri: string, state: string): string {
  const config = providerConfig(provider);
  const params = new URLSearchParams({
    client_id: config.clientId,
    redirect_uri: redirectUri,
    response_type: 'code',
    scope: config.scope,
    state
  });
  return `${config.authorizeUrl}?${params.toString()}`;
}

/**
 * 开始 OAuth 登录流程：记录 provider，跳转授权页面。
 * @returns 是否成功发起（对应 provider 的 clientId 未配置时返回 false）
 */
export function startOAuthLogin(provider: OAuthProvider): boolean {
  const config = providerConfig(provider);
  if (!config.clientId) {
    return false;
  }

  const redirectUri = getRedirectUri();
  const state = generateState();
  sessionStorage.setItem(PROVIDER_KEY, provider);

  window.location.href = buildAuthorizeUrl(provider, redirectUri, state);
  return true;
}

/**
 * 从 sessionStorage 读取之前保存的 provider。
 */
export function getStoredOAuthProvider(): OAuthProvider | null {
  const p = sessionStorage.getItem(PROVIDER_KEY);
  sessionStorage.removeItem(PROVIDER_KEY);
  if (p === 'github' || p === 'google') return p;
  return null;
}

/**
 * 判断指定 provider 是否已在环境变量中配置。
 *
 * @param provider 省略时只要任一家配了就算可用（保持旧调用方的语义）
 */
export function isOAuthConfigured(provider?: OAuthProvider): boolean {
  if (provider) {
    return !!providerConfig(provider).clientId;
  }
  return ALL_PROVIDERS.some((p) => !!providerConfig(p).clientId);
}

/** 支持的 provider 列表，供 UI 遍历渲染按钮 */
export const ALL_PROVIDERS: OAuthProvider[] = ['google', 'github'];

/** 取展示名，避免调用方各写一套大小写 */
export function providerLabel(provider: OAuthProvider): string {
  return providerConfig(provider).label;
}

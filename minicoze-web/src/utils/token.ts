// minicoze-web/src/utils/token.ts

const AUTH_STATE_KEY = 'auth_state';
const AUTH_LOGIN_AT_KEY = 'auth_login_at';
const LAST_LOGIN_EMAIL_KEY = 'last_login_email';

/** 登录成功后，欢迎页在这段时间内直接放行到业务区，超时则要求重新登录 */
const LOGIN_WINDOW_MS = 5 * 60 * 1000;

function loadAuthState(): boolean {
  try {
    return localStorage.getItem(AUTH_STATE_KEY) === '1';
  } catch {
    return false;
  }
}

function saveAuthState(value: boolean): void {
  try {
    if (value) {
      localStorage.setItem(AUTH_STATE_KEY, '1');
    } else {
      localStorage.removeItem(AUTH_STATE_KEY);
      localStorage.removeItem(AUTH_LOGIN_AT_KEY);
    }
  } catch {
    // 隐私模式等场景可能无法访问 localStorage，忽略
  }
}

/**
 * 记录本次登录的时刻。
 *
 * 只在用户真正提交了一次凭据（登录 / 注册 / OAuth 换令牌成功）时调用。
 * 刻意不挂在 setAuthenticated(true) 上：fetchCurrentUser 和后台静默刷新令牌也会
 * 调它，挂上去等于每次进 /app 都续期，5 分钟窗口永远不会到期。
 */
export function markLoginTime(): void {
  try {
    localStorage.setItem(AUTH_LOGIN_AT_KEY, String(Date.now()));
  } catch {
    // 忽略
  }
}

/** 距上次登录是否在窗口内；没登录过或读不到都算超窗 */
export function isLoginWithinWindow(): boolean {
  try {
    const loggedAt = Number(localStorage.getItem(AUTH_LOGIN_AT_KEY));
    if (!Number.isFinite(loggedAt) || loggedAt <= 0) return false;
    return Date.now() - loggedAt < LOGIN_WINDOW_MS;
  } catch {
    return false;
  }
}

/** 标记当前为已登录状态 */
export function setAuthenticated(value: boolean): void {
  saveAuthState(value);
}

/** 判断当前是否已登录：每次读取 localStorage，支持跨标签页同步 */
export function isAuthenticated(): boolean {
  return loadAuthState();
}

/** 保存上次登录成功的邮箱，供下次登录页自动回填 */
export function setLastLoginEmail(email: string): void {
  try {
    localStorage.setItem(LAST_LOGIN_EMAIL_KEY, email);
  } catch {
    // 忽略隐私模式等异常
  }
}

/** 读取上次登录的邮箱，不存在返回空字符串 */
export function getLastLoginEmail(): string {
  try {
    return localStorage.getItem(LAST_LOGIN_EMAIL_KEY) || '';
  } catch {
    return '';
  }
}

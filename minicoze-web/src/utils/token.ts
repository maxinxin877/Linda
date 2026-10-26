// minicoze-web/src/utils/token.ts

const AUTH_STATE_KEY = 'auth_state';
const LAST_LOGIN_EMAIL_KEY = 'last_login_email';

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
    }
  } catch {
    // 隐私模式等场景可能无法访问 localStorage，忽略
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

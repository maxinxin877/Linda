// minicoze-web/src/api/auth.ts
import { http } from '../utils/request';
import { setAuthenticated, markLoginTime } from '../utils/token';
import type {
  LoginRequest,
  RegisterRequest,
  CurrentUser,
  UpdateProfileRequest,
  ChangePasswordRequest
} from '../types/auth';
import type { OAuthProvider } from '../utils/oauth';

/** 登录：成功后标记登录态，后端通过 httpOnly Cookie 下发双令牌 */
export async function login(data: LoginRequest): Promise<CurrentUser> {
  const user = await http.post<CurrentUser>('/auth/login', {
    username: data.email,  // 后端当前用 username，前端用 email
    password: data.password
  });
  setAuthenticated(true);
  markLoginTime();
  return user;
}

/** 注册：成功后标记登录态 */
export async function register(data: RegisterRequest): Promise<CurrentUser> {
  const user = await http.post<CurrentUser>('/auth/register', {
    email: data.email,
    password: data.password,
    confirmPassword: data.confirmPassword,
    nickname: data.nickname
  });
  setAuthenticated(true);
  markLoginTime();
  return user;
}

/** 获取当前登录用户信息 */
export function getCurrentUser(): Promise<CurrentUser> {
  return http.get<CurrentUser>('/auth/me');
}

/** 退出登录：后端会清除 httpOnly Cookie */
export async function logout(): Promise<void> {
  try {
    await http.post<void>('/auth/logout');
  } catch {
    // 即使后端登出失败，也要跳登录页
  } finally {
    setAuthenticated(false);
  }
}

/** 刷新访问令牌：后端从 httpOnly Cookie 读取 refresh_token */
export async function refreshToken(): Promise<CurrentUser> {
  const user = await http.post<CurrentUser>('/auth/refresh');
  // 这里刻意不 markLoginTime()：静默续期不算用户重新登录，否则 5 分钟窗口永远不到期
  setAuthenticated(true);
  return user;
}

/** OAuth 回调：用授权码换本地 JWT */
export async function oauthLogin(
  provider: OAuthProvider,
  code: string,
  redirectUri: string
): Promise<CurrentUser> {
  const user = await http.get<CurrentUser>('/auth/oauth/callback', {
    params: { provider, code, redirectUri }
  });
  setAuthenticated(true);
  markLoginTime();
  return user;
}

/** 更新当前登录用户信息 */
export async function updateProfile(data: UpdateProfileRequest): Promise<CurrentUser> {
  return http.put<CurrentUser>('/auth/me', data);
}

/** 修改当前登录用户密码 */
export async function changePassword(data: ChangePasswordRequest): Promise<void> {
  return http.post<void>('/auth/change-password', data);
}

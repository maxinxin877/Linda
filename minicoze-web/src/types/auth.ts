// minicoze-web/src/types/auth.ts

/** 登录请求参数 */
export interface LoginRequest {
  email: string;
  password: string;
}

/** 注册请求参数 */
export interface RegisterRequest {
  email: string;
  password: string;
  /** 确认密码，前端校验用，后端可能不需要 */
  confirmPassword: string;
  /** 可选：昵称 */
  nickname?: string;
}

/** 更新个人信息请求参数 */
export interface UpdateProfileRequest {
  nickname?: string;
  avatar?: string;
}

/** 修改密码请求参数 */
export interface ChangePasswordRequest {
  oldPassword: string;
  newPassword: string;
  confirmPassword: string;
}

/** 工作空间简要信息 */
export interface WorkspaceInfo {
  id: number;
  name: string;
  description?: string;
  type: string;
}

/** 当前登录用户信息 */
export interface CurrentUser {
  id: number;
  /** 用户名，当前与 email 相同 */
  username: string;
  email: string;
  /** 昵称，可能为空 */
  nickname?: string;
  /** 头像 URL，可能为空 */
  avatar?: string;
  /** 注册时间，可能为空 */
  createdAt?: string;
  /** 权限列表，如 ["ROLE_USER"] */
  authorities?: string[];
  /** 当前默认工作空间 */
  workspace?: WorkspaceInfo;
}

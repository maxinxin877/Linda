// minicoze-web/src/store/authStore.ts
import { create } from 'zustand';
import { persist } from 'zustand/middleware';
import {
  getCurrentUser,
  login as loginApi,
  logout as logoutApi,
  register as registerApi,
  refreshToken,
  updateProfile as updateProfileApi,
  changePassword as changePasswordApi
} from '../api/auth';
import { setAuthenticated, setLastLoginEmail } from '../utils/token';
import type {
  CurrentUser,
  LoginRequest,
  RegisterRequest,
  UpdateProfileRequest,
  ChangePasswordRequest
} from '../types/auth';

interface AuthState {
  user: CurrentUser | null;
  isLoading: boolean;

  // 动作
  setUser: (user: CurrentUser | null) => void;
  clearUser: () => void;
  fetchCurrentUser: () => Promise<CurrentUser | null>;
  login: (data: LoginRequest) => Promise<CurrentUser>;
  register: (data: RegisterRequest) => Promise<CurrentUser>;
  logout: () => Promise<void>;
  refresh: () => Promise<CurrentUser | null>;
  updateProfile: (data: UpdateProfileRequest) => Promise<CurrentUser>;
  changePassword: (data: ChangePasswordRequest) => Promise<void>;
}

/**
 * 全局认证状态（Zustand + persist）。
 * - 业务状态（user、isLoading）与请求层（api/auth、utils/request）分离。
 * - 不存储任何令牌；令牌由后端 httpOnly Cookie 管理。
 * - 同时通过 setAuthenticated 维护一个 localStorage 快速登录态标志，供路由守卫使用。
 * - 失败提示统一由请求层 utils/request 的 message 弹出，这里不再冗余保存 error。
 */
export const useAuthStore = create<AuthState>()(
  persist(
    (set, get) => ({
      user: null,
      isLoading: false,

      setUser: (user) => {
        set({ user });
        setAuthenticated(!!user);
        // 只要拿到当前用户邮箱，就记下来供登录页回填
        if (user?.email) {
          setLastLoginEmail(user.email);
        }
      },

      clearUser: () => {
        set({ user: null });
        setAuthenticated(false);
      },

      fetchCurrentUser: async () => {
        set({ isLoading: true });
        try {
          const user = await getCurrentUser();
          get().setUser(user);
          return user;
        } catch {
          get().clearUser();
          return null;
        } finally {
          set({ isLoading: false });
        }
      },

      login: async (data) => {
        set({ isLoading: true });
        try {
          const user = await loginApi(data);
          get().setUser(user);
          return user;
        } finally {
          set({ isLoading: false });
        }
      },

      register: async (data) => {
        set({ isLoading: true });
        try {
          const user = await registerApi(data);
          get().setUser(user);
          return user;
        } finally {
          set({ isLoading: false });
        }
      },

      logout: async () => {
        set({ isLoading: true });
        try {
          await logoutApi();
        } finally {
          get().clearUser();
          set({ isLoading: false });
        }
      },

      refresh: async () => {
        try {
          const user = await refreshToken();
          get().setUser(user);
          return user;
        } catch {
          get().clearUser();
          return null;
        }
      },

      updateProfile: async (data) => {
        set({ isLoading: true });
        try {
          const user = await updateProfileApi(data);
          get().setUser(user);
          return user;
        } finally {
          set({ isLoading: false });
        }
      },

      changePassword: async (data) => {
        set({ isLoading: true });
        try {
          await changePasswordApi(data);
        } finally {
          set({ isLoading: false });
        }
      }
    }),
    {
      name: 'minicoze:auth',
      partialize: (state) => ({ user: state.user })
    }
  )
);

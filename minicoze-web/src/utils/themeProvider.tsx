// import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
// import { theme as antdTheme } from 'antd';
// import {
//   applyTheme,
//   readThemeMode,
//   resolveTheme,
//   writeThemeMode,
//   type ResolvedTheme,
//   type ThemeMode
// } from './theme';

// interface ThemeContextValue {
//   /** 用户选择的模式（可能是 system） */
//   mode: ThemeMode;
//   /** 实际生效的外观 */
//   resolved: ResolvedTheme;
//   setMode: (mode: ThemeMode) => void;
// }

// const ThemeContext = createContext<ThemeContextValue | null>(null);

// /**
//  * 主题状态与 DOM 同步。
//  *
//  * 为什么要一个 Provider 而不是散在页面里读 localStorage：
//  * 1. 切换后所有页面要立刻重渲染
//  * 2. system 模式下要监听系统变化并实时跟随
//  * 3. 生效值要写到 html[data-theme] 才能影响 portal 出去的弹层
//  */
// export function ThemeModeProvider({ children }: { children: ReactNode }) {
//   const [mode, setModeState] = useState<ThemeMode>(() => readThemeMode());
//   const [resolved, setResolved] = useState<ResolvedTheme>(() => resolveTheme(readThemeMode()));

//   // 模式变化（含 system 解析）时同步 DOM
//   useEffect(() => {
//     const next = resolveTheme(mode);
//     setResolved(next);
//     applyTheme(next);
//   }, [mode]);

//   // system 模式下监听系统偏好，跟随切换
//   useEffect(() => {
//     if (mode !== 'system' || typeof window.matchMedia !== 'function') return;
//     const query = window.matchMedia('(prefers-color-scheme: dark)');
//     const onChange = () => {
//       const next = query.matches ? 'dark' : 'light';
//       setResolved(next);
//       applyTheme(next);
//     };
//     query.addEventListener('change', onChange);
//     return () => query.removeEventListener('change', onChange);
//   }, [mode]);

//   const setMode = useCallback((next: ThemeMode) => {
//     writeThemeMode(next);
//     setModeState(next);
//   }, []);

//   const value = useMemo(() => ({ mode, resolved, setMode }), [mode, resolved, setMode]);

//   return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>;
// }

// /** 读取主题状态。必须在 ThemeModeProvider 内使用 */
// export function useThemeMode(): ThemeContextValue {
//   const ctx = useContext(ThemeContext);
//   if (!ctx) {
//     throw new Error('useThemeMode 必须在 ThemeModeProvider 内使用');
//   }
//   return ctx;
// }

/**
 * antd 主题。
 *
 * 深色用 antd 自己的 darkAlgorithm，而不是手工改十几个 token：
 * 它会把 Tag / Alert / Table / Select 等所有组件的派生色一起翻到深色，
 * 手工覆盖只能盖住想得到的那些，盖不住的就是现在这种「深色页里跳出一个亮绿标签」。
 *
 * 品牌粉刻意不换算法给的色，显式指定：换掉就不是同一个产品了。
 */
// export function buildAntdTheme(resolved: ResolvedTheme) {
//   const dark = resolved === 'dark';

//   const accent = dark ? '#42a5f5' : '#1e88e5';
//   const accentPale = dark ? '#1a2a3d' : '#e3f2fd';

//   return {
//     algorithm: dark ? antdTheme.darkAlgorithm : antdTheme.defaultAlgorithm,
//     token: {
//       colorPrimary: accent,
//       colorSuccess: '#52C41A',
//       colorWarning: '#FAAD14',
//       colorError: dark ? '#ff7a7a' : '#FF4D4F',
//       colorInfo: accent,
//       borderRadius: 8,
//       colorLink: accent
//     },
//     components: {
//       Layout: {
//         siderBg: dark ? '#17161a' : '#F7F8FA',
//         headerBg: dark ? '#1f1e23' : '#FFFFFF',
//         bodyBg: dark ? '#17161a' : '#FFFFFF'
//       },
//       Menu: {
//         itemSelectedBg: accent,
//         // 选中项在粉色底上用深色字，浅色模式下白字对比度太低
//         itemSelectedColor: dark ? '#1a191e' : '#FFFFFF',
//         itemBorderRadius: 8,
//         itemHoverBg: accentPale,
//         itemBg: 'transparent'
//       },
//       Button: {
//         primaryShadow: dark
//           ? '0 4px 14px rgba(242, 169, 208, 0.18)'
//           : '0 4px 14px rgba(237, 154, 198, 0.3)'
//       },
//       Card: {
//         borderRadius: 12,
//         borderRadiusLG: 12
//       }
//     }
//   };
// }
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { theme as antdTheme } from 'antd';
import {
  applyTheme,
  readThemeMode,
  resolveTheme,
  writeThemeMode,
  type ResolvedTheme,
  type ThemeMode
} from './theme';

interface ThemeContextValue {
  /** 用户选择的模式（可能是 system） */
  mode: ThemeMode;
  /** 实际生效的外观 */
  resolved: ResolvedTheme;
  setMode: (mode: ThemeMode) => void;
}

const ThemeContext = createContext<ThemeContextValue | null>(null);

/**
 * 主题状态与 DOM 同步。
 *
 * 为什么要一个 Provider 而不是散在页面里读 localStorage：
 * 1. 切换后所有页面要立刻重渲染
 * 2. system 模式下要监听系统变化并实时跟随
 * 3. 生效值要写到 html[data-theme] 才能影响 portal 出去的弹层
 */
export function ThemeModeProvider({ children }: { children: ReactNode }) {
  const [mode, setModeState] = useState<ThemeMode>(() => readThemeMode());
  const [resolved, setResolved] = useState<ResolvedTheme>(() => resolveTheme(readThemeMode()));

  // 模式变化（含 system 解析）时同步 DOM
  useEffect(() => {
    const next = resolveTheme(mode);
    setResolved(next);
    applyTheme(next);
  }, [mode]);

  // system 模式下监听系统偏好，跟随切换
  useEffect(() => {
    if (mode !== 'system' || typeof window.matchMedia !== 'function') return;
    const query = window.matchMedia('(prefers-color-scheme: dark)');
    const onChange = () => {
      const next = query.matches ? 'dark' : 'light';
      setResolved(next);
      applyTheme(next);
    };
    query.addEventListener('change', onChange);
    return () => query.removeEventListener('change', onChange);
  }, [mode]);

  const setMode = useCallback((next: ThemeMode) => {
    writeThemeMode(next);
    setModeState(next);
  }, []);

  const value = useMemo(() => ({ mode, resolved, setMode }), [mode, resolved, setMode]);

  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>;
}

/** 读取主题状态。必须在 ThemeModeProvider 内使用 */
export function useThemeMode(): ThemeContextValue {
  const ctx = useContext(ThemeContext);
  if (!ctx) {
    throw new Error('useThemeMode 必须在 ThemeModeProvider 内使用');
  }
  return ctx;
}

/**
 * antd 主题。
 * 
 * 与欢迎页颜色保持高度一致（明亮青蓝 + 深海军蓝）
 */
export function buildAntdTheme(resolved: ResolvedTheme) {
  const dark = resolved === 'dark';

  // 主色调：明亮青蓝
  const accent = dark ? '#42A5F5' : '#1E88E5';
  const accentHover = dark ? '#64B5F6' : '#1565C0';
  // 浅色底：极淡的青蓝色（用于背景、hover 态、卡片高亮）
  const accentPale = dark ? '#1A2A3D' : '#E3F2FD';

  // 正文墨色：深海蓝，不刺眼
  const ink = dark ? '#E2E8F0' : '#0F172A';

  return {
    algorithm: dark ? antdTheme.darkAlgorithm : antdTheme.defaultAlgorithm,
    token: {
      colorPrimary: accent,
      colorPrimaryHover: accentHover,
      colorPrimaryActive: accentHover,
      colorSuccess: dark ? '#34D399' : '#10B981',
      colorWarning: dark ? '#FBBF24' : '#F59E0B',
      colorError: dark ? '#F87171' : '#EF4444',
      colorInfo: accent,
      colorLink: accent,
      colorLinkHover: accentHover,
      borderRadius: 8, // 全局圆角
      colorBgLayout: dark ? '#0F172A' : '#F8FAFC', // 整体页面底色
      colorTextBase: ink
    },
    components: {
      Layout: {
        siderBg: dark ? '#0B1121' : '#FFFFFF',
        headerBg: dark ? '#0F172A' : '#FFFFFF',
        bodyBg: dark ? '#0F172A' : '#FFFFFF'
      },
      Menu: {
        itemSelectedBg: accent,
        // 选中菜单项的文字颜色
        itemSelectedColor: '#FFFFFF',
        itemBorderRadius: 8,
        itemHoverBg: accentPale,
        itemHoverColor: dark ? '#E2E8F0' : '#1E88E5',
        itemBg: 'transparent'
      },
      Button: {
        // 按钮阴影使用主色的低透明度，配合欢迎页的立体感
        primaryShadow: dark
          ? '0 4px 14px rgba(66, 165, 245, 0.2)'
          : '0 4px 14px rgba(30, 136, 229, 0.25)'
      },
      Card: { 
        borderRadius: 12, 
        borderRadiusLG: 12 
      }
    }
  };
}
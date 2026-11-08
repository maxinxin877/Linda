/**
 * 外观偏好。
 *
 * light / dark 是明确选择；system 表示跟随操作系统，
 * 此时实际生效的是 media query 的当前值，系统一换立刻跟着换。
 *
 * 存 localStorage 而不是后端：这是「这台设备此刻想怎么看」的偏好，
 * 不是账号属性。换台设备想要不同设置是很正常的。
 */
export type ThemeMode = 'light' | 'dark' | 'system';

/** 实际生效的外观（system 会被解析成 light 或 dark） */
export type ResolvedTheme = 'light' | 'dark';

const THEME_KEY = 'minicoze_theme_mode';

/** 对话字号：紧凑 / 舒适。写进 <html> 的属性，CSS 按属性切变量 */
export type ChatFontSize = 'compact' | 'comfortable';

const FONT_SIZE_KEY = 'minicoze_chat_font_size';

/**
 * 思考过程是否默认展开。
 *
 * 对话页的思考过程是 <details>，默认收起。打开这个开关后新建的回答会直接展开，
 * 适合调试 Agent 时反复看推理链路。
 */
const REASONING_KEY = 'minicoze_reasoning_expanded';

export function readThemeMode(): ThemeMode {
  try {
    const value = window.localStorage.getItem(THEME_KEY);
    if (value === 'light' || value === 'dark' || value === 'system') return value;
  } catch {
    // 隐私模式下 localStorage 不可用，退回跟随系统
  }
  return 'system';
}

export function writeThemeMode(mode: ThemeMode): void {
  try {
    window.localStorage.setItem(THEME_KEY, mode);
  } catch {
    // 写不进去只影响下次打开时的记忆，当前会话仍然正常
  }
}

/** 系统当前偏好。matchMedia 在旧浏览器缺失时按浅色处理 */
export function systemPrefersDark(): boolean {
  if (typeof window.matchMedia !== 'function') return false;
  return window.matchMedia('(prefers-color-scheme: dark)').matches;
}

export function resolveTheme(mode: ThemeMode): ResolvedTheme {
  if (mode === 'system') return systemPrefersDark() ? 'dark' : 'light';
  return mode;
}

export function readChatFontSize(): ChatFontSize {
  try {
    const value = window.localStorage.getItem(FONT_SIZE_KEY);
    if (value === 'compact' || value === 'comfortable') return value;
  } catch {
    // 同上
  }
  return 'comfortable';
}

export function writeChatFontSize(size: ChatFontSize): void {
  try {
    window.localStorage.setItem(FONT_SIZE_KEY, size);
  } catch {
    // 同上
  }
}

export function readReasoningExpanded(): boolean {
  try {
    return window.localStorage.getItem(REASONING_KEY) === '1';
  } catch {
    return false;
  }
}

export function writeReasoningExpanded(expanded: boolean): void {
  try {
    window.localStorage.setItem(REASONING_KEY, expanded ? '1' : '0');
  } catch {
    // 同上
  }
}

/**
 * 把生效外观写到 <html data-theme>。
 *
 * 为什么挂 html 而不是某个容器：需要同时影响 body 背景、
 * 滚动条、原生表单控件和 antd 弹层（它们 portal 到 body 下）。
 * 挂在某个 div 上会漏掉所有 portal 出去的内容。
 */
export function applyTheme(resolved: ResolvedTheme): void {
  document.documentElement.setAttribute('data-theme', resolved);
  // 让浏览器原生控件（滚动条、输入框、下拉）也跟随
  document.documentElement.style.colorScheme = resolved;
}

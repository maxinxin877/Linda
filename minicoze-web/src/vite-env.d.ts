/// <reference types="vite/client" />
/// <reference types="vite-plugin-svgr/client" />

/**
 * 构建时间字符串，由 vite.config.ts 的 define 注入。
 * 开发态不注入，所以运行时可能是 undefined —— 消费方需要判 typeof。
 */
declare const __BUILD_TIME__: string | undefined;

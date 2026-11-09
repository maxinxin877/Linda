// minicoze-web/vite.config.ts
import { fileURLToPath, URL } from 'node:url';
import { defineConfig, loadEnv } from 'vite';
import svgr from 'vite-plugin-svgr'; 
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  // 读取 .env.development / .env.production（第三个参数 '' 表示不过滤 VITE_ 前缀）
  const env = loadEnv(mode, process.cwd(), '');

  return {
    /*
     * 构建时间注入。
     * 设置页用它显示「当前打开的是不是最新一版」，联调时很需要。
     * 开发态也注入（值是启动时刻），这样本地看设置页不会显示空。
     */
    define: {
      __BUILD_TIME__: JSON.stringify(new Date().toLocaleString('zh-CN', { hour12: false }))
    },
    plugins: [
      react(),
      svgr(), 
    ],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url))
      }
    },
    server: {
      host: true,
      // 固定 3000（不使用 Vite 默认 5173）；可用 WEB_PORT 覆盖
      port: Number(env.WEB_PORT) || 3000,
      strictPort: true,
      watch: {
        // 某些编辑器/工具写文件是"先建临时目录 → 写文件 → rename"，
        // Vite 会去 watch 那个临时目录里的文件，在 Windows 上撞到
        // EBUSY: resource busy or locked 直接让 dev server 整个崩掉
        // （不是热更新失败，是进程退出）。把这类中间产物排除掉。
        //
        // JetBrains 系列用 ~RF<hex>.TMP（大写后缀，容易漏），
        // Vim/Emacs 用 4913、.#xxx、xxx~，一并排除。
        ignored: [
          '**/.*.tmpdir/**',
          '**/*.tmp',
          '**/*.tmpdir/**',
          '**/*.TMP',
          '**/*~RF*',
          '**/4913',
          '**/.#*',
          '**/*.swp',
          '**/*.swx'
        ]
      },
      proxy: {
        // 插件接口单独一条：8080 这份代码里没有 plugin 实现，插件请求要指到另一个后端进程上。
        // ⚠️ 必须写在 '/api' 之前 —— Vite 按声明顺序匹配，命中第一条就返回。
        // 键用正则同时覆盖 /api/plugins 和 /api/tools：
        // 真执行接口是 POST /api/tools/{pluginId}/{toolCode}/invoke，只配 /api/plugins 的话
        // 它会落到下面那条 '/api' 上，两个 target 配得不一样时列表打到 A 后端、
        // 真执行打到 B 后端，同一个插件 id 在两边不是同一条记录，症状是「404 工具不存在」，
        // 怎么看都像后端 bug，想不到是代理配置。
        '^/api/(plugins|tools)': {
          target: env.API_PLUGIN_PROXY_TARGET || env.API_PROXY_TARGET || 'http://localhost:8080',
          changeOrigin: true
        },
        // /api 转发到 Spring Boot，不 rewrite，保留 /api 前缀 -> 后端收到 /api/health
        '/api': {
          // 后端地址不写进可提交的代码：要换目标就在 .env.development.local（已被 .env.*.local 忽略）写 API_PROXY_TARGET 覆盖
          target: env.API_PROXY_TARGET || 'http://localhost:8080',
          changeOrigin: true
          // SSE 说明：http-proxy 默认不缓冲响应，无需额外配置；当前不使用 WebSocket，ws: false
        },
        // /ai 仅用于本地调试 Python 服务，保留前缀 -> Python 收到 /ai/health
        '/ai': {
          target: 'http://localhost:8000',
          changeOrigin: true,
          ws: false
          // SSE 说明：同样不缓冲、不 rewrite；前端业务代码不直接调用 /ai
        }
      }
    },
    build: {
      outDir: 'dist',
      sourcemap: false
    }
  };
});

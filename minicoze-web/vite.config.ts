// minicoze-web/vite.config.ts
import { fileURLToPath, URL } from 'node:url';
import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  // 读取 .env.development / .env.production（第三个参数 '' 表示不过滤 VITE_ 前缀）
  const env = loadEnv(mode, process.cwd(), '');
  // 仅本机联调可用：Cookie 走 dev server 代理，避免前端伪造/读取 HttpOnly Cookie
  const testCookie = (env.CHAT_TEST_COOKIE ?? '').trim();

  return {
    plugins: [react()],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url))
      }
    },
    server: {
      host: true,
      // 固定 3000（不使用 Vite 默认 5173）；可用 WEB_PORT 覆盖
      port: Number(env.WEB_PORT) || 3001,
      strictPort: true,
      proxy: {
        // /api 转发到 Spring Boot，不 rewrite，保留 /api 前缀 -> 后端收到 /api/health
        '/api': {
          target: 'http://localhost:8080',
          changeOrigin: true,
          ...(testCookie ? { headers: { Cookie: testCookie } } : {})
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

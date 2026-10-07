# minicoze-web/Dockerfile —— 多阶段构建：node 构建静态资源 → nginx:1.27-alpine 托管
# frontend 容器只负责静态资源，内部监听 80，不发布宿主机端口（对外入口只有 nginx 网关容器）
FROM node:22-alpine AS build
WORKDIR /app

# VITE_* 是构建期注入：必须通过 ARG/ENV 传进来（compose 用 build.args 传入）
ARG VITE_API_BASE_URL=/api
ENV VITE_API_BASE_URL=${VITE_API_BASE_URL}

# 说明：仓库当前不含 package-lock.json，先用 npm install；本地生成 lock 后可改为 npm ci
COPY package.json ./
RUN npm install --no-audit --no-fund

COPY . .
RUN npm run build

FROM nginx:1.27-alpine AS runtime

# 静态托管配置（SPA history 回退）
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html

EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]

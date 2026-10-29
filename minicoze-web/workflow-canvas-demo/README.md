# MiniCoze Workflow 画布 Demo

基于 React、TypeScript、Vite 和 React Flow 的独立工作流画布演示项目。

## 环境

- Node.js 22+
- React 18.3.1
- TypeScript 5.6.3
- Vite 5.4.9
- `@xyflow/react` 12.12.0

## 启动与验证

```bash
npm install
npm run dev
npm run typecheck
npm run lint
npm run build
npm run test:workflow
```

开发服务器监听 `3000`，可通过 `WEB_PORT` 覆盖端口。

前端默认通过 `/api` 访问工作流后端，Vite 开发服务器将其代理到
`http://localhost:8080`。远程联调时可设置 `VITE_API_BASE_URL` 覆盖。

## 页面路由

- `/workflows`：工作流列表与创建入口。
- `/workflows/:workflowId`：加载指定工作流并编辑画布。

列表、创建、详情、更新、删除和运行接口均以服务端数据为准，不使用示例工作流。

## 目录

```text
src/
├── api/          # 工作流后端接口
├── components/   # 画布和节点组件
├── pages/        # 工作流列表与画布路由页面
├── router/       # History API 路由
├── styles/       # 画布样式
├── types/        # 工作流类型
└── utils/        # 工作流定义规范化与序列化
scripts/          # Node 数据往返校验脚本
```

画布通过后端详情接口加载，使用 `PUT /api/workflows/{workflowId}` 保存完整
`definition`。本地 JSON 导入导出不属于当前业务流程。

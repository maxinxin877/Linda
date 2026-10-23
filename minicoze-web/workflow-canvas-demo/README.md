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

## 目录

```text
src/
├── api/          # 后端接口占位
├── components/   # 画布和节点组件
├── styles/       # 画布样式
├── types/        # 工作流类型
└── utils/        # 序列化与本地保存
scripts/          # Node 数据往返校验脚本
```

当前版本使用浏览器 `localStorage` 保存工作流，并将工作流导入、导出为 JSON。`src/api/workflow.ts` 为后续前后端联调预留。

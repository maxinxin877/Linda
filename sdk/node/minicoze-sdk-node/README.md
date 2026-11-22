# minicoze-sdk-node

MiniCoze 开放平台 Node.js SDK：同步调用 + 流式调用，内置指数退避重试与 SSE 解析。
零运行时依赖（Node 18+ 原生 `fetch`），带完整 TypeScript 类型。

## 安装 / 构建

```bash
npm install
npm run build
```

## 快速上手

```ts
import { MinicozeClient } from 'minicoze-sdk-node';

const client = new MinicozeClient('http://localhost:8080/api', process.env.MINICOZE_API_KEY!);

// 同步：等服务端聚合后一次返回
const resp = await client.run([{ role: 'user', content: '你们的退货政策是什么' }]);
console.log(resp.data.content);
for (const ref of resp.data.references) {
  console.log(ref.docName, ref.score);
}

// 流式：逐帧回调
await client.stream([{ role: 'user', content: '你好' }], {
  onToken: (data) => process.stdout.write(String(data.delta ?? '')),
  onReference: (data) => console.log(`\n[引用] ${data.docName}`)
});
```

## 地址的两种写法

| 写法 | 说明 |
|---|---|
| `client.run(messages)` | 智能体由 Key 绑定关系决定（**推荐**） |
| `client.run(messages, agentId)` | 显式传智能体 ID，走兼容的旧地址 |

## 重试策略

- `429` / `5xx` / 网络异常：指数退避重试（0.5s、1s、2s…封顶 8s），默认 3 次
- `401` / `400` / 业务码非 0：不重试，抛 `MinicozeError`
- `new MinicozeClient(url, key, { maxRetries: 0 })` 关闭重试

## 错误处理

所有失败抛 `MinicozeError`，携带 `code` / `httpStatus` / `traceId`，排障时提交 `traceId`。

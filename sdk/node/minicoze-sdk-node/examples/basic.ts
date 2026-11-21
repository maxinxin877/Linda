// 可直接运行的最小示例：同步 + 流式。
//
// 用法：
//   MINICOZE_BASE_URL=http://localhost:8080/api MINICOZE_API_KEY=sk-xxx npm run example
import { MinicozeClient } from '../src/index.js';

const BASE_URL = process.env.MINICOZE_BASE_URL ?? 'http://localhost:8080/api';
const API_KEY = process.env.MINICOZE_API_KEY ?? '';

if (!API_KEY) {
  console.error('请先设置环境变量 MINICOZE_API_KEY');
  process.exit(1);
}

async function main(): Promise<void> {
  const client = new MinicozeClient(BASE_URL, API_KEY);

  console.log('=== 同步调用 ===');
  const resp = await client.run([{ role: 'user', content: '你们的退货政策是什么' }]);
  console.log(resp.data.content);
  for (const ref of resp.data.references) {
    console.log(`[引用] ${ref.docName} score=${ref.score}`);
  }
  console.log(`tokens=${resp.data.usage?.totalTokens}`);

  console.log('\n=== 流式调用 ===');
  await client.stream([{ role: 'user', content: '退款多久到账' }], {
    onToken: (data) => process.stdout.write(String(data.delta ?? '')),
    onReference: (data) => console.log(`\n[引用] ${data.docName}`)
  });
  console.log();
}

void main().catch((err) => {
  console.error(err);
  process.exit(1);
});

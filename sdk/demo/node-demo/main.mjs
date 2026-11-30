// MiniCoze Node.js SDK 示例工程：同步 + 流式 + 错误处理。
//
// 用法：
//   cd ../../node/minicoze-sdk-node && npm install && npm run build   # 必须先构建，dist/ 不入库
//   cd ../../demo/node-demo && npm install
//   MINICOZE_BASE_URL=http://localhost:8080/api MINICOZE_API_KEY=sk-xxx node main.mjs
//
// 可选参数：[问题] [智能体ID]
//   node main.mjs "你好"
//   node main.mjs "你好" 2119381890632253441
import { MinicozeClient, MinicozeError } from 'minicoze-sdk-node';

const BASE_URL = process.env.MINICOZE_BASE_URL ?? 'http://localhost:8080/api';
const API_KEY = process.env.MINICOZE_API_KEY ?? '';

const question = process.argv[2] ?? '你们的退货政策是什么';
const agentId = process.argv[3];

function printUsage(data) {
  const usage = data.usage ?? {};
  console.log(
    `  usage: prompt=${usage.promptTokens} completion=${usage.completionTokens} ` +
      `total=${usage.totalTokens} ttft=${usage.ttftMs}ms`
  );
}

async function main() {
  if (!API_KEY) {
    console.error('请先设置环境变量 MINICOZE_API_KEY');
    return 1;
  }

  const client = new MinicozeClient(BASE_URL, API_KEY);

  try {
    console.log('=== 同步调用 ===');
    console.log(`  base_url=${BASE_URL}  agent_id=${agentId ?? '(由 Key 决定)'}`);
    const resp = await client.run([{ role: 'user', content: question }], agentId);

    // run() 返回 { code, message, data, traceId }，回答与引用都在 data 里
    const data = resp.data;
    console.log(`  回答: ${data.content}`);
    for (const ref of data.references ?? []) {
      console.log(`  [引用] ${ref.docName} score=${ref.score}`);
    }
    printUsage(data);
    console.log(`  traceId=${resp.traceId}`);

    console.log('\n=== 流式调用 ===');
    let total = 0;
    let failed = false;
    await client.stream(
      [{ role: 'user', content: question }],
      {
        onToken: (frame) => {
          const delta = String(frame.delta ?? '');
          if (delta) {
            total += delta.length;
            process.stdout.write(delta);
          }
        },
        onReference: (frame) => console.log(`\n  [引用] ${frame.docName}`),
        onToolCall: (frame) => console.log(`\n  [工具] ${frame.toolName}`),
        onError: (frame) => {
          failed = true;
          console.log(`\n  [失败] code=${frame.code} message=${frame.message}`);
        }
      },
      agentId
    );
    console.log();
    console.log(failed ? '  流式以错误帧结束' : `  累计 ${total} 字`);
  } catch (err) {
    if (err instanceof MinicozeError) {
      console.error(
        `\n调用失败: code=${err.code} http=${err.httpStatus} traceId=${err.traceId} message=${err.message}`
      );
      return 2;
    }
    throw err;
  }

  return 0;
}

process.exit(await main());

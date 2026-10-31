import assert from 'node:assert/strict';
import test from 'node:test';
import { ChatStreamError, consumeSSEStream, postSSE } from '../src/utils/sse.ts';

const encoder = new TextEncoder();

function frame(type, data, code = 0, message = 'ok') {
  return `event: ${type}\ndata: ${JSON.stringify({
    code,
    message,
    data: { type, data }
  })}\n\n`;
}

function streamFromChunks(chunks) {
  return new ReadableStream({
    start(controller) {
      chunks.forEach((chunk) => controller.enqueue(encoder.encode(chunk)));
      controller.close();
    }
  });
}

test('解析跨 chunk、同 chunk 多事件、UTF-8、多行 data 和末帧', async () => {
  const received = [];
  const payload = [
    'event: start',
    'data: {',
    'data:   "code": 0,',
    'data:   "message": "ok",',
    'data:   "data": {',
    'data:     "type": "start",',
    'data:     "data": {',
    'data:       "conversationId": "1",',
    'data:       "userMessageId": "2",',
    'data:       "assistantMessageId": "3",',
    'data:       "assistantSeq": 2,',
    'data:       "traceId": "0123456789abcdef0123456789abcdef"',
    'data:     }',
    'data:   }',
    'data: }',
    '',
    frame('token', { text: '你好' }),
    frame('token', { text: '世界' }),
    'event: done\n',
    `data: ${JSON.stringify({
      code: 0,
      message: 'ok',
      data: {
        type: 'done',
        data: {
          model: 'mock',
          modelId: '1',
          tokenUsage: '{"totalTokens":3}',
          durationMs: 1,
          ttftMs: 1,
          promptTokens: 1,
          completionTokens: 2,
          totalTokens: 3,
          reasoningTokens: 0,
          llmCallCount: 1,
          toolCallCount: 0,
          referenceCount: 0,
          finishReason: 'stop',
          degraded: false
        }
      }
    })}`
  ].join('\n');

  const bytes = encoder.encode(payload);
  const chunks = [];
  for (let index = 0; index < bytes.length; index += 7) {
    chunks.push(bytes.slice(index, index + 7));
  }

  const stream = new ReadableStream({
    start(controller) {
      chunks.forEach((chunk) => controller.enqueue(chunk));
      controller.close();
    }
  });

  await consumeSSEStream(stream, {
    onStart: (data) => received.push(['start', data]),
    onToken: (data) => received.push(['token', data]),
    onDone: (data) => received.push(['done', data])
  });

  assert.equal(received[0][0], 'start');
  assert.equal(received[0][1].assistantMessageId, '3');
  assert.deepEqual(
    received.filter(([type]) => type === 'token').map(([, data]) => data.text),
    ['你好', '世界']
  );
  assert.equal(received.at(-1)[0], 'done');
  assert.equal(received.at(-1)[1].tokenUsage, '{"totalTokens":3}');
});

test('SSE error 使用外层 code 和 message', async () => {
  let error;
  await consumeSSEStream(streamFromChunks([frame('error', null, 50201, '上游不可用')]), {
    onError: (streamError, payload) => {
      error = { streamError, payload };
    }
  });

  assert.ok(error.streamError instanceof ChatStreamError);
  assert.equal(error.streamError.code, 50201);
  assert.equal(error.streamError.message, '上游不可用');
  assert.equal(error.payload.data.data, null);
});

test('tool、reference 和 reasoning 字段按 Core E 契约分发', async () => {
  const received = [];

  await consumeSSEStream(
    streamFromChunks([
      frame('token', { text: '思考中', reasoning: true }),
      frame('tool_call', {
        toolCallId: 'call-1',
        toolName: 'weather__get',
        arguments: { city: '北京' }
      }),
      frame('tool_result', {
        toolCallId: 'call-1',
        toolName: 'weather__get',
        status: 'SUCCESS',
        output: { temperature: 25 },
        error: null,
        durationMs: 86
      }),
      frame('reference', {
        chunkId: 'chunk-1',
        documentName: '手册.pdf',
        score: 0.87
      }),
      frame('done', {
        model: 'mock',
        modelId: 1,
        tokenUsage: '{}',
        durationMs: 1,
        ttftMs: 1,
        promptTokens: 0,
        completionTokens: 1,
        totalTokens: 1,
        reasoningTokens: 1,
        llmCallCount: 1,
        toolCallCount: 1,
        referenceCount: 1,
        finishReason: 'stop',
        degraded: false
      })
    ]),
    {
      onToken: (data) => received.push(['token', data]),
      onToolCall: (data) => received.push(['tool_call', data]),
      onToolResult: (data) => received.push(['tool_result', data]),
      onReference: (data) => received.push(['reference', data])
    }
  );

  assert.deepEqual(
    received.map(([type]) => type),
    ['token', 'tool_call', 'tool_result', 'reference']
  );
  assert.equal(received[0][1].reasoning, true);
  assert.equal(received[1][1].arguments.city, '北京');
  assert.equal(received[2][1].toolCallId, received[1][1].toolCallId);
  assert.equal(received[3][1].documentName, '手册.pdf');
});

test('POST SSE 使用推荐请求头、credentials 并解析事件', async () => {
  const originalFetch = globalThis.fetch;
  let request;

  try {
    globalThis.fetch = async (_url, init) => {
      request = init;
      return new Response(
        streamFromChunks([
          frame('start', {
            conversationId: '1',
            userMessageId: '2',
            assistantMessageId: '3',
            assistantSeq: 2,
            traceId: '0123456789abcdef0123456789abcdef'
          }),
          frame('token', { text: '测试' }),
          frame('done', {
            model: 'mock',
            modelId: 1,
            tokenUsage: '{}',
            durationMs: 1,
            ttftMs: 1,
            promptTokens: 0,
            completionTokens: 1,
            totalTokens: 1,
            reasoningTokens: 0,
            llmCallCount: 1,
            toolCallCount: 0,
            referenceCount: 0,
            finishReason: 'stop',
            degraded: false
          })
        ]),
        {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream; charset=utf-8' }
        }
      );
    };

    let text = '';
    let ended = false;
    await postSSE(
      '/api/conversations/chat',
      { content: 'hi' },
      {
        onToken: (data) => {
          text += data.text;
        },
        onDone: () => {
          ended = true;
        }
      },
      {
        headers: {
          'X-Trace-Id': '0123456789abcdef0123456789abcdef'
        }
      }
    );

    assert.equal(request.credentials, 'include');
    assert.equal(request.headers.get('Content-Type'), 'application/json');
    assert.equal(request.headers.get('Accept'), 'text/event-stream');
    assert.equal(request.headers.get('X-Trace-Id'), '0123456789abcdef0123456789abcdef');
    assert.equal(text, '测试');
    assert.equal(ended, true);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('非 2xx 普通 JSON 错误和网络中断都会结束 loading 路径', async () => {
  const originalFetch = globalThis.fetch;
  let received;

  try {
    globalThis.fetch = async () =>
      new Response(
        JSON.stringify({
          code: 40100,
          message: '未登录',
          data: null,
          traceId: '0123456789abcdef0123456789abcdef'
        }),
        {
          status: 401,
          headers: { 'Content-Type': 'application/json' }
        }
      );

    await postSSE(
      '/api/conversations/chat',
      {},
      {
        onError: (error) => {
          received = error;
        }
      }
    );
    assert.equal(received.code, 40100);
    assert.equal(received.message, '未登录');

    received = undefined;
    globalThis.fetch = async () => {
      throw new TypeError('网络中断');
    };
    await postSSE(
      '/api/conversations/chat',
      {},
      {
        onError: (error) => {
          received = error;
        }
      }
    );
    assert.equal(received.message, '网络中断');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('AbortError 不上报普通错误', async () => {
  const originalFetch = globalThis.fetch;
  let called = false;

  try {
    globalThis.fetch = async () => {
      throw new DOMException('aborted', 'AbortError');
    };
    await postSSE(
      '/api/conversations/chat',
      {},
      {
        onError: () => {
          called = true;
        }
      }
    );
    assert.equal(called, false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('兼容扁平 data 载荷、delta 文本和 messageId/seq 字段', async () => {
  const received = [];

  await consumeSSEStream(
    streamFromChunks([
      'event: start\ndata: {"code":0,"message":"ok","data":{"conversationId":"c1","userMessageId":"u1","messageId":"a1","seq":2,"traceId":"0123456789abcdef0123456789abcdef"}}\n\n',
      'event: token\ndata: {"code":0,"message":"ok","data":{"delta":"你好"}}\n\n',
      'event: done\ndata: {"code":0,"message":"ok","data":{"model":null,"modelId":null,"tokenUsage":null,"durationMs":1,"ttftMs":1,"promptTokens":0,"completionTokens":1,"totalTokens":1,"reasoningTokens":0,"llmCallCount":1,"toolCallCount":0,"referenceCount":0,"finishReason":"stop","degraded":false}}\n\n'
    ]),
    {
      onStart: (data) => received.push(['start', data]),
      onToken: (data) => received.push(['token', data]),
      onDone: (data) => received.push(['done', data])
    }
  );

  assert.equal(received[0][1].conversationId, 'c1');
  assert.equal(received[0][1].assistantMessageId, 'a1');
  assert.equal(received[0][1].assistantSeq, 2);
  assert.equal(received[1][1].text, '你好');
  assert.equal(received.at(-1)[0], 'done');
});

test('error 帧 data 为 null 时仍上报外层 code、message 和 traceId', async () => {
  let error;

  await consumeSSEStream(
    streamFromChunks([
      'event: error\ndata: {"code":50000,"message":"internal error","data":null,"traceId":"0123456789abcdef0123456789abcdef"}\n\n'
    ]),
    {
      onError: (streamError) => {
        error = streamError;
      }
    }
  );

  assert.equal(error.code, 50000);
  assert.equal(error.message, 'internal error');
  assert.equal(error.traceId, '0123456789abcdef0123456789abcdef');
});

test('HTTP 200 但返回普通 JSON 时按错误处理', async () => {
  const originalFetch = globalThis.fetch;
  let received;

  try {
    globalThis.fetch = async () =>
      new Response(JSON.stringify({ code: 50001, message: 'AI 服务不可用', data: null }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
      });

    await postSSE(
      '/api/conversations/chat',
      {},
      {
        onError: (error) => {
          received = error;
        }
      }
    );

    assert.equal(received.code, 50001);
    assert.equal(received.message, 'AI 服务不可用');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

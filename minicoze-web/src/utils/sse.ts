// minicoze-web/src/utils/sse.ts
// 手写最小 SSE 解析（fetch + ReadableStream + TextDecoder）。
// 不使用 EventSource：它只支持 GET，无法携带请求体与自定义请求头，而流式对话必须是 POST。
// 不引入任何第三方 SSE 库。

import { TRACE_ID_HEADER, generateTraceId } from './trace';

/** SSE data 载荷统一结构，与后端 Result 对齐 */
export interface SsePayload<T = unknown> {
  code: number;
  message: string;
  data: T;
}

export interface SseHandlers {
  /** event: message */
  onMessage?: (data: unknown, payload: SsePayload) => void;
  /** event: done */
  onDone?: (payload: SsePayload) => void;
  /** event: error，或网络/解析异常 */
  onError?: (error: Error, payload?: SsePayload) => void;
}

interface SseFrame {
  event: string;
  data: string;
}

/** 解析单个事件帧：忽略空行与注释帧（心跳 `: ping`） */
function parseFrame(raw: string): SseFrame | null {
  let event = 'message';
  const dataLines: string[] = [];

  for (const line of raw.split(/\r?\n/)) {
    if (!line || line.startsWith(':')) continue;
    const index = line.indexOf(':');
    const field = index === -1 ? line : line.slice(0, index);
    const value = index === -1 ? '' : line.slice(index + 1).replace(/^ /, '');
    if (field === 'event') event = value;
    else if (field === 'data') dataLines.push(value);
  }

  if (dataLines.length === 0) return null;
  return { event, data: dataLines.join('\n') };
}

/**
 * POST + SSE 流式请求。
 * @param url 请求地址，如 `${API_BASE_URL}/conversations/chat`
 * @param body 请求体（JSON 序列化）
 * @param handlers 事件回调
 */
export async function postSSE(
  url: string,
  body: unknown,
  handlers: SseHandlers,
  init?: RequestInit
): Promise<void> {
  const { onMessage, onDone, onError } = handlers;

  const dispatch = (frame: SseFrame): void => {
    let payload: SsePayload;
    try {
      payload = JSON.parse(frame.data) as SsePayload;
    } catch {
      onError?.(new Error(`SSE data 不是合法 JSON：${frame.data}`));
      return;
    }
    if (frame.event === 'message') onMessage?.(payload.data, payload);
    else if (frame.event === 'done') onDone?.(payload);
    else if (frame.event === 'error') onError?.(new Error(payload.message || 'SSE error'), payload);
  };

  try {
    const { headers, ...rest } = init ?? {};
    const response = await fetch(url, {
      method: 'POST',
      ...rest,
      headers: {
        'Content-Type': 'application/json',
        Accept: 'text/event-stream',
        [TRACE_ID_HEADER]: generateTraceId(),
        ...(headers as Record<string, string> | undefined)
      },
      body: JSON.stringify(body ?? {})
    });

    if (!response.ok || !response.body) {
      // 🔴 2026-10-28 起业务失败可能带真 4xx/409（后端按 ErrorCode.httpStatus 逐条映射）。
      // 此时不进入 SSE，返回的是统一 JSON 信封（见 docs/24 §1.3），
      // 必须把 body 里的业务 message 捞出来，否则只剩「HTTP 404」这种无信息量的文案。
      let detail = `SSE 请求失败：HTTP ${response.status}`;
      try {
        const body = (await response.json()) as { code?: number; message?: string };
        if (body && typeof body.code === 'number' && body.message) {
          detail = body.message;
        }
      } catch {
        // body 不是 JSON（例如网关返回的 HTML 错误页），保留原文案
      }
      throw new Error(detail);
    }

    const reader = response.body.getReader();
    const decoder = new TextDecoder('utf-8');
    let buffer = '';

    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });

      let boundary = buffer.indexOf('\n\n');
      while (boundary !== -1) {
        dispatch(parseFrame(buffer.slice(0, boundary)) ?? { event: '', data: '' });
        buffer = buffer.slice(boundary + 2);
        boundary = buffer.indexOf('\n\n');
      }
    }

    // 流结束时处理残留帧
    const tail = parseFrame(buffer);
    if (tail) dispatch(tail);
  } catch (error) {
    onError?.(error instanceof Error ? error : new Error(String(error)));
  }
}

/**
 * 基于 EventSource 的 GET 封装示例。
 * 仅适用于 GET 场景；业务流式对话请使用 postSSE。
 * @returns 关闭连接的函数
 */
export function getSSE(url: string, handlers: SseHandlers): () => void {
  const source = new EventSource(url);

  const read = (event: Event): SsePayload => JSON.parse((event as MessageEvent).data) as SsePayload;

  source.addEventListener('message', (event) => {
    const payload = read(event);
    handlers.onMessage?.(payload.data, payload);
  });
  source.addEventListener('done', (event) => {
    handlers.onDone?.(read(event));
    source.close();
  });
  source.addEventListener('error', () => {
    handlers.onError?.(new Error('EventSource 连接异常'));
  });

  return () => source.close();
}

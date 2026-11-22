import type {
  Message,
  RunResponse,
  StreamHandler
} from './types.js';
import { MinicozeError } from './types.js';

export interface ClientOptions {
  timeoutMs?: number;
  maxRetries?: number;
}

const RETRYABLE_STATUS = new Set([429, 500, 502, 503, 504]);

/**
 * MiniCoze 开放平台 Node.js 客户端。
 *
 * 同步 run + 流式 stream，内置指数退避重试与 SSE 解析。
 * 与 Java / Python SDK 同口径：429 / 5xx 可重试，401 / 400 与业务码错误不重试。
 */
export class MinicozeClient {
  private readonly baseUrl: string;
  private readonly apiKey: string;
  private readonly timeoutMs: number;
  private readonly maxRetries: number;

  constructor(baseUrl: string, apiKey: string, options: ClientOptions = {}) {
    this.baseUrl = baseUrl.replace(/\/+$/, '');
    this.apiKey = apiKey;
    this.timeoutMs = options.timeoutMs ?? 120_000;
    this.maxRetries = options.maxRetries ?? 3;
  }

  /** 同步调用，等服务端聚合后一次返回 */
  async run(messages: Message[], agentId?: string): Promise<RunResponse> {
    const url = this.agentUrl(agentId, 'run');
    return this.requestRun(url, messages, 'application/json');
  }

  /** 流式调用，逐帧回调 */
  async stream(
    messages: Message[],
    handler: StreamHandler,
    agentId?: string
  ): Promise<void> {
    const url = this.agentUrl(agentId, 'stream');

    for (let attempt = 1; ; attempt++) {
      let response: Response;
      try {
        response = await fetch(url, {
          method: 'POST',
          headers: this.headers('text/event-stream'),
          body: JSON.stringify({ messages }),
          signal: AbortSignal.timeout(this.timeoutMs)
        });
      } catch (error) {
        if (attempt <= this.maxRetries) {
          await this.sleep(attempt);
          continue;
        }
        throw new MinicozeError(`网络异常：${(error as Error).message}`);
      }

      if (response.status !== 200) {
        const ex = await this.toError(response);
        if (!RETRYABLE_STATUS.has(response.status) || attempt > this.maxRetries) {
          throw ex;
        }
        await this.sleep(attempt);
        continue;
      }

      await this.consumeSse(response, handler);
      return;
    }
  }

  // ---------- 内部 ----------

  private async requestRun(
    url: string,
    messages: Message[],
    accept: string
  ): Promise<RunResponse> {
    for (let attempt = 1; ; attempt++) {
      let response: Response;
      try {
        response = await fetch(url, {
          method: 'POST',
          headers: this.headers(accept),
          body: JSON.stringify({ messages }),
          signal: AbortSignal.timeout(this.timeoutMs)
        });
      } catch (error) {
        if (attempt <= this.maxRetries) {
          await this.sleep(attempt);
          continue;
        }
        throw new MinicozeError(`网络异常：${(error as Error).message}`);
      }

      if (response.status !== 200) {
        const ex = await this.toError(response);
        if (!RETRYABLE_STATUS.has(response.status) || attempt > this.maxRetries) {
          throw ex;
        }
        await this.sleep(attempt);
        continue;
      }

      const payload = (await response.json()) as RunResponse;
      if (payload.code !== 0) {
        throw new MinicozeError(payload.message || '业务失败', {
          code: payload.code,
          traceId: payload.traceId
        });
      }
      return payload;
    }
  }

  private agentUrl(agentId: string | undefined, action: string): string {
    return agentId
      ? `${this.baseUrl}/v1/agents/${encodeURIComponent(agentId)}/${action}`
      : `${this.baseUrl}/v1/agents/${action}`;
  }

  private headers(accept: string): Record<string, string> {
    return {
      Authorization: `Bearer ${this.apiKey}`,
      'Content-Type': 'application/json',
      Accept: accept
    };
  }

  private async toError(response: Response): Promise<MinicozeError> {
    const text = await response.text();
    let code: number | undefined;
    let traceId: string | undefined;
    try {
      const payload = JSON.parse(text) as RunResponse;
      code = payload.code;
      traceId = payload.traceId;
    } catch {
      // 非 JSON 响应体
    }
    return new MinicozeError(text || `HTTP ${response.status}`, {
      code,
      httpStatus: response.status,
      traceId
    });
  }

  private async consumeSse(response: Response, handler: StreamHandler): Promise<void> {
    const reader = response.body?.getReader();
    if (!reader) {
      throw new MinicozeError('响应体为空');
    }
    const decoder = new TextDecoder('utf-8');
    let buffer = '';

    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });

      let boundary = buffer.indexOf('\n\n');
      while (boundary !== -1) {
        this.dispatch(buffer.slice(0, boundary), handler);
        buffer = buffer.slice(boundary + 2);
        boundary = buffer.indexOf('\n\n');
      }
    }
    if (buffer.trim()) {
      this.dispatch(buffer, handler);
    }
  }

  private dispatch(raw: string, handler: StreamHandler): void {
    let event = 'message';
    const dataLines: string[] = [];
    for (const line of raw.split(/\r?\n/)) {
      if (!line || line.startsWith(':')) continue;
      if (line.startsWith('event:')) {
        event = line.slice(6).trim();
      } else if (line.startsWith('data:')) {
        dataLines.push(line.slice(5).replace(/^ /, ''));
      }
    }
    if (dataLines.length === 0) return;

    let data: Record<string, unknown> = {};
    try {
      data = JSON.parse(dataLines.join('\n'));
    } catch {
      // 非法 JSON 交给 onError 兜底
    }

    const fn = (handler as unknown as Record<string, ((d: Record<string, unknown>) => void) | undefined>)[`on${capitalize(event)}`];
    fn?.(data);
  }

  private sleep(attempt: number): Promise<void> {
    const delay = Math.min(500 * 2 ** (attempt - 1), 8000);
    return new Promise((resolve) => setTimeout(resolve, delay));
  }
}

function capitalize(s: string): string {
  return s.charAt(0).toUpperCase() + s.slice(1);
}

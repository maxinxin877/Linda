// minicoze-web/src/utils/apiDebug.ts
// 平台内原生的 HTTP 请求调试工具。
//
// 为什么不用现成的 postAgentSSE：那个是「智能体调用」专用，方法写死 POST、
// 请求头写死 Authorization/Accept、只认 JSON 与 SSE。调试器要能发任意方法、
// 任意路径、任意头，才能覆盖 401/429/502 这些错误分支。
//
// SSE 解析为什么不能直接复用 utils/sse.ts：那套假设 message/done/error 事件名
// 与双层信封，而核心 D 发的是 start/token/tool_call 等事件，载荷是扁平对象，
// 强行复用会静默丢帧。这里按 SSE 规范原样解析并保留原文。

export interface DebugHeader {
  key: string;
  value: string;
  /** 关掉这一行而不删掉 */
  enabled: boolean;
}

export interface DebugFrame {
  event: string;
  data: string;
}

export interface DebugResult {
  /** HTTP 状态码；网络层失败为 0 */
  status: number;
  statusText: string;
  durationMs: number;
  /** 响应头（小写键名） */
  headers: Record<string, string>;
  /** 响应体原文 */
  body: string;
  /** body 是合法 JSON 时解析出来的值 */
  json?: unknown;
  /** 响应是 SSE 时逐帧拆出来的内容 */
  frames: DebugFrame[];
  /** 网络层错误信息（DNS 失败、CORS 被拦等） */
  error?: string;
}

/**
 * 解析一个 SSE 事件块。
 *
 * 按 SSE 规范：字段名与值之间是「冒号 + 可选一个空格」；
 * 以冒号开头的行是注释（心跳帧），丢弃。
 */
function parseFrame(raw: string): DebugFrame | null {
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
 * 发一个 HTTP 请求并把结果完整带回来。
 *
 * 不抛异常：网络层失败也包成结果返回，调试器要看到失败原因而不是白屏。
 */
export async function sendDebugRequest(options: {
  method: string;
  url: string;
  headers: DebugHeader[];
  body?: string;
  signal?: AbortSignal;
}): Promise<DebugResult> {
  const { method, url, headers, body, signal } = options;
  const startedAt = performance.now();

  const requestHeaders: Record<string, string> = {};
  for (const h of headers) {
    if (!h.enabled || !h.key.trim()) continue;
    requestHeaders[h.key.trim()] = h.value;
  }

  try {
    const verb = method.toUpperCase();
    const hasBody = verb !== 'GET' && verb !== 'HEAD';
    const response = await fetch(url, {
      method: verb,
      headers: requestHeaders,
      body: hasBody && body ? body : undefined,
      signal
    });

    const responseHeaders: Record<string, string> = {};
    response.headers.forEach((value, key) => {
      responseHeaders[key] = value;
    });

    const contentType = response.headers.get('content-type') ?? '';
    const frames: DebugFrame[] = [];
    let text = '';

    if (contentType.includes('text/event-stream')) {
      // 流式：逐块读，边读边拆帧
      if (response.body) {
        const reader = response.body.getReader();
        const decoder = new TextDecoder('utf-8');
        let buffer = '';
        for (;;) {
          const { done, value } = await reader.read();
          if (done) break;
          buffer += decoder.decode(value, { stream: true });
          let boundary = buffer.indexOf('\n\n');
          while (boundary !== -1) {
            const frame = parseFrame(buffer.slice(0, boundary));
            if (frame) frames.push(frame);
            buffer = buffer.slice(boundary + 2);
            boundary = buffer.indexOf('\n\n');
          }
        }
        const tail = parseFrame(buffer);
        if (tail) frames.push(tail);
        text = frames.map((f) => `event: ${f.event}\ndata: ${f.data}`).join('\n\n');
      }
    } else {
      text = await response.text();
    }

    let json: unknown;
    const trimmed = text.trim();
    if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
      try {
        json = JSON.parse(trimmed);
      } catch {
        // 不是合法 JSON 就只给原文，不报错
      }
    }

    return {
      status: response.status,
      statusText: response.statusText,
      durationMs: Math.round(performance.now() - startedAt),
      headers: responseHeaders,
      body: text,
      json,
      frames
    };
  } catch (error) {
    return {
      status: 0,
      statusText: '请求失败',
      durationMs: Math.round(performance.now() - startedAt),
      headers: {},
      body: '',
      frames: [],
      error: error instanceof Error ? error.message : String(error)
    };
  }
}

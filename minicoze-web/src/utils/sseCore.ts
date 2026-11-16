// minicoze-web/src/utils/sseCore.ts
//
// SSE 字节流内核：帧切分 + 行解析 + 读流循环。
//
// 为什么单独抽出来：`sse.ts`（JWT 域，双层信封）与 `agentSse.ts`（API Key 域，
// 扁平载荷）协议不同，但**下游那层字节解析完全一样**。此前两边各写一份，
// 已经出现了真实的差异 bug：
//   - sse.ts 的边界判定认 `\r\n\r\n` / `\n\n` / `\r\r`，
//   - agentSse.ts 只认 `\n\n`，遇到 `\r\n\r\n` 分帧的服务端会把两帧粘成一帧。
// 同一份字节流，能不能正确分帧不该取决于调用方走哪个域的接口。
//
// 本文件只负责「把字节变成帧」，不含任何协议语义（事件类型、信封结构、
// 错误形态都留给调用方）。协议差异留在各自文件里，这才是正确的切分。

/** 一个 SSE 事件块。`data` 为未解析的原文（多行 data 已用 \n 连接）。 */
export interface SseRawFrame {
  event: string;
  data: string;
}

/** 注释帧（心跳 `:heartbeat`）与空块返回 null，调用方应直接忽略。 */
export function parseSseFrame(raw: string): SseRawFrame | null {
  let event = 'message';
  const dataLines: string[] = [];

  // 三种换行都要认：服务端可能用 LF、CRLF，个别代理会规整成 CR。
  for (const line of raw.split(/\r\n|\r|\n/)) {
    // 冒号开头是注释（含心跳）；空行在切帧时已被消耗，这里出现也跳过。
    if (!line || line.startsWith(':')) continue;

    const separator = line.indexOf(':');
    const field = separator === -1 ? line : line.slice(0, separator);
    // 规范允许冒号后跟一个可选空格，且只吃掉一个空格。
    const value = separator === -1 ? '' : line.slice(separator + 1).replace(/^ /, '');

    if (field === 'event') event = value;
    else if (field === 'data') dataLines.push(value);
  }

  // 没有任何 data 行 = 空块或纯 event 行，不构成业务帧。
  return dataLines.length > 0 ? { event, data: dataLines.join('\n') } : null;
}

/** 找下一个帧边界，`length` 用于连同样式后的分隔符一起跳过。 */
export function findSseFrameBoundary(buffer: string): { index: number; length: number } | null {
  const match = /\r\n\r\n|\n\n|\r\r/.exec(buffer);
  return match === null ? null : { index: match.index, length: match[0].length };
}

export interface ConsumeSseOptions {
  /** 取消信号；每轮读取前检查一次 */
  signal?: AbortSignal | undefined;
  /**
   * 处理一帧，返回 true 表示「本轮已终结，不必再读」。
   * 调用方在收到 done / error 帧时返回 true。
   */
  onFrame: (frame: SseRawFrame) => boolean;
  /** 流结束或取消时抛出的异常构造器；默认 new DOMException(..., 'AbortError') */
  makeAbortError?: () => Error;
}

function defaultAbortError(): Error {
  return new DOMException('请求已取消', 'AbortError');
}

/**
 * 读 ReadableStream 并逐帧回调。
 *
 * 用 TextDecoder 的 stream 模式解码：一个多字节汉字可能被切在两个 chunk 里，
 * 非流式解码会在边界处产生替换字符（用户看到乱码方块）。
 */
export async function consumeSseStream(
  stream: ReadableStream<Uint8Array>,
  options: ConsumeSseOptions
): Promise<void> {
  const { signal, onFrame } = options;
  const makeAbortError = options.makeAbortError ?? defaultAbortError;

  const reader = stream.getReader();
  const decoder = new TextDecoder('utf-8');
  let buffer = '';
  let terminal = false;

  try {
    while (!terminal) {
      if (signal?.aborted) throw makeAbortError();

      const { done, value } = await reader.read();

      if (done) {
        // 残留字节也要解出来：最后一帧可能没有结尾空行。
        buffer += decoder.decode();

        if (buffer.trim()) {
          const tail = parseSseFrame(buffer);
          if (tail) onFrame(tail);
        }
        break;
      }

      buffer += decoder.decode(value, { stream: true });

      for (;;) {
        const boundary = findSseFrameBoundary(buffer);
        if (!boundary) break;

        const rawFrame = buffer.slice(0, boundary.index);
        buffer = buffer.slice(boundary.index + boundary.length);

        const frame = parseSseFrame(rawFrame);
        if (frame && onFrame(frame)) {
          terminal = true;
          break;
        }
      }
    }
  } finally {
    // 提前退出（done/error 帧后 break）时流还开着，必须取消，
    // 否则连接会一直挂到服务端超时，并发多了会耗尽浏览器连接池。
    try {
      await reader.cancel();
    } catch {
      // 流可能已被对端关闭，取消失败无需处理。
    }
    reader.releaseLock();
  }
}

// minicoze-web/src/utils/agentSse.ts
// 核心 D（/v1/agents/**）专用 SSE 解析。
//
// 为什么不能直接复用 utils/sse.ts：两者**协议**不同，强行复用会静默丢帧。
//   ① 事件名：D 发 start / token / tool_call / tool_result / reference / done / error，
//      不是 sse.ts 假设的 message / done / error
//   ② 载荷：D 的 data 是扁平对象（token 帧就是 {"delta":"你"}），
//      不是 sse.ts 假设的双层信封 {code,message,data}
//   ③ 失败形态：401/429/502 返回 JSON；40000（参数错误）甚至是 HTTP 200 + JSON，
//      只看 response.ok 会把它当成一条正常的空流
//
// 但字节层（分帧 / 解码 / 取消）没有协议差异，统一走 utils/sseCore。
// 此前两边各写一份，agentSse 少了 `\r\n\r\n` 边界，遇到 CRLF 分帧的
// 中间层（网关、代理）会把相邻两帧粘成一帧、只认第一帧的事件名。

import { consumeSseStream, type SseRawFrame } from './sseCore';

export interface AgentSseFrame {
  event: string;
  /** 扁平载荷；不是合法 JSON 时退化为 { raw: 原文 } */
  data: Record<string, unknown>;
}

export interface AgentErrorDetail {
  /** HTTP 状态码；网络层失败为 0 */
  httpStatus: number;
  /** 业务码，如 40000 / 40101 / 42900 / 50201 */
  code?: number;
  message: string;
  traceId?: string;
}

export interface AgentSseHandlers {
  /** 收到任意业务帧 */
  onFrame?: (frame: AgentSseFrame) => void;
  /** 收到 done 帧（正常收尾） */
  onDone?: (frame: AgentSseFrame) => void;
  /** 连接失败 / 非 SSE 响应 / 流内 error 帧 */
  onError?: (detail: AgentErrorDetail) => void;
}

/** 原始帧 → 扁平载荷；不是合法 JSON 时退化为 { raw: 原文 } */
function toAgentFrame(frame: SseRawFrame): AgentSseFrame {
  let data: Record<string, unknown>;
  try {
    const parsed: unknown = JSON.parse(frame.data);
    data =
      parsed !== null && typeof parsed === 'object'
        ? (parsed as Record<string, unknown>)
        : { value: parsed };
  } catch {
    data = { raw: frame.data };
  }
  return { event: frame.event, data };
}

/** 非 SSE 响应体 → 统一的错误详情（D 侧错误体是 {code,message,traceId}） */
function toErrorDetail(httpStatus: number, body: string, contentType: string): AgentErrorDetail {
  const trimmed = body.trim();
  if (contentType.includes('json') || trimmed.startsWith('{')) {
    try {
      const parsed = JSON.parse(trimmed) as {
        code?: number;
        message?: string;
        traceId?: string;
      };
      return {
        httpStatus,
        code: parsed.code,
        message: parsed.message ?? `HTTP ${httpStatus}`,
        traceId: parsed.traceId
      };
    } catch {
      // body 不是 JSON，走下面的兜底
    }
  }
  return { httpStatus, message: trimmed || `HTTP ${httpStatus}` };
}

/**
 * 带 API Key 的流式调用。
 *
 * @param url     完整地址，见 `agentStreamUrl()`
 * @param body    请求体 `{ messages: [...] }`
 * @param apiKey  明文 Key（`sk-` 开头），调用方负责来源与保存
 * @param handlers 帧 / 结束 / 失败回调
 */
export async function postAgentSSE(
  url: string,
  body: unknown,
  apiKey: string,
  handlers: AgentSseHandlers
): Promise<void> {
  const { onFrame, onDone, onError } = handlers;

  try {
    const response = await fetch(url, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'text/event-stream',
        Authorization: `Bearer ${apiKey}`
      },
      body: JSON.stringify(body ?? {})
    });

    const contentType = response.headers.get('content-type') ?? '';

    // 🔴 两个条件都要判：40000 是 HTTP 200 + application/json，
    //    只看 !response.ok 会把它当成一条「没有内容的正常流」
    if (!response.ok || !contentType.includes('text/event-stream')) {
      const text = await response.text();
      onError?.(toErrorDetail(response.status, text, contentType));
      return;
    }

    if (!response.body) {
      onError?.({ httpStatus: response.status, message: '响应体为空' });
      return;
    }

    await consumeSseStream(response.body, {
      onFrame: (raw) => {
        const frame = toAgentFrame(raw);
        onFrame?.(frame);
        if (frame.event === 'done') onDone?.(frame);
        // 不提前终结：D 侧流控由服务端决定，收到 done 后仍需读尽残留字节，
        // 让内核走正常的 cancel 收尾，避免连接悬挂。
        return false;
      }
    });
  } catch (error) {
    onError?.({
      httpStatus: 0,
      message: error instanceof Error ? error.message : String(error)
    });
  }
}

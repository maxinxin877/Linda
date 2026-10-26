// minicoze-web/src/utils/trace.ts
// 全链路追踪 ID：每次请求生成一个 UUIDv7，通过 X-Trace-Id 请求头传递。

/** 请求头名称，后端按这个名字读取 */
export const TRACE_ID_HEADER = 'X-Trace-Id';

/**
 * 生成一个 UUIDv7（RFC 9562）。
 *
 * 格式：xxxxxxxx-xxxx-7xxx-yxxx-xxxxxxxxxxxx（36 字符，含连字符）
 *  - 前 48 位：毫秒级 Unix 时间戳，保证按时间递增
 *  - version = 7（第 13 位固定为 '7'）
 *  - variant = 10xx（第 17 位固定为 '8'、'9'、'a' 或 'b'）
 *  - 剩余 74 位：密码学安全随机数
 *
 * 同一毫秒内两个 UUID 的排序由随机部分决定，但时间戳前缀已保证整体有序。
 */
export function generateTraceId(): string {
  const bytes = new Uint8Array(16);

  if (typeof crypto !== 'undefined' && crypto.getRandomValues) {
    crypto.getRandomValues(bytes);
  } else {
    for (let i = 0; i < 16; i++) {
      bytes[i] = Math.floor(Math.random() * 256);
    }
  }

  const ts = Date.now();

  // byte 0-5: 48-bit 毫秒时间戳（大端）
  bytes[0] = (ts / 2 ** 40) & 0xff;
  bytes[1] = (ts / 2 ** 32) & 0xff;
  bytes[2] = (ts / 2 ** 24) & 0xff;
  bytes[3] = (ts / 2 ** 16) & 0xff;
  bytes[4] = (ts / 2 ** 8) & 0xff;
  bytes[5] = ts & 0xff;

  // byte 6: 高 4 位 = version 7 (0111)，低 4 位保持随机
  bytes[6] = (bytes[6] & 0x0f) | 0x70;
  // byte 8: 高 2 位 = variant 10，低 6 位保持随机
  bytes[8] = (bytes[8] & 0x3f) | 0x80;

  const h = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20, 32)}`;
}

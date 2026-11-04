// minicoze-web/src/utils/truncateText.ts

/**
 * 工具执行结果可能很大（`data` 是后端给的任意 JsonNode，需求里也明确要求「结果截断」），
 * 直接把原文塞进 <pre> 会把弹窗撑爆。这两个函数只负责「变成一段可展示的文本 + 截断」，
 * 不关心怎么渲染，所以放 utils 而不是组件里。
 */

/**
 * 把任意值转成可展示的文本。
 * - 字符串原样返回：套上 JSON.stringify 的引号和转义，读起来全是 `\"`，反而更难懂。
 * - undefined 单独处理：`JSON.stringify(undefined)` 返回的是 undefined 本身而不是字符串。
 * - 序列化抛错时兜底到 String()：BigInt、循环引用这类值不该把整个结果面板带崩。
 */
export function safeStringify(value: unknown, space?: number): string {
  if (typeof value === 'string') return value;
  if (value === undefined) return 'undefined';
  try {
    return JSON.stringify(value, null, space) ?? String(value);
  } catch {
    return String(value);
  }
}

export interface TruncatedText {
  /** 截断后的文本；未截断时等于原文 */
  text: string;
  truncated: boolean;
  /** 原文总长度，用于「展开全部（还有 N 字符）」 */
  total: number;
  /** 被省略的字符数 */
  omitted: number;
}

/** 按 max 个字符硬切。不做「找最近的换行」之类的美化：结果原文比对齐更重要，切在行中也照常显示 */
export function truncateText(value: string, max: number): TruncatedText {
  if (value.length <= max) {
    return { text: value, truncated: false, total: value.length, omitted: 0 };
  }
  return {
    text: value.slice(0, max),
    truncated: true,
    total: value.length,
    omitted: value.length - max
  };
}

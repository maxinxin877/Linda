import { Typography } from 'antd';

const { Text } = Typography;

interface JsonBlockProps {
  value: unknown;
  /** 为空时的提示语，不同上下文想说的话不一样 */
  emptyText?: string;
  maxHeight?: number;
}

/**
 * JSON 展示块。
 *
 * 兼容两种形态：对象（正常 jsonb）与字符串（写入方把 JSON 又序列化了一层，
 * 落库成 jsonb 字符串）。后端已对 workflow_run_node 做过归一化，
 * 这里再兜一层是因为历史数据与其它写入点未必都规整，前端不该因此把整页打成 [object Object]。
 *
 * 用 pre 而不是 pretty 组件：工具入参出参常常是超长 JSON，
 * 保留原始缩进比加折叠交互更有用，且不需要额外依赖。
 */
export default function JsonBlock({ value, emptyText = '无', maxHeight = 320 }: JsonBlockProps) {
  if (value == null || value === '') {
    return <Text type="secondary">{emptyText}</Text>;
  }

  let display = value;
  if (typeof value === 'string') {
    // 二次编码的 JSON 字符串：能解析就展示成结构化内容，解析不了按纯文本原样展示
    try {
      display = JSON.parse(value);
    } catch {
      return (
        <pre style={preStyle(maxHeight, false)}>{value}</pre>
      );
    }
  }

  if (typeof display === 'string') {
    return <pre style={preStyle(maxHeight, true)}>{display}</pre>;
  }

  let text: string;
  try {
    text = JSON.stringify(display, null, 2);
  } catch {
    text = String(display);
  }
  return <pre style={preStyle(maxHeight, false)}>{text}</pre>;
}

function preStyle(maxHeight: number, plainText: boolean): React.CSSProperties {
  return {
    margin: 0,
    maxHeight,
    overflow: 'auto',
    padding: plainText ? '8px 12px' : 12,
    background: '#fafafa',
    border: '1px solid #f0f0f0',
    borderRadius: 8,
    fontSize: 12,
    lineHeight: 1.6,
    fontFamily: "ui-monospace, SFMono-Regular, Menlo, Consolas, 'Liberation Mono', monospace",
    whiteSpace: plainText ? 'pre-wrap' : 'pre',
    wordBreak: plainText ? 'break-word' : 'normal',
  };
}
import { Tooltip } from 'antd';
import type { CSSProperties } from 'react';

export type ConversationTurnNavItem = {
  id: string;
  preview: string;
};

type ConversationTurnNavProps = {
  items: ConversationTurnNavItem[];
  activeIndex: number;
  onSelect: (id: string) => void;
};

/** 问题预览：折叠空白后按 Unicode 码点截前 10 个字符，避免把 Emoji 劈成半个 */
export function getQuestionPreview(content: string): string {
  const normalized = content.replace(/\s+/g, ' ').trim();
  const chars = Array.from(normalized);

  if (chars.length === 0) return '空白消息';
  if (chars.length <= 10) return normalized;

  return `${chars.slice(0, 10).join('')}……`;
}

/*
 * 横条总高超过主区域可用高度 55% 时按比例压缩：先收间距到 2px，
 * 仍放不下再把 4px 压到 3px。这里按视口高度估算可用高度，
 * 避免读 DOM 造成布局抖动。
 */
function resolveItemMetrics(count: number): { gap: number; height: number } {
  const available = (typeof window === 'undefined' ? 900 : window.innerHeight) * 0.55;
  const needed = count * 4 + Math.max(0, count - 1) * 6;
  if (count < 2 || needed <= available) return { gap: 6, height: 4 };

  const gap = (available - count * 4) / (count - 1);
  if (gap >= 2) return { gap, height: 4 };

  const height = Math.max(3, (available - (count - 1) * 2) / count);
  return { gap: 2, height: Math.min(4, height) };
}

export default function ConversationTurnNav({
  items,
  activeIndex,
  onSelect,
}: ConversationTurnNavProps) {
  if (items.length === 0) return null;

  const { gap, height } = resolveItemMetrics(items.length);
  const style = {
    gap: `${gap}px`,
    '--chat-turn-nav-item-height': `${height}px`,
  } as CSSProperties;

  return (
    <nav className="chat-turn-nav" style={style} aria-label="对话脉络导航">
      {items.map((item, index) => (
        <Tooltip
          key={item.id}
          placement="right"
          title={item.preview}
          mouseEnterDelay={0.15}
          mouseLeaveDelay={0.1}
        >
          <button
            type="button"
            className={`chat-turn-nav__item${index === activeIndex ? ' is-active' : ''}`}
            aria-label={`第 ${index + 1} 条问题：${item.preview}`}
            aria-current={index === activeIndex ? 'true' : undefined}
            onClick={() => onSelect(item.id)}
          />
        </Tooltip>
      ))}
    </nav>
  );
}

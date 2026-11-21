import { Button, Empty, Spin } from 'antd';
import {
  DeleteOutlined,
  HistoryOutlined,
  InboxOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined
} from '@ant-design/icons';
import { useMemo } from 'react';
import type { ConversationSummary } from '../api/conversations';

type ConversationHistoryProps = {
  conversations: ConversationSummary[];
  selectedId: string | null;
  collapsed: boolean;
  loading: boolean;
  loadingMore: boolean;
  loadingConversationId: string | null;
  hasMore: boolean;
  error: string | null;
  onToggle: () => void;
  onSelect: (conversation: ConversationSummary) => void;
  onArchive: (conversation: ConversationSummary) => void;
  onDelete: (conversation: ConversationSummary) => void;
  onLoadMore: () => void;
  onRetry: () => void;
};

const updatedAtFormatter = new Intl.DateTimeFormat('zh-CN', {
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit'
});

function formatUpdatedAt(value: string): string {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : updatedAtFormatter.format(date);
}

/** 分组标签，按显示顺序排列 */
const GROUP_LABELS = ['今天', '昨天', '更早'] as const;

type ConversationGroup = {
  label: (typeof GROUP_LABELS)[number];
  items: ConversationSummary[];
};

/**
 * 取某个时间点「本地日期」的零时。
 *
 * 必须走本地日期而不是 UTC：用的是 setHours(0,0,0,0)，它作用于本地时区。
 * 直接和 toISOString() 切出来的日期比较，在东八区会把早上 8 点前归到前一天。
 */
function startOfLocalDay(date: Date): number {
  const copy = new Date(date);
  copy.setHours(0, 0, 0, 0);
  return copy.getTime();
}

/** 把会话按今天 / 昨天 / 更早分组；空组不返回 */
function groupConversations(conversations: ConversationSummary[]): ConversationGroup[] {
  const todayStart = startOfLocalDay(new Date());
  // 用日期差值而不是 24 小时窗口：昨天 23:00 到今天 01:00 只隔 2 小时，
  // 但它确实跨了两个日期，必须落到两组里
  const yesterdayStart = todayStart - 24 * 60 * 60 * 1000;

    const buckets: Record<string, ConversationSummary[]> = { 今天: [], 昨天: [], 更早: [] };

  for (const conversation of conversations) {
    const time = new Date(conversation.updatedAt).getTime();
    if (Number.isNaN(time)) {
      // 时间无法解析时归到「更早」而不是丢弃：丢掉等于让会话从列表里消失
      buckets['更早'].push(conversation);
      continue;
    }
    const day = startOfLocalDay(new Date(time));
    if (day >= todayStart) {
      buckets['今天'].push(conversation);
    } else if (day >= yesterdayStart) {
      buckets['昨天'].push(conversation);
    } else {
      buckets['更早'].push(conversation);
    }
  }

  return GROUP_LABELS
    .map((label) => ({ label, items: buckets[label] }))
    // 空组不渲染：否则「昨天」没有任何会话时也会出现一个孤零零的标题
    .filter((group) => group.items.length > 0);
}

export default function ConversationHistory({
  conversations,
  selectedId,
  collapsed,
  loading,
  loadingMore,
  loadingConversationId,
  hasMore,
  error,
  onToggle,
  onSelect,
  onArchive,
  onDelete,
  onLoadMore,
  onRetry
}: ConversationHistoryProps) {
  /*
    useMemo 必须放在所有 return 之前。

     collapsed 分支在上面就 return 了，如果 useMemo 写在那之后，
     hooks 调用顺序会随折叠状态变化 —— React 会直接报
     "Rendered fewer hooks than expected"。
  */
  const groups = useMemo(() => groupConversations(conversations), [conversations]);

  if (collapsed) {
    return (
      <aside className="conversation-history conversation-history--collapsed" aria-label="对话历史">
        <Button
          type="text"
          className="conversation-history__toggle"
          icon={<MenuUnfoldOutlined />}
          aria-label="展开对话历史"
          onClick={onToggle}
        />
      </aside>
    );
  }

  return (
    <aside className="conversation-history" aria-label="对话历史">
      <div className="conversation-history__header">
        <div className="conversation-history__title">
          <HistoryOutlined />
          <span>对话历史</span>
        </div>
        <Button
          type="text"
          className="conversation-history__toggle"
          icon={<MenuFoldOutlined />}
          aria-label="收起对话历史"
          onClick={onToggle}
        />
      </div>

      <div className="conversation-history__body">
        {loading ? (
          <div className="conversation-history__state">
            <Spin size="small" />
            <span>正在加载...</span>
          </div>
        ) : error ? (
          <div className="conversation-history__state">
            <span>对话历史加载失败</span>
            <Button size="small" onClick={onRetry}>
              重试
            </Button>
          </div>
        ) : conversations.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无对话历史" />
        ) : (
          <>
            <div className="conversation-history__list">
              {groups.map((group) => (
                <div key={group.label} className="conversation-history__group">
                  {/*
                    组标题 sticky 在滚动容器顶部。role="presentation" 是因为
                    它只是视觉分隔，不构成列表语义的一部分，读屏不该读出它。
                  */}
                  <div className="conversation-history__group-label" role="presentation">
                    {group.label}
                  </div>

                  {group.items.map((conversation) => {
                    const selected = conversation.id === selectedId;
                    const itemLoading = conversation.id === loadingConversationId;

                    return (
                      <div
                        key={conversation.id}
                        className={`conversation-history__item ${
                          selected ? 'conversation-history__item--selected' : ''
                        }`}
                      >
                        <button
                          type="button"
                          className="conversation-history__item-open"
                          aria-pressed={selected}
                          onClick={() => onSelect(conversation)}
                        >
                          <span className="conversation-history__item-title">
                            {conversation.title || '未命名对话'}
                          </span>
                          {/*
                            时间戳默认隐藏，hover / focus-within 时才浮现在标题右侧。
                            正在加载消息时优先显示加载态 —— 那是用户更要紧的信息。
                          */}
                          <span className="conversation-history__item-time">
                            {itemLoading ? '正在加载消息...' : formatUpdatedAt(conversation.updatedAt)}
                          </span>
                        </button>
                        <Button
                          type="text"
                          className="conversation-history__archive"
                          icon={<InboxOutlined />}
                          aria-label="归档会话"
                          title="归档会话"
                          onClick={(event) => {
                            event.stopPropagation();
                            onArchive(conversation);
                          }}
                        />
                        <Button
                          type="text"
                          className="conversation-history__delete"
                          icon={<DeleteOutlined />}
                          aria-label="删除会话"
                          title="删除会话"
                          onClick={(event) => {
                            event.stopPropagation();
                            onDelete(conversation);
                          }}
                        />
                      </div>
                    );
                  })}
                </div>
              ))}
            </div>

            {hasMore && (
              <Button
                type="text"
                block
                className="conversation-history__more"
                loading={loadingMore}
                onClick={onLoadMore}
              >
                加载更多
              </Button>
            )}
          </>
        )}
      </div>
    </aside>
  );
}

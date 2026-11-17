import { Button, Empty, Spin } from 'antd';
import {
  DeleteOutlined,
  HistoryOutlined,
  InboxOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined
} from '@ant-design/icons';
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
              {conversations.map((conversation) => {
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

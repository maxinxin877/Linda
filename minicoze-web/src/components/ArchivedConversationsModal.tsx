import { useCallback, useEffect, useState } from 'react';
import { InboxOutlined, UndoOutlined } from '@ant-design/icons';
import { Alert, Button, Modal, Spin } from 'antd';
import {
  getArchivedConversations,
  unarchiveConversation,
  type ConversationSummary
} from '../api/conversations';
import { errorTextOf } from '../utils/errorType';
import { message } from '../utils/message';

interface ArchivedConversationsModalProps {
  open: boolean;
  agentId: string | null;
  onClose: () => void;
  /** 取消归档成功后的刷新入口，列表契约接入后使用 */
  onChanged?: () => void;
}

/**
 * 归档会话弹窗，与回收站共用视觉规范，但状态和接口完全独立。
 */
export default function ArchivedConversationsModal({
  open,
  agentId,
  onClose,
  onChanged
}: ArchivedConversationsModalProps) {
  const [items, setItems] = useState<ConversationSummary[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [restoringId, setRestoringId] = useState<string | null>(null);

  const load = useCallback(async (): Promise<void> => {
    if (!agentId) {
      setError('请先选择智能体后再查看归档会话');
      return;
    }

    setLoading(true);
    setError(null);

    try {
      const page = await getArchivedConversations({ agentId, page: 1, size: 100 });
      setItems(page.list ?? []);
    } catch (requestError) {
      setError(errorTextOf(requestError, '归档列表加载失败'));
    } finally {
      setLoading(false);
    }
  }, [agentId]);

  useEffect(() => {
    if (open) void load();
  }, [open, load]);

  const unarchive = async (item: ConversationSummary): Promise<void> => {
    setRestoringId(item.id);
    try {
      await unarchiveConversation(item.id);
      setItems((current) => current.filter((row) => row.id !== item.id));
      message.success('已取消归档');
      onChanged?.();
    } catch (requestError) {
      message.error(errorTextOf(requestError, '取消归档失败'));
    } finally {
      setRestoringId(null);
    }
  };

  return (
    <Modal
      open={open}
      title="归档会话"
      centered
      width={560}
      footer={null}
      closable
      maskClosable
      keyboard
      className="recycle-bin-modal archive-modal"
      onCancel={onClose}
    >
      <p className="recycle-bin-modal__description">
        归档会话与回收站相互独立；取消归档后会话会回到正常会话列表。
      </p>

      {loading ? (
        <div className="recycle-bin-modal__state">
          <Spin />
          <span>正在加载归档会话...</span>
        </div>
      ) : error ? (
        <div className="recycle-bin-modal__state recycle-bin-modal__state--error">
          <Alert
            type="error"
            showIcon
            message="归档列表加载失败"
            description={error}
          />
          <Button size="small" onClick={() => void load()}>
            重试
          </Button>
        </div>
      ) : items.length === 0 ? (
        <div className="recycle-bin-modal__list">
          <div className="recycle-bin-modal__empty">
            <span className="recycle-bin-modal__empty-icon" aria-hidden="true">
              <InboxOutlined />
            </span>
            <strong>暂无归档会话</strong>
            <p>归档列表为空时，会话仍保留在正常列表中。</p>
          </div>
        </div>
      ) : (
        <div className="recycle-bin-modal__list">
          {items.map((item) => (
            <div key={item.id} className="recycle-bin-modal__item">
              <div className="recycle-bin-modal__item-main">
                <span className="recycle-bin-modal__item-title" title={item.title ?? '未命名会话'}>
                  {item.title || '未命名会话'}
                </span>
                <span className="recycle-bin-modal__item-meta">归档会话</span>
              </div>
              <Button
                size="small"
                className="recycle-bin-modal__restore"
                icon={<UndoOutlined />}
                disabled={restoringId === item.id}
                onClick={() => void unarchive(item)}
              >
                {restoringId === item.id ? '处理中' : '取消归档'}
              </Button>
            </div>
          ))}
        </div>
      )}
    </Modal>
  );
}

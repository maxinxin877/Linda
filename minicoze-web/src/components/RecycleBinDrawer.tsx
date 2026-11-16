import { useCallback, useEffect, useState } from 'react';
import { DeleteOutlined, UndoOutlined } from '@ant-design/icons';
import { Alert, Button, Modal, Spin } from 'antd';
import {
  getRecycleBin,
  restoreConversation,
  type RecycleBinItem
} from '../api/conversations';
import { errorTextOf } from '../utils/errorType';
import { message } from '../utils/message';

interface RecycleBinDrawerProps {
  open: boolean;
  onClose: () => void;
  /** 列表接口接入后，恢复成功时通知外层刷新正常会话列表 */
  onRestored?: () => void;
}

/**
 * 对话页回收站弹窗。
 */
export default function RecycleBinDrawer({
  open,
  onClose,
  onRestored
}: RecycleBinDrawerProps) {
  const [items, setItems] = useState<RecycleBinItem[]>([]);
  const [retentionDays, setRetentionDays] = useState(30);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [restoringId, setRestoringId] = useState<string | null>(null);

  const load = useCallback(async (): Promise<void> => {
    setLoading(true);
    setError(null);

    try {
      const page = await getRecycleBin({ page: 1, size: 100 });
      setItems(page.list ?? []);
      setRetentionDays(page.retentionDays ?? 30);
    } catch (requestError) {
      setError(errorTextOf(requestError, '回收站加载失败'));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (open) void load();
  }, [open, load]);

  const restore = async (item: RecycleBinItem): Promise<void> => {
    setRestoringId(item.id);
    try {
      await restoreConversation(item.id);
      setItems((current) => current.filter((row) => row.id !== item.id));
      message.success('会话已恢复');
      onRestored?.();
    } catch (requestError) {
      message.error(errorTextOf(requestError, '恢复失败'));
    } finally {
      setRestoringId(null);
    }
  };

  return (
    <Modal
      open={open}
      title="回收站"
      centered
      width={560}
      footer={null}
      closable
      maskClosable
      keyboard
      className="recycle-bin-modal"
      onCancel={onClose}
    >
      <p className="recycle-bin-modal__description">
        删除的会话会保留 {retentionDays} 天，期间可以恢复；到期后的永久清理由后端负责。
      </p>

      {loading ? (
        <div className="recycle-bin-modal__state">
          <Spin />
          <span>正在加载回收站...</span>
        </div>
      ) : error ? (
        <div className="recycle-bin-modal__state recycle-bin-modal__state--error">
          <Alert
            type="error"
            showIcon
            message="回收站加载失败"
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
              <DeleteOutlined />
            </span>
            <strong>回收站还是空的</strong>
            <p>删除的会话会暂时保存在这里，保留期内可以恢复。</p>
          </div>
        </div>
      ) : (
        <div className="recycle-bin-modal__list">
          {items.map((item) => {
            const expired = item.remainingDays <= 0;
            return (
              <div key={item.id} className="recycle-bin-modal__item">
                <div className="recycle-bin-modal__item-main">
                  <span className="recycle-bin-modal__item-title" title={item.title ?? '未命名会话'}>
                    {item.title || '未命名会话'}
                  </span>
                  <span className="recycle-bin-modal__item-meta">
                    {expired ? '已到期，等待清理' : `剩余 ${item.remainingDays} 天可恢复`}
                  </span>
                </div>
                <Button
                  size="small"
                  className="recycle-bin-modal__restore"
                  icon={<UndoOutlined />}
                  disabled={expired || restoringId === item.id}
                  onClick={() => void restore(item)}
                >
                  {restoringId === item.id ? '恢复中' : '恢复'}
                </Button>
              </div>
            );
          })}
        </div>
      )}
    </Modal>
  );
}

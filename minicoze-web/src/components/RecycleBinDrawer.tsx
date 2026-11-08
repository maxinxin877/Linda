import { useCallback, useEffect, useState } from 'react';
import { Drawer, Empty, Spin } from 'antd';
import { DeleteOutlined, UndoOutlined } from '@ant-design/icons';
import { getRecycleBin, restoreConversation, type RecycleBinItem } from '../api/conversations';
import { message } from '@/utils/message';

interface RecycleBinDrawerProps {
  open: boolean;
  onClose: () => void;
  /** 恢复成功后通知外层刷新会话列表，否则恢复的会话要等下次进页面才出现 */
  onRestored: () => void;
}

/**
 * 会话回收站。
 *
 * 删除的会话不会立刻消失：保留期内可以在这里找回。
 * 超过保留期的会被后台任务清理，这里会显示「已到期」并且不提供恢复按钮 ——
 * 让用户看得见「为什么找不回来了」，比直接消失更好。
 */
export default function RecycleBinDrawer({ open, onClose, onRestored }: RecycleBinDrawerProps) {
  const [items, setItems] = useState<RecycleBinItem[]>([]);
  const [retentionDays, setRetentionDays] = useState(30);
  const [loading, setLoading] = useState(false);
  const [restoringId, setRestoringId] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const page = await getRecycleBin({ page: 1, size: 100 });
      setItems(page.list ?? []);
      setRetentionDays(page.retentionDays ?? 30);
    } catch (error) {
      message.error(error instanceof Error ? error.message : '回收站加载失败');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (open) void load();
  }, [open, load]);

  const restore = async (item: RecycleBinItem) => {
    setRestoringId(item.id);
    try {
      await restoreConversation(item.id);
      setItems((current) => current.filter((row) => row.id !== item.id));
      message.success('已恢复');
      onRestored();
    } catch (error) {
      message.error(error instanceof Error ? error.message : '恢复失败');
    } finally {
      setRestoringId(null);
    }
  };

  return (
    <Drawer
      title="回收站"
      open={open}
      onClose={onClose}
      width={420}
      styles={{ body: { padding: '12px 16px' } }}
    >
      <p className="recycle-bin__hint">
        删除的会话会保留 {retentionDays} 天，期间可以恢复。到期后将被自动清理，无法找回。
      </p>

      {loading ? (
        <div className="recycle-bin__loading">
          <Spin />
        </div>
      ) : items.length === 0 ? (
        <Empty
          description="回收站是空的"
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          style={{ marginTop: 48 }}
        />
      ) : (
        <ul className="recycle-bin__list">
          {items.map((item) => {
            const expired = item.remainingDays <= 0;
            return (
              <li key={item.id} className="recycle-bin__item">
                <div className="recycle-bin__main">
                  <span className="recycle-bin__title" title={item.title ?? '未命名会话'}>
                    {item.title || '未命名会话'}
                  </span>
                  <span className={`recycle-bin__meta${expired ? ' recycle-bin__meta--expired' : ''}`}>
                    {expired
                      ? '已到期，下次清理将移除'
                      : `剩余 ${item.remainingDays} 天可恢复`}
                  </span>
                </div>
                <button
                  type="button"
                  className="recycle-bin__restore"
                  onClick={() => void restore(item)}
                  disabled={expired || restoringId === item.id}
                >
                  <UndoOutlined />
                  {restoringId === item.id ? '恢复中' : '恢复'}
                </button>
              </li>
            );
          })}
        </ul>
      )}

      <p className="recycle-bin__foot">
        <DeleteOutlined /> 超过保留期的会话会连同消息一起删除，链路追踪记录永久保留。
      </p>
    </Drawer>
  );
}

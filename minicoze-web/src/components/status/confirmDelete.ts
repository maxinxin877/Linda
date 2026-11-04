// minicoze-web/src/components/status/confirmDelete.ts
// 删除确认弹窗（《通用状态反馈规范 v1.0》§5）
// - 标题：红色警告图标 + 标题（由 Modal.confirm 的默认图标承担）
// - 确认按钮：主按钮 + danger，文案「确认删除」
// - 宽度 416px；点击后按钮进入 loading，失败不关闭弹窗
import { Modal } from 'antd';
import { showError, showSuccess } from '@/utils/message';

interface ConfirmDeleteOptions {
  title?: string;
  content?: string;
  /** 确认按钮文案，默认「确认删除」 */
  okText?: string;
  /** 删除逻辑：抛错则弹窗保持打开 */
  onOk: () => Promise<void> | void;
}

export function confirmDelete({
  title = '确认删除？',
  content = '删除后不可恢复，确定要继续吗？',
  okText = '确认删除',
  onOk
}: ConfirmDeleteOptions): void {
  Modal.confirm({
    title,
    content,
    okText,
    cancelText: '取消',
    okButtonProps: { danger: true },
    width: 416,
    centered: true,
    async onOk() {
      try {
        await onOk();
        showSuccess('删除成功');
      } catch (error) {
        const text = error instanceof Error ? error.message : '删除失败，请重试';
        if (!text.startsWith('删除失败')) {
          showError('删除失败，请重试');
        }
        // 抛出以阻止 Modal 关闭
        throw error;
      }
    }
  });
}

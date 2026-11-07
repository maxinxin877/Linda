import { Button, Modal, Space, Typography } from 'antd';
import { useNavigate } from 'react-router-dom';

const { Text } = Typography;

export interface CreatedKbActions {
  kbId: string;
  kbName: string;
}

interface CreatedKbModalProps {
  open: boolean;
  info?: CreatedKbActions | null;
  onClose: () => void;
}

/**
 * 建库成功后的下一步选择。
 *
 * 为什么单独一个弹窗而不是直接把用户导走：建完库通常还没上传任何文档，
 * 空库对检索毫无意义。最常见的下一步是「上传文档」，其次是「试一下检索」。
 * 直接跳列表会让用户自己再点进详情页上传，多绕两步。
 */
function CreatedKbModal({ open, info, onClose }: CreatedKbModalProps) {
  const navigate = useNavigate();

  const go = (path: string) => {
    onClose();
    navigate(path);
  };

  return (
    <Modal
      title="知识库创建成功"
      open={open}
      onCancel={onClose}
      footer={null}
      width={520}
    >
      <Text type="secondary">{info?.kbName} 已创建完成，接下来可以：</Text>
      <Space direction="vertical" style={{ width: '100%', marginTop: 16 }}>
        <Button
          type="primary"
          aria-label="created-kb-upload"
          style={{ width: '100%', justifyContent: 'flex-start', height: 40 }}
          onClick={() => go(`/app/knowledge/${info?.kbId}`)}
        >
          上传文档（推荐）
        </Button>
        <Button
          aria-label="created-kb-test"
          style={{ width: '100%', justifyContent: 'flex-start', height: 40 }}
          onClick={() => go(`/app/knowledge/test/${info?.kbId}`)}
        >
          立即检索测试
        </Button>
        <Button
          aria-label="created-kb-list"
          style={{ width: '100%', justifyContent: 'flex-start', height: 40 }}
          onClick={() => go('/app/knowledge')}
        >
          回到列表
        </Button>
      </Space>
    </Modal>
  );
}

export default CreatedKbModal;

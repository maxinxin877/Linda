// minicoze-web/src/components/plugin/PluginCard.tsx
import { useState } from 'react';
import { Avatar, Button, Card, Space, Tag, Typography, theme } from 'antd';
import { RightOutlined } from '@ant-design/icons';
import type { PluginVO } from '../../types/plugin';
import { formatDateTime } from '../../utils/formatDateTime';
import { pluginIcon } from './pluginIcons';
import { STATUS_LABEL, TYPE_LABEL } from './pluginLabels';

const { Text, Paragraph } = Typography;

interface PluginCardProps {
  plugin: PluginVO;
  onOpen: (id: string) => void;
}

function PluginCard({ plugin, onOpen }: PluginCardProps) {
  const { token } = theme.useToken();
  const [hovered, setHovered] = useState(false);
  const status = STATUS_LABEL[plugin.status];

  return (
    <Card
      hoverable
      onMouseEnter={() => setHovered(true)}
      onMouseLeave={() => setHovered(false)}
      onClick={() => onOpen(plugin.id)}
      style={{
        width: '100%',
        height: '100%',
        borderRadius: token.borderRadiusLG,
        borderColor: hovered ? token.colorPrimary : token.colorBorderSecondary
      }}
    >
      <Space align="start" size={12} style={{ marginBottom: token.marginSM }}>
        <Avatar
          shape="square"
          size={40}
          src={plugin.icon || undefined}
          icon={pluginIcon(plugin)}
          style={{
            // antd Avatar 的字色默认是白色，只覆盖 backgroundColor 会让图标看不见
            color: token.colorTextSecondary,
            backgroundColor: token.colorFillSecondary,
            borderRadius: token.borderRadius
          }}
        />
        <div style={{ minWidth: 0 }}>
          <Text strong ellipsis style={{ maxWidth: 200, display: 'block' }}>
            {plugin.name}
          </Text>
          <Text type="secondary" style={{ fontSize: token.fontSizeSM }}>
            {plugin.code}
          </Text>
        </div>
      </Space>

      <Paragraph
        type="secondary"
        ellipsis={{ rows: 2 }}
        style={{ marginBottom: token.marginSM, minHeight: token.lineHeight * 2 * token.fontSizeSM }}
      >
        {plugin.description || '暂无描述'}
      </Paragraph>

      <Space size={token.marginXS} wrap style={{ marginBottom: token.marginSM }}>
        <Tag bordered={false}>{TYPE_LABEL[plugin.type]}插件</Tag>
        {status && <Tag bordered={false} color={status.color}>{status.text}</Tag>}
      </Space>

      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          gap: token.marginXS,
          borderTop: `1px solid ${token.colorBorderSecondary}`,
          paddingTop: token.marginXS
        }}
      >
        <Text type="secondary">{formatDateTime(plugin.createdAt)}</Text>
        <Button
          type="link"
          size="small"
          // 卡片整体可点已经会跳转，按钮再冒一次泡就会变成「一次点击两次导航」
          onClick={(event) => {
            event.stopPropagation();
            onOpen(plugin.id);
          }}
        >
          查看详情 <RightOutlined />
        </Button>
      </div>
    </Card>
  );
}

export default PluginCard;

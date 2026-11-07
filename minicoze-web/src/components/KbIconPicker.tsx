import { Button, Input, Popover, Space, Typography, theme } from 'antd';
import { useMemo, useState } from 'react';

/** 常用 emoji 图标集：覆盖知识库常见语义，避免让用户去翻系统 emoji 面板 */
const KB_EMOJI_PRESETS = [
  '📘', '📗', '📕', '📙', '📓', '📔', '📚', '📖',
  '🗂️', '🗃️', '🗄️', '📁', '📂', '🗞️', '📰', '📄',
  '💡', '🔍', '🧠', '⚙️', '🛠️', '🧩', '🏷️', '📊',
  '📈', '🧪', '🔬', '⚖️', '📜', '📋', '🗒️', '💾',
] as const;

export interface KbIconValue {
  iconType: 'emoji' | 'image';
  iconValue: string;
}

interface KbIconPickerProps {
  /** 部分值缺失时用默认 emoji 兜底 */
  value?: Partial<KbIconValue>;
  onChange?: (value: KbIconValue) => void;
  disabled?: boolean;
}

/**
 * 知识库图标选择器。
 *
 * 两种类型：
 * - emoji：直接存字符，前端渲染成文字，零额外请求
 * - image：存 URL（http/https），前端用 <img> 渲染
 *
 * ⚠️ 不支持 base64 内联图片：base64 会把列表接口的响应体放大几十倍，
 * 一个 200KB 的图标 × 20 个库 = 4MB 响应。后端也拒绝非 http/https 的 image 值。
 */
function KbIconPicker({ value, onChange, disabled }: KbIconPickerProps) {
  const { token } = theme.useToken();
  const [customUrl, setCustomUrl] = useState('');

  const current = useMemo<KbIconValue>(
    () => ({
      iconType: value?.iconType === 'image' ? 'image' : 'emoji',
      iconValue: value?.iconValue?.trim() || '📘',
    }),
    [value]
  );

  const emit = (next: KbIconValue) => {
    onChange?.(next);
  };

  const renderPreview = () => {
    if (current.iconType === 'image') {
      return (
        <img
          src={current.iconValue}
          alt="知识库图标"
          style={{
            width: 20,
            height: 20,
            objectFit: 'cover',
            borderRadius: token.borderRadiusSM,
            display: 'block',
          }}
        />
      );
    }
    return (
      <span style={{ fontSize: 16, lineHeight: '20px', display: 'block' }}>
        {current.iconValue}
      </span>
    );
  };

  const emojiPanel = (
    <div style={{ width: 264 }}>
      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(8, 1fr)',
          gap: 4,
          marginBottom: token.marginSM,
        }}
      >
        {KB_EMOJI_PRESETS.map((emoji) => (
          <Button
            key={emoji}
            type="text"
            size="small"
            disabled={disabled}
            // 用码点做 aria-label：纯 ASCII，跨平台稳定，且方便自动化定位
            aria-label={`emoji-${emoji.codePointAt(0)?.toString(16).toUpperCase()}`}
            onClick={() => emit({ iconType: 'emoji', iconValue: emoji })}
            style={{
              width: 28,
              height: 28,
              padding: 0,
              fontSize: 16,
              background:
                current.iconType === 'emoji' && current.iconValue === emoji
                  ? token.colorPrimaryBg
                  : undefined,
            }}
          >
            {emoji}
          </Button>
        ))}
      </div>
      <Space.Compact style={{ width: '100%' }}>
        <Input
          size="small"
          placeholder="或粘贴图片 URL"
          value={customUrl}
          disabled={disabled}
          onChange={(e) => setCustomUrl(e.target.value)}
        />
        <Button
          size="small"
          disabled={disabled || !customUrl.trim()}
          onClick={() => {
            emit({ iconType: 'image', iconValue: customUrl.trim() });
            setCustomUrl('');
          }}
        >
          用图片
        </Button>
      </Space.Compact>
      <Typography.Text type="secondary" style={{ fontSize: 12, display: 'block', marginTop: 4 }}>
        图片只支持 http/https 链接，不支持本地上传
      </Typography.Text>
    </div>
  );

  return (
    <Popover content={emojiPanel} title="选择图标" trigger="click">
      <Button disabled={disabled} style={{ width: 40, padding: 0 }}>
        {renderPreview()}
      </Button>
    </Popover>
  );
}

export default KbIconPicker;

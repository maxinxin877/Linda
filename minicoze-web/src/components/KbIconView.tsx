import { theme } from 'antd';

interface KbIconViewProps {
  iconType?: string | null;
  iconValue?: string | null;
  /** 图标尺寸（px） */
  size?: number;
  /** 停用态：整体降级为灰色 */
  muted?: boolean;
}

/**
 * 知识库图标展示（只读）。
 *
 * - emoji 类型：直接渲染字符，零额外请求
 * - image 类型：渲染 <img>；加载失败时降级为默认 emoji，
 *   不能因为一张图 404 就让整张卡片空一块
 */
function KbIconView({ iconType, iconValue, size = 18, muted = false }: KbIconViewProps) {
  const { token } = theme.useToken();
  const type = iconType === 'image' ? 'image' : 'emoji';
  const value = iconValue?.trim();

  if (type === 'image' && value) {
    return (
      <img
        src={value}
        alt=""
        onError={(e) => {
          // 图片加载失败时退回默认 emoji，避免破图标占位
          e.currentTarget.style.display = 'none';
        }}
        style={{
          width: size,
          height: size,
          objectFit: 'cover',
          borderRadius: token.borderRadiusSM,
          flexShrink: 0,
          opacity: muted ? 0.5 : 1,
        }}
      />
    );
  }

  return (
    <span
      style={{
        fontSize: size,
        lineHeight: `${size}px`,
        flexShrink: 0,
        filter: muted ? 'grayscale(1)' : undefined,
        opacity: muted ? 0.6 : 1,
      }}
    >
      {value || '📘'}
    </span>
  );
}

export default KbIconView;

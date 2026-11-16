// minicoze-web/src/components/ProviderLogo.tsx
import type { CSSProperties } from 'react';
import { fileRawUrl } from '@/api/file';
import siliconflowLogo from '@/assets/providers/siliconflow.png';
import volcengineLogo from '@/assets/providers/volcengine.png';

interface Props {
  /** 服务商编码（model_provider.code） */
  code: string;
  /**
   * 服务商自带的图标字段（model_provider.icon）。
   * 有值时优先用它，没有才回落到下面的内置品牌图标。
   */
  icon?: string | null;
  /** 徽标边长（px） */
  size?: number;
  style?: CSSProperties;
}

/**
 * 把 `model_provider.icon` 解析成可直接当 `<img src>` 用的地址。
 *
 * <p>两种形态都要兼容：
 * - 非 http 串 → 上传接口返回的 **fileId**，走 `/upload/files/{id}/raw`
 *   （桶是私有的，裸 URL 在浏览器里打不开）；
 * - `http(s)://` 开头 → 早期手填的裸 URL，原样用（可能打不开，但别把老数据弄丢）。
 */
export function providerIconSrc(icon?: string | null): string | null {
  const value = icon?.trim();
  if (!value) {
    return null;
  }
  return /^https?:\/\//i.test(value) ? value : fileRawUrl(value);
}

interface ImageBrand {
  label: string;
  src: string;
}

interface VectorBrand {
  label: string;
  /** 品牌主色：只用于图标底色与线条，不参与主题色 */
  color: string;
  /** 24x24 视图内的 path */
  path: string;
}

/**
 * 服务商品牌徽标。
 *
 * <p>为什么图标不落库：`model_provider.icon` 存的是字符串，改一次图标就要写一条迁移；
 * 而品牌标识属于「前端表现」，跟着代码走更合适，也方便自定义服务商回退成首字母。
 *
 * <p>两种素材来源：
 * <ul>
 *   <li>**位图**：硅基流动、火山引擎的官方图标笔画细、圆形底纹复杂，官方只提供位图，
 *       放在 `src/assets/providers/`（已抹掉白底、按图形裁边）；</li>
 *   <li>**矢量**：DeepSeek / Kimi（Moonshot AI）/ 通义千问取自 simple-icons（MIT），
 *       24x24 的 path 内联在这里，缩放不糊。</li>
 * </ul>
 * 换素材时只改这两个映射表，调用方无需改动。
 */
const IMAGE_BRANDS: Record<string, ImageBrand> = {
  siliconflow: { label: '硅基流动', src: siliconflowLogo },
  volcengine: { label: '火山引擎', src: volcengineLogo }
};

const VECTOR_BRANDS: Record<string, VectorBrand> = {
  deepseek: {
    label: 'DeepSeek',
    color: '#4D6BFE',
    path:
      'M23.748 4.651c-.254-.124-.364.113-.512.233-.051.04-.094.09-.137.137-.372.397-.806.657-1.373.626' +
      '-.829-.046-1.537.214-2.163.848-.133-.782-.575-1.248-1.247-1.548-.352-.155-.708-.311-.955-.65' +
      '-.172-.24-.219-.509-.305-.774-.055-.16-.11-.323-.293-.35-.2-.031-.278.136-.356.276-.313.572' +
      '-.434 1.202-.422 1.84.027 1.436.633 2.58 1.838 3.393.137.094.172.187.129.323-.082.28-.18.553' +
      '-.266.833-.055.179-.137.218-.328.14a5.5 5.5 0 0 1-1.737-1.179c-.857-.828-1.631-1.743-2.597-2.46' +
      'a12 12 0 0 0-.689-.47c-.985-.957.13-1.743.387-1.836.27-.098.094-.433-.778-.428-.872.003-1.67.295' +
      '-2.687.685a3 3 0 0 1-.465.136 9.6 9.6 0 0 0-2.883-.101c-1.885.21-3.39 1.1-4.497 2.622C.082 8.776' +
      '-.231 10.854.152 13.02c.403 2.284 1.568 4.175 3.36 5.653 1.857 1.533 3.997 2.284 6.438 2.14 ' +
      '1.482-.085 3.132-.284 4.994-1.86.47.234.962.328 1.78.398.629.058 1.235-.031 1.705-.129' +
      '.735-.155.684-.836.418-.961-2.155-1.004-1.682-.595-2.112-.926 1.095-1.295 2.768-3.598 ' +
      '3.284-6.733.05-.346.115-.834.108-1.114-.004-.171.035-.238.23-.257a4.2 4.2 0 0 0 1.545-.475' +
      'c1.397-.763 1.96-2.016 2.093-3.517.02-.23-.004-.467-.247-.588M11.58 18.168c-2.088-1.642-3.101-2.183' +
      '-3.52-2.16-.39.024-.32.472-.234.763.09.288.207.487.371.74.114.167.192.416-.113.603-.673.416' +
      '-1.842-.14-1.897-.168-1.361-.801-2.5-1.86-3.301-3.306-.775-1.393-1.225-2.888-1.299-4.482' +
      '-.02-.385.094-.522.477-.592a4.7 4.7 0 0 1 1.53-.038c2.131.311 3.946 1.264 5.467 2.774.868.86 ' +
      '1.525 1.887 2.202 2.89.72 1.066 1.494 2.082 2.48 2.915.348.291.626.513.892.677-.802.09-2.14.109' +
      '-3.055-.615z'
  },
  kimi: {
    label: 'Kimi',
    color: '#1F2329',
    // Moonshot AI（simple-icons）
    path:
      'm1.053 16.91 9.538 2.55a21 20.981 0 0 0 .06 2.031l5.956 1.592a12 11.99 0 0 1-15.554-6.172' +
      'm-1.02-5.79 11.352 3.035a21 20.981 0 0 0-.469 2.01l10.817 2.89a12 11.99 0 0 1-1.845 2.004L.658 ' +
      '15.918a12 11.99 0 0 1-.625-4.796m1.593-5.146L13.573 9.17a21 20.981 0 0 0-1.01 1.874l11.297 3.02' +
      'a21 20.981 0 0 1-.67 2.362l-11.55-3.087L.125 10.26a12 12 0 0 1 1.499-4.285ZM6.067 1.58l11.285 ' +
      '3.016a21 20.981 0 0 0-1.688 1.719l7.824 2.091a21 20.981 0 0 1 .513 2.664L2.107 5.218a12 12 0 0 1 ' +
      '3.96-3.638M21.68 4.866 7.222 1.003A12 12 0 0 1 21.68 4.866'
  },
  qwen: {
    label: '通义千问',
    color: '#615CED',
    path:
      'M23.919 14.545 20.817 9.17l1.47-2.544a.56.56 0 0 0 0-.566l-1.633-2.83a.57.57 0 0 0-.49-.283h-6.207' +
      'L12.487.402a.57.57 0 0 0-.49-.284H8.732a.56.56 0 0 0-.49.284L5.139 5.775h-2.94a.56.56 0 0 0-.49.284' +
      'L.077 8.887a.56.56 0 0 0 0 .567L3.18 14.83l-1.47 2.545a.56.56 0 0 0 0 .566l1.634 2.83a.57.57 0 0 0 ' +
      '.49.283h6.205l1.47 2.545a.57.57 0 0 0 .49.284h3.266a.57.57 0 0 0 .49-.284l3.104-5.375h2.94a.57.57 0 0 ' +
      '0 .49-.283l1.634-2.828a.55.55 0 0 0-.004-.568M8.733.686l1.634 2.828-1.634 2.828H21.8L20.164 9.17H7.425' +
      'L5.63 6.06Zm1.306 19.801-6.205-.002 1.634-2.83h3.265L2.201 6.344h3.267q3.182 5.517 6.367 11.032zm10.124' +
      '-5.66L18.53 12l-6.532 11.315-1.634-2.83c2.129-3.673 4.25-7.351 6.373-11.028h3.592l3.102 5.374z'
  }
};

export default function ProviderLogo({ code, icon, size = 28, style }: Props) {
  // 服务商自带的图标优先（自定义服务商上传的图，或早期手填的 URL）
  const customSrc = providerIconSrc(icon);
  if (customSrc) {
    return (
      <span
        role="img"
        aria-label={`${code} 图标`}
        style={{
          width: size,
          height: size,
          flex: 'none',
          display: 'inline-flex',
          alignItems: 'center',
          justifyContent: 'center',
          ...style
        }}
      >
        <img
          src={customSrc}
          alt=""
          width={size}
          height={size}
          style={{
            display: 'block',
            width: size,
            height: size,
            objectFit: 'cover',
            borderRadius: Math.round(size * 0.3)
          }}
        />
      </span>
    );
  }

  const image = IMAGE_BRANDS[code];
  if (image) {
    return (
      <span
        role="img"
        aria-label={`${image.label} 图标`}
        style={{
          width: size,
          height: size,
          flex: 'none',
          display: 'inline-flex',
          alignItems: 'center',
          justifyContent: 'center',
          ...style
        }}
      >
        <img
          src={image.src}
          alt=""
          width={size}
          height={size}
          style={{
            display: 'block',
            width: size,
            height: size,
            objectFit: 'contain',
            // 官方图标本身是圆形，裁成圆角避免小尺寸下出现方形底纹
            borderRadius: '50%'
          }}
        />
      </span>
    );
  }

  const brand = VECTOR_BRANDS[code];
  const color = brand?.color ?? '#8C8C8C';
  const glyphSize = Math.round(size * 0.64);
  const initial = (brand?.label ?? code ?? '?').slice(0, 1).toUpperCase();

  return (
    <span
      role="img"
      aria-label={`${brand?.label ?? code} 图标`}
      style={{
        width: size,
        height: size,
        flex: 'none',
        display: 'inline-flex',
        alignItems: 'center',
        justifyContent: 'center',
        borderRadius: Math.round(size * 0.3),
        // 12% 透明度做底色：浅色主题下不刺眼，深色主题下靠 color 本身对比
        background: `${color}1F`,
        color,
        ...style
      }}
    >
      {brand ? (
        <svg
          viewBox="0 0 24 24"
          width={glyphSize}
          height={glyphSize}
          fill="currentColor"
          aria-hidden="true"
        >
          <path d={brand.path} />
        </svg>
      ) : (
        <span style={{ fontSize: Math.round(size * 0.48), fontWeight: 600, lineHeight: 1 }}>
          {initial}
        </span>
      )}
    </span>
  );
}
// minicoze-web/src/components/plugin/JsonViewer.tsx
import { useState } from 'react';
import { theme } from 'antd';

interface JsonViewerProps {
  /** 后端原样给的 JSON 值：Schema 对象、示例对象都走这一个入口 */
  value: unknown;
  maxHeight?: number;
}

interface Palette {
  key: string;
  string: string;
  number: string;
  literal: string;
  punctuation: string;
}

const INDENT = 12;

interface NodeProps {
  /** 对象里的键名；数组元素和根节点没有键名 */
  name: string | null;
  value: unknown;
  palette: Palette;
  depth: number;
  /** 是否父容器里的最后一项，决定要不要补逗号 */
  last: boolean;
}

function isContainer(value: unknown): value is Record<string, unknown> | unknown[] {
  return typeof value === 'object' && value !== null;
}

/** 数组也按 [下标, 元素] 走同一条渲染路径，只是下标不作为键名显示 */
function entriesOf(value: Record<string, unknown> | unknown[]): [string, unknown][] {
  return Array.isArray(value)
    ? value.map((item, index) => [String(index), item])
    : Object.entries(value);
}

function primitiveText(value: unknown): string {
  if (typeof value === 'string') return JSON.stringify(value);
  if (value === null) return 'null';
  if (typeof value === 'number' || typeof value === 'boolean') return String(value);
  // undefined 和函数不会出现在 JSON 里，真从后端收到了也不能渲染成空白
  return JSON.stringify(String(value));
}

function primitiveColor(value: unknown, palette: Palette): string {
  if (typeof value === 'string') return palette.string;
  if (typeof value === 'number') return palette.number;
  return palette.literal;
}

function KeyLabel({ name, palette }: { name: string; palette: Palette }) {
  return (
    <>
      <span style={{ color: palette.key }}>{JSON.stringify(name)}</span>
      <span style={{ color: palette.punctuation }}>: </span>
    </>
  );
}

function Node({ name, value, palette, depth, last }: NodeProps) {
  const [open, setOpen] = useState(true);
  const comma = last ? '' : ',';
  const label = name === null ? null : <KeyLabel name={name} palette={palette} />;

  if (!isContainer(value)) {
    return (
      <div style={{ paddingLeft: depth * INDENT }}>
        {label}
        <span style={{ color: primitiveColor(value, palette) }}>{primitiveText(value)}</span>
        <span style={{ color: palette.punctuation }}>{comma}</span>
      </div>
    );
  }

  const isArray = Array.isArray(value);
  const [braceOpen, braceClose] = isArray ? ['[', ']'] : ['{', '}'];
  const entries = entriesOf(value);

  if (entries.length === 0) {
    return (
      <div style={{ paddingLeft: depth * INDENT }}>
        {label}
        <span style={{ color: palette.punctuation }}>
          {braceOpen}
          {braceClose}
          {comma}
        </span>
      </div>
    );
  }

  return (
    <div>
      <div style={{ paddingLeft: depth * INDENT }}>
        <span
          onClick={() => setOpen((prev) => !prev)}
          style={{ cursor: 'pointer', color: palette.punctuation, userSelect: 'none' }}
        >
          {open ? '▾' : '▸'}
        </span>
        {label}
        {open ? (
          <span style={{ color: palette.punctuation }}>{braceOpen}</span>
        ) : (
          <span style={{ color: palette.punctuation }}>
            {braceOpen}…{braceClose} {entries.length} 项{comma}
          </span>
        )}
      </div>
      {open && (
        <>
          {entries.map(([childName, childValue], index) => (
            <Node
              key={childName}
              name={isArray ? null : childName}
              value={childValue}
              palette={palette}
              depth={depth + 1}
              last={index === entries.length - 1}
            />
          ))}
          <div style={{ paddingLeft: depth * INDENT }}>
            <span style={{ color: palette.punctuation }}>
              {braceClose}
              {comma}
            </span>
          </div>
        </>
      )}
    </div>
  );
}

/**
 * JSON 结构化渲染：键、字符串、数字、字面量分色，对象与数组可折叠。
 *
 * 颜色全部取 antd token 而不是写死十六进制：一是规范 7.3 要求业务代码不写死颜色值，
 * 二是这套视图在深色外观下也要能用，写死的浅底会在夜间模式里糊成一片。
 * 没引第三方 JSON 查看器：本仓库一个高亮依赖都没有，为一个展示组件加包不值得。
 */
export default function JsonViewer({ value, maxHeight = 160 }: JsonViewerProps) {
  const { token } = theme.useToken();
  const palette: Palette = {
    key: token.colorInfo,
    string: token.colorSuccess,
    number: token.colorWarning,
    literal: token.colorTextSecondary,
    punctuation: token.colorText
  };

  return (
    <div
      style={{
        maxHeight,
        overflow: 'auto',
        padding: token.paddingXS,
        background: token.colorFillQuaternary,
        borderRadius: token.borderRadius,
        fontSize: token.fontSizeSM,
        lineHeight: 1.6,
        whiteSpace: 'pre',
        fontFamily: "ui-monospace, SFMono-Regular, Menlo, Consolas, 'Liberation Mono', monospace"
      }}
    >
      <Node name={null} value={value} palette={palette} depth={0} last />
    </div>
  );
}

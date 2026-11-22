import { Col, InputNumber, Row, Select, Typography } from 'antd';
import { useMemo } from 'react';

const { Text } = Typography;

/** 与后端 ChunkConfig 契约对齐 */
export type ChunkStrategy = 'default' | 'markdown' | 'custom';
/** 加上「不指定」这一档（只在前端用，不会发给后端） */
export type ChunkStrategyChoice = ChunkStrategy | 'inherit';
export type ChunkBoundaryKind = 'char' | 'sentence' | 'paragraph';

export interface ChunkConfigValue {
  strategy: ChunkStrategyChoice;
  chunkSize: number;
  overlap: number;
  boundary: ChunkBoundaryKind;
}

/** 与后端 ChunkConfig 的默认参数一致 */
export const CHUNK_CONFIG_DEFAULTS: ChunkConfigValue = {
  strategy: 'default',
  chunkSize: 500,
  overlap: 50,
  boundary: 'char',
};

/**
 * 发给后端的切分配置形态。
 *
 * 刻意做成两组而不是一个字段齐全的对象：default / markdown 档只能发 strategy，
 * 多带 chunkSize/overlap/boundary 会被后端当成非法组合直接 40000。
 * 用类型把这条约束钉住，比在调用处写 if 更难过。
 */
export type ChunkConfigPayload =
  | { strategy: 'default' | 'markdown' }
  | { strategy: 'custom'; chunkSize: number; overlap: number; boundary: ChunkBoundaryKind };

/**
 * 草稿转请求体。
 *
 * default / markdown 两档只发 strategy：后端 ChunkConfig.resolve 对这两档
 * 走 requireAbsent(boundary) 与 requireFixed(chunkSize/overlap)，多发一个
 * boundary 就是 40000「该策略的切片边界由策略决定」，多发一个非 500 的
 * chunkSize 就是「该策略下 chunkSize 固定为 500」。
 *
 * 前端表单虽然只在 custom 档渲染这些输入框，但草稿状态里始终保留着
 * 上一次的值（切档不清空，免得来回切丢配置），直接整体提交必然带上它们。
 *
 * @returns 请求体；inherit（仅前端档位）返回 null，表示不提交切分配置
 */
export function chunkConfigForRequest(
  value: ChunkConfigValue
): ChunkConfigPayload | null {
  if (value.strategy === 'inherit') {
    return null;
  }
  if (value.strategy !== 'custom') {
    return { strategy: value.strategy };
  }
  return {
    strategy: value.strategy,
    chunkSize: value.chunkSize,
    overlap: value.overlap,
    boundary: value.boundary,
  };
}

const STRATEGY_OPTIONS = [
  { value: 'default', label: '默认（按字符切）' },
  { value: 'markdown', label: '结构感知（按标题/段落切）' },
  { value: 'custom', label: '自定义' },
];

const BOUNDARY_OPTIONS = [
  { value: 'char', label: '按字符' },
  { value: 'sentence', label: '按句子' },
  { value: 'paragraph', label: '按段落' },
];

interface Props {
  value: ChunkConfigValue;
  onChange: (next: ChunkConfigValue) => void;
  /**
   * 是否允许「不指定」这一档。
   *
   * 文档级覆盖用它：选它表示「沿用文档原来的快照 → 库级默认」，
   * 文档快照优先于库级默认（后端 prepareReparse 的优先级链）。
   * 此时不应该把配置发给后端（后端按优先级链决定）。
   */
  allowInherit?: boolean;
  /** 「不指定」这一档的文案 */
  inheritLabel?: string;
  disabled?: boolean;
}

/**
 * 切片配置表单。
 *
 * 三档策略的约束（前端先挡一道，后端仍会再校验一次）：
 * - default：字符窗 500/50，参数写死不可改；
 * - markdown：结构感知 500/50，参数写死不可改；
 * - custom：大小、重叠、边界都可配。
 *
 * 改档位时保留用户已填的 custom 参数：用户从 custom 切到 default 再切回来，
 * 不该把刚填的参数清空。
 */
export default function ChunkConfigForm({
  value,
  onChange,
  allowInherit = false,
  inheritLabel = '跟随库级默认',
  disabled = false,
}: Props) {
  const strategyOptions = useMemo(() => {
    if (!allowInherit) return STRATEGY_OPTIONS;
    return [{ value: 'inherit', label: inheritLabel }, ...STRATEGY_OPTIONS];
  }, [allowInherit, inheritLabel]);

  const patch = (partial: Partial<ChunkConfigValue>) =>
    onChange({ ...value, ...partial });

  const isCustom = value.strategy === 'custom';
  const locked = !isCustom || disabled;

  return (
    <div>
      <Row gutter={16}>
        <Col span={12}>
          <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
            切分策略
          </div>
          <Select
            value={value.strategy}
            onChange={(v) => {
              if (v === 'inherit') {
                patch({ strategy: 'inherit' as ChunkStrategy });
                return;
              }
              patch({ strategy: v as ChunkStrategy });
            }}
            options={strategyOptions}
            disabled={disabled}
            style={{ width: '100%' }}
          />
          <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
            {value.strategy === 'default'
              ? '纯文本按 500 字符开窗、重叠 50：与历史行为一致'
              : value.strategy === 'markdown'
                ? '按标题分节，标题是硬边界，表格与代码块不会被拦腰截断'
                : value.strategy === 'custom'
                  ? '自己定大小、重叠与下刀位置'
                  : '不指定：按文档快照 → 库级默认 → 全局默认的优先级链决定'}
          </Text>
        </Col>

        {isCustom && (
          <>
            <Col span={6}>
              <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
                切片长度
              </div>
              <InputNumber
                min={100}
                max={4000}
                step={50}
                value={value.chunkSize}
                onChange={(v) => patch({ chunkSize: v ?? 500 })}
                disabled={locked}
                style={{ width: '100%' }}
              />
              <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
                100 ~ 4000
              </Text>
            </Col>
            <Col span={6}>
              <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
                重叠长度
              </div>
              <InputNumber
                min={0}
                max={Math.floor(value.chunkSize / 2)}
                step={10}
                value={value.overlap}
                onChange={(v) => patch({ overlap: v ?? 50 })}
                disabled={locked}
                style={{ width: '100%' }}
              />
              <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
                不得超过切片长度的一半
              </Text>
            </Col>
          </>
        )}
      </Row>

      {isCustom && (
        <Row gutter={16} style={{ marginTop: 16 }}>
          <Col span={12}>
            <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
              下刀位置
            </div>
            <Select
              value={value.boundary}
              onChange={(v) => patch({ boundary: v as ChunkBoundaryKind })}
              options={BOUNDARY_OPTIONS}
              disabled={locked}
              style={{ width: '100%' }}
            />
            <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
              找不到可用边界时宁可整段另起一个切片，也不从句子中间硬切
            </Text>
          </Col>
        </Row>
      )}
    </div>
  );
}

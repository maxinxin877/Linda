import { Col, InputNumber, Row, Switch, Space, Typography } from 'antd';

const { Text } = Typography;

/** 检索参数：null = 继承全局默认（后端按优先级链决定） */
export interface RetrievalConfigValue {
  topK: number | null;
  scoreThreshold: number | null;
  /** 混合检索权重 0~1；null = 继承全局默认 0（纯向量） */
  hybridAlpha: number | null;
  /** 单文档命中上限 0~50；null = 继承全局默认（默认 2）；0 = 该库显式关闭限额 */
  maxHitsPerDocument: number | null;
}

interface Props {
  value: RetrievalConfigValue;
  onChange: (next: RetrievalConfigValue) => void;
  /** 整个面板只读 */
  disabled?: boolean;
  /** 是否展示混合检索权重 */
  showAlpha?: boolean;
  /**
   * 是否显示「继承全局默认」开关。
   *
   * 建库页与详情页都要 —— 两处的「继承」语义一致：库里存 NULL = 跟随全局默认。
   */
  showInherit?: boolean;
  /** 继承时的说明文案 */
  inheritText?: string;
  /**
   * 全局默认值：只用于「继承」时的占位提示（告诉用户继承下去是什么值）。
   *
   * 不填就只显示「默认」两个字 —— 用户看不到具体数字，会以为没生效。
   */
  globalDefaults?: { topK: number; minScore: number; maxHitsPerDocument?: number };
  /**
   * 是否展示「单文档命中上限」。
   *
   * ⚠️ 检索测试页也会复用这个面板，但那边不该改限额 —— 限额是**库级**配置，
   * 改它要回库详情页，不能在测试页随手改。所以默认关。
   */
  showMaxHits?: boolean;
}

/**
 * 检索配置面板：召回条数 / 相似度阈值 / 混合检索权重 / 单文档命中上限。
 *
 * 四个字段的端点语义都一样：null = 继承全局默认（库里存 NULL），
 * 所以组件只负责「值 + 改值」，不关心最终怎么提交。
 */
export default function RetrievalConfigPanel({
  value,
  onChange,
  disabled = false,
  showAlpha = true,
  showInherit = true,
  inheritText = '继承全局默认',
  globalDefaults,
  showMaxHits = false,
}: Props) {
  // 全空才算「继承」：只要有一项落库了，这个库就不是完全跟随全局，
  // 开关还显示「继承」会让用户以为所有项都没生效。
  const inheriting =
    showInherit &&
    value.topK === null &&
    value.scoreThreshold === null &&
    (!showAlpha || value.hybridAlpha === null) &&
    (!showMaxHits || value.maxHitsPerDocument === null);
  const patch = (partial: Partial<RetrievalConfigValue>) => onChange({ ...value, ...partial });

  const maxHitsDefault = globalDefaults?.maxHitsPerDocument ?? 2;

  return (
    <div>
      {showInherit && (
        <Space size={8} wrap style={{ marginBottom: 12 }}>
          <Switch
            size="small"
            checked={inheriting}
            disabled={disabled}
            onChange={(checked) =>
              patch(
                checked
                  ? {
                      topK: null,
                      scoreThreshold: null,
                      hybridAlpha: null,
                      maxHitsPerDocument: null,
                    }
                  : {
                      topK: value.topK ?? globalDefaults?.topK ?? 5,
                      scoreThreshold: value.scoreThreshold ?? globalDefaults?.minScore ?? 0.35,
                      hybridAlpha: value.hybridAlpha ?? 0,
                      maxHitsPerDocument: value.maxHitsPerDocument ?? maxHitsDefault,
                    }
              )
            }
          />
          <Text type="secondary" style={{ fontSize: 13 }}>
            {inheriting ? inheritText : '使用本知识库的自定义配置'}
          </Text>
        </Space>
      )}
      <Row gutter={16}>
        <Col span={showAlpha ? 8 : 12}>
          <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>召回数量</div>
          <InputNumber
            min={1}
            max={20}
            step={1}
            value={value.topK ?? undefined}
            placeholder={globalDefaults ? `默认 ${globalDefaults.topK}` : '默认'}
            onChange={(v) => patch({ topK: typeof v === 'number' ? v : null })}
            disabled={disabled || inheriting}
            style={{ width: '100%' }}
          />
          <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
            每次检索最多返回多少条切片（1~20）
          </Text>
        </Col>
        <Col span={showAlpha ? 8 : 12}>
          <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>分数阈值</div>
          <InputNumber
            min={0}
            max={1}
            step={0.05}
            value={value.scoreThreshold ?? undefined}
            placeholder={globalDefaults ? `默认 ${globalDefaults.minScore}` : '默认'}
            onChange={(v) => patch({ scoreThreshold: typeof v === 'number' ? v : null })}
            disabled={disabled || inheriting}
            style={{ width: '100%' }}
          />
          <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
            相似度低于该值的切片会被丢弃（0~1）
          </Text>
        </Col>
        {showAlpha && (
          <Col span={8}>
            <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>混合检索权重 α</div>
            <InputNumber
              min={0}
              max={1}
              step={0.05}
              value={value.hybridAlpha ?? undefined}
              placeholder="默认 0"
              onChange={(v) => patch({ hybridAlpha: typeof v === 'number' ? v : null })}
              disabled={disabled}
              style={{ width: '100%' }}
            />
            <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
              0 = 纯向量；越大越看重关键词精确命中（暂无评估基线，建议保持 0）
            </Text>
          </Col>
        )}
      </Row>
      {showMaxHits && (
        <Row gutter={16} style={{ marginTop: 16 }}>
          <Col span={showAlpha ? 8 : 12}>
            <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>单文档命中上限</div>
            <InputNumber
              min={0}
              max={50}
              step={1}
              value={value.maxHitsPerDocument ?? undefined}
              placeholder={`默认 ${maxHitsDefault}`}
              onChange={(v) => patch({ maxHitsPerDocument: typeof v === 'number' ? v : null })}
              disabled={disabled}
              style={{ width: '100%' }}
            />
            <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
              同一篇文档最多贡献几条命中（0~50）。0 = 不限；防止一篇长文档挤占全部召回位。
            </Text>
          </Col>
        </Row>
      )}
    </div>
  );
}

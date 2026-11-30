
import { Col, InputNumber, Row, Switch, Space, Typography, Select } from 'antd';

const { Text } = Typography;

/** Rerank 模型选项，由父组件从模型管理接口获取 */
export interface RerankModelOption {
  id: string;
  name: string;
}

/** 检索参数：null = 继承全局默认（后端按优先级链决定） */
export interface RetrievalConfigValue {
  topK: number | null;
  scoreThreshold: number | null;
  /** 混合检索权重 0~1；null = 继承全局默认 0（纯向量） */
  hybridAlpha: number | null;
  /** 单文档命中上限 0~50；null = 继承全局默认（默认 2）；0 = 该库显式关闭限额 */
  maxHitsPerDocument: number | null;

  /** 邻窗扩展半径：0 = 关闭，范围 0~2 */
  expandNeighbors?: number;
  /** 是否启用 Rerank */
  rerankEnabled?: boolean;
  /** Rerank 模型 ID；null = 未配置 */
  rerankModelId?: string | null;
  /** Rerank 重排数量：1~50；null = 使用本次 topK */
  rerankTopN?: number | null;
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
   */
  globalDefaults?: { topK: number; minScore: number; maxHitsPerDocument?: number };
  /**
   * 是否展示「单文档命中上限」。
   *
   * 检索测试页不应该修改库级限额，所以默认关闭。
   */
  showMaxHits?: boolean;
  /** 是否展示邻窗扩展配置；只在建库页、详情页开启 */
  showExpandNeighbors?: boolean;
  /** 是否展示 Rerank 配置；只在建库页、详情页开启 */
  showRerank?: boolean;
  /** Rerank 模型选项，由父组件传入 */
  rerankModels?: RerankModelOption[];
}

/**
 * 检索配置面板：
 * 召回条数 / 相似度阈值 / 混合检索权重 / 单文档命中上限 /
 * 邻窗扩展 / Rerank。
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
  showExpandNeighbors = false,
  showRerank = false,
  rerankModels = [],
}: Props) {
  // 全空才算「继承」：只要有一项落库了，这个库就不是完全跟随全局。
  const inheriting =
    showInherit &&
    value.topK === null &&
    value.scoreThreshold === null &&
    (!showAlpha || value.hybridAlpha === null) &&
    (!showMaxHits || value.maxHitsPerDocument === null) &&
    (!showExpandNeighbors || (value.expandNeighbors ?? 0) === 0);

  const patch = (partial: Partial<RetrievalConfigValue>) =>
    onChange({ ...value, ...partial });

  const maxHitsDefault = globalDefaults?.maxHitsPerDocument ?? 2;
  const rerankEnabled = value.rerankEnabled ?? false;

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
                      ...(showExpandNeighbors ? { expandNeighbors: 0 } : {}),
                    }
                  : {
                      topK: value.topK ?? globalDefaults?.topK ?? 5,
                      scoreThreshold:
                        value.scoreThreshold ?? globalDefaults?.minScore ?? 0.35,
                      hybridAlpha: value.hybridAlpha ?? 0,
                      maxHitsPerDocument:
                        value.maxHitsPerDocument ?? maxHitsDefault,
                      ...(showExpandNeighbors
                        ? { expandNeighbors: value.expandNeighbors ?? 0 }
                        : {}),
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
          <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
            召回数量
          </div>
          <InputNumber
            min={1}
            max={20}
            step={1}
            value={value.topK ?? undefined}
            placeholder={globalDefaults ? `默认 ${globalDefaults.topK}` : '默认'}
            onChange={(v) =>
              patch({ topK: typeof v === 'number' ? v : null })
            }
            disabled={disabled || inheriting}
            style={{ width: '100%' }}
          />
          <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
            每次检索最多返回多少条切片（1~20）
          </Text>
        </Col>

        <Col span={showAlpha ? 8 : 12}>
          <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
            分数阈值
          </div>
          <InputNumber
            min={0}
            max={1}
            step={0.05}
            value={value.scoreThreshold ?? undefined}
            placeholder={globalDefaults ? `默认 ${globalDefaults.minScore}` : '默认'}
            onChange={(v) =>
              patch({ scoreThreshold: typeof v === 'number' ? v : null })
            }
            disabled={disabled || inheriting}
            style={{ width: '100%' }}
          />
          <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
            相似度低于该值的切片会被丢弃（0~1）
          </Text>
        </Col>

        {showAlpha && (
          <Col span={8}>
            <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
              混合检索权重 α
            </div>
            <InputNumber
              min={0}
              max={1}
              step={0.05}
              value={value.hybridAlpha ?? undefined}
              placeholder="默认 0"
              onChange={(v) =>
                patch({ hybridAlpha: typeof v === 'number' ? v : null })
              }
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
            <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
              单文档命中上限
            </div>
            <InputNumber
              min={0}
              max={50}
              step={1}
              value={value.maxHitsPerDocument ?? undefined}
              placeholder={`默认 ${maxHitsDefault}`}
              onChange={(v) =>
                patch({
                  maxHitsPerDocument: typeof v === 'number' ? v : null,
                })
              }
              disabled={disabled}
              style={{ width: '100%' }}
            />
            <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
              同一篇文档最多贡献几条命中（0~50）。0 = 不限；防止一篇长文档挤占全部召回位。
            </Text>
          </Col>
        </Row>
      )}

      {showExpandNeighbors && (
        <Row gutter={16} style={{ marginTop: 16 }}>
          <Col span={showAlpha ? 8 : 12}>
            <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
              邻窗扩展
            </div>
            <Select
              value={value.expandNeighbors ?? 0}
              disabled={disabled}
              style={{ width: '100%' }}
              options={[
                { label: '关闭', value: 0 },
                { label: '前后各扩展 1 条', value: 1 },
                { label: '前后各扩展 2 条', value: 2 },
              ]}
              onChange={(v) => patch({ expandNeighbors: v })}
            />
            <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
              命中切片后，额外获取同一文档相邻位置的切片内容（0~2）
            </Text>
          </Col>
        </Row>
      )}

      {showRerank && (
        <div style={{ marginTop: 20 }}>
          <Space size={8} style={{ marginBottom: 12 }}>
            <Switch
              size="small"
              checked={rerankEnabled}
              disabled={disabled}
              onChange={(checked) => patch({ rerankEnabled: checked })}
            />
            <Text style={{ fontSize: 13, fontWeight: 500 }}>
              启用 Rerank 重排
            </Text>
          </Space>

          <Row gutter={16}>
            <Col span={showAlpha ? 8 : 12}>
              <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
                Rerank 模型
              </div>
              <Select
                allowClear
                showSearch
                optionFilterProp="label"
                value={value.rerankModelId ?? undefined}
                placeholder={
                  rerankModels.length > 0
                    ? '请选择 Rerank 模型'
                    : '暂无可选 Rerank 模型'
                }
                disabled={disabled || !rerankEnabled || rerankModels.length === 0}
                style={{ width: '100%' }}
                options={rerankModels.map((model) => ({
                  label: model.name,
                  value: model.id,
                }))}
                onChange={(v) =>
                  patch({ rerankModelId: v ?? null })
                }
              />
              <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
                选择用于对初步召回结果进行二次排序的模型
              </Text>
            </Col>

            <Col span={showAlpha ? 8 : 12}>
              <div style={{ fontSize: 13, fontWeight: 500, marginBottom: 8 }}>
                Rerank TopN
              </div>
              <InputNumber
                min={1}
                max={50}
                step={1}
                value={value.rerankTopN ?? undefined}
                placeholder="默认使用本次召回数量"
                onChange={(v) =>
                  patch({ rerankTopN: typeof v === 'number' ? v : null })
                }
                disabled={disabled || !rerankEnabled}
                style={{ width: '100%' }}
              />
              <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 6 }}>
                重排数量范围 1~50；留空时使用本次 topK
              </Text>
            </Col>
          </Row>

          <Text type="secondary" style={{ display: 'block', fontSize: 11, marginTop: 8 }}>
            Rerank 默认关闭。启用后需要选择模型；模型不可用或重排失败时由后端按约定回退。
          </Text>
        </div>
      )}
    </div>
  );
}

import { Checkbox, Select, Space, Typography } from 'antd';
import { useEffect, useState } from 'react';

import { modelApi } from '@/api/model';
import type { ModelConfig } from '@/types/model';

const { Text } = Typography;

/** 与后端 ParseConfig 对齐（清洗/表格开关 + 两个云端开关 + 视觉模型选择） */
export interface ParseConfigValue {
  /** 去页眉页脚：仅 PDF 有效 */
  removeHeaderFooter: boolean;
  /** 去页码行（纯数字 / 第N页 / Page N / - N -） */
  removePageNumbers: boolean;
  /** 去重复块：归一化后出现 ≥3 次只留首次 */
  removeDuplicateBlocks: boolean;
  /** 表格双版本：向量用自然语言行描述，人读的仍是表格 */
  tableDualVersion: boolean;
  /** 上下文增强：向量前置文档名（default 档忽略） */
  contextEnhancement: boolean;
  /** 云端识别：无文本层/文本过稀的页面发云 OCR（按页计费，内容出网） */
  cloudOcr: boolean;
  /** 视觉模型兜底：OCR 后仍低质量的页面交 VLM（按量计费，依赖云端识别） */
  cloudVlm: boolean;
  /** 视觉模型配置 id（库级选择；未选则即使开启兜底也不会调用） */
  vlmModelConfigId?: string | null;
}

/** 全关 = 与上线前一致 */
export const PARSE_CONFIG_DEFAULTS: ParseConfigValue = {
  removeHeaderFooter: false,
  removePageNumbers: false,
  removeDuplicateBlocks: false,
  tableDualVersion: false,
  contextEnhancement: false,
  cloudOcr: false,
  cloudVlm: false,
  vlmModelConfigId: null,
};

interface Props {
  value: ParseConfigValue;
  onChange: (next: ParseConfigValue) => void;
  disabled?: boolean;
}

/**
 * 解析配置表单：清洗 + 表格双版本 + 上下文增强 + 云端识别。
 *
 * 页眉页脚只对 PDF 生效 —— 没有页边界的格式（docx/md/txt）判不出「跨页重复」，
 * 这条限制必须写在 UI 上，否则用户会以为 docx 也被清洗了。
 *
 * 云端识别与视觉模型兜底都要花钱、且会把页面发给云厂商，所以默认关闭；
 * 兜底依赖识别，关掉识别时兜底也必须一起关（否则后端读回时也会被强制视为关）。
 */
export default function ParseConfigForm({ value, onChange, disabled = false }: Props) {
  const patch = (partial: Partial<ParseConfigValue>) => onChange({ ...value, ...partial });
  const [visionModels, setVisionModels] = useState<ModelConfig[]>([]);
  const [loadingModels, setLoadingModels] = useState(false);

  // 只在页面加载时拉一次可用视觉模型：配置表单会同时出现在建库与库设置里
  useEffect(() => {
    let alive = true;
    setLoadingModels(true);
    modelApi
      .listModels({ page: 1, pageSize: 100, onlyAvailable: true, modelType: 'vision' })
      .then((page) => {
        if (alive) {
          setVisionModels(page.list ?? []);
        }
      })
      .catch(() => {
        // 模型列表拿不到不阻断解析配置：用户可以稍后再选
        if (alive) {
          setVisionModels([]);
        }
      })
      .finally(() => {
        if (alive) {
          setLoadingModels(false);
        }
      });
    return () => {
      alive = false;
    };
  }, []);

  return (
    <Space direction="vertical" size={10} style={{ width: '100%' }}>
      <Checkbox
        checked={value.removeHeaderFooter}
        disabled={disabled}
        onChange={(e) => patch({ removeHeaderFooter: e.target.checked })}
      >
        去页眉页脚（仅 PDF 生效）
      </Checkbox>
      <Checkbox
        checked={value.removePageNumbers}
        disabled={disabled}
        onChange={(e) => patch({ removePageNumbers: e.target.checked })}
      >
        去页码行（纯数字 / 第N页 / Page N）
      </Checkbox>
      <Checkbox
        checked={value.removeDuplicateBlocks}
        disabled={disabled}
        onChange={(e) => patch({ removeDuplicateBlocks: e.target.checked })}
      >
        去重复块（出现 3 次以上只留首次）
      </Checkbox>
      <Checkbox
        checked={value.tableDualVersion}
        disabled={disabled}
        onChange={(e) => patch({ tableDualVersion: e.target.checked })}
      >
        表格双版本（向量用自然语言行描述，人读的仍是表格）
      </Checkbox>
      <Checkbox
        checked={value.contextEnhancement}
        disabled={disabled}
        onChange={(e) => patch({ contextEnhancement: e.target.checked })}
      >
        上下文增强（向量前置文档名；默认按字符切的库忽略此项）
      </Checkbox>

      <Checkbox
        checked={value.cloudOcr}
        disabled={disabled}
        onChange={(e) =>
          patch({
            cloudOcr: e.target.checked,
            // 关掉识别时兜底没有意义，必须一起关
            ...(e.target.checked ? {} : { cloudVlm: false }),
          })
        }
      >
        云端识别（没有文字层的页面发阿里云 OCR，按页计费，内容出网）
      </Checkbox>

      <Checkbox
        checked={value.cloudVlm}
        disabled={disabled || !value.cloudOcr}
        onChange={(e) =>
          patch({
            cloudVlm: e.target.checked,
            ...(e.target.checked ? {} : { vlmModelConfigId: null }),
          })
        }
      >
        视觉模型兜底（OCR 仍失败的页面交视觉模型，按量计费）
      </Checkbox>

      {value.cloudVlm && (
        <Space direction="vertical" size={4} style={{ width: '100%' }}>
          <Text type="secondary" style={{ fontSize: 12 }}>
            选择视觉模型（来自模型管理，类型必须是「视觉理解」）
          </Text>
          <Select
            style={{ width: '100%' }}
            placeholder="请选择视觉模型"
            loading={loadingModels}
            disabled={disabled}
            value={value.vlmModelConfigId ?? undefined}
            onChange={(id: string) => patch({ vlmModelConfigId: id })}
            options={visionModels.map((model) => ({
              value: model.id,
              label: `${model.name}（${model.modelName}）`,
            }))}
            notFoundContent={loadingModels ? '加载中…' : '暂无可用视觉模型'}
          />
        </Space>
      )}

      <Text type="secondary" style={{ fontSize: 11 }}>
        解析配置属于文档快照：改完要让已有文档生效，需要在文档列表里重新解析。
      </Text>
    </Space>
  );
}
import { Checkbox, Space, Typography } from 'antd';

const { Text } = Typography;

/** 与后端 ParseConfig 对齐（五个开关） */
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
}

/** 全关 = 与上线前一致 */
export const PARSE_CONFIG_DEFAULTS: ParseConfigValue = {
  removeHeaderFooter: false,
  removePageNumbers: false,
  removeDuplicateBlocks: false,
  tableDualVersion: false,
  contextEnhancement: false,
};

interface Props {
  value: ParseConfigValue;
  onChange: (next: ParseConfigValue) => void;
  disabled?: boolean;
}

/**
 * 解析配置表单：清洗 + 表格双版本 + 上下文增强。
 *
 * 页眉页脚只对 PDF 生效 —— 没有页边界的格式（docx/md/txt）判不出「跨页重复」，
 * 这条限制必须写在 UI 上，否则用户会以为 docx 也被清洗了。
 */
export default function ParseConfigForm({ value, onChange, disabled = false }: Props) {
  const patch = (partial: Partial<ParseConfigValue>) => onChange({ ...value, ...partial });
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
      <Text type="secondary" style={{ fontSize: 11 }}>
        解析配置属于文档快照：改完要让已有文档生效，需要在文档列表里重新解析。
      </Text>
    </Space>
  );
}

import type { ChunkConfigValue } from './ChunkConfigForm';
import type { ParseConfigValue } from './ParseConfigForm';

export interface KbTemplate {
  key: string;
  label: string;
  /** 一句话说明这个模板适合什么场景 */
  description: string;
  chunkConfig: ChunkConfigValue;
  parseConfig: ParseConfigValue;
  topK: number;
  scoreThreshold: number;
  /** 预填的混合检索权重 */
  hybridAlpha: number;
  /**
   * 预填的单文档命中上限。
   *
   * ⚠️ 模板里的值只是**预填**：库级限额仍可被用户改。
   * 短问句类模板（FAQ）适合放宽 —— 一问一答的文档本就该多贡献几条；
   * 长文档类模板收紧 —— 防止一篇长文把召回位全占掉。
   */
  maxHitsPerDocument: number;
  /** 邻窗扩展半径：0 关闭，1/2 分别扩展前后 1/2 条。 */
  expandNeighbors: number;
}

/**
 * 场景模板：选中即填表，用户可改，提交具体值。
 *
 * ⚠️ 模板只存在于前端：后端不落模板实体，也不认识「模板」这个概念，
 * 它收到的永远是切分/解析/检索的具体数值。
 *
 * ⚠️ markdown 档固定 500/50 且不能单独指定 boundary —— 非 500 的模板一律用 custom 承载。
 * ⚠️ 模板里的 hybridAlpha 只是**预填值**：库级 α 的默认值仍是 0
 * （没有评估基线就不默认开混合检索）。
 */
export const KB_TEMPLATES: KbTemplate[] = [
  {
    key: 'general',
    label: '通用文档',
    description: '结构不定的普通文档：按段落切，清洗页眉页脚与重复块',
    chunkConfig: { strategy: 'markdown', chunkSize: 500, overlap: 50, boundary: 'sentence' },
    parseConfig: {
      removeHeaderFooter: true,
      removePageNumbers: true,
      removeDuplicateBlocks: true,
      tableDualVersion: true,
      contextEnhancement: true,
    cloudOcr: false,
    cloudVlm: false,
    vlmModelConfigId: null,
    },
    topK: 5,
    scoreThreshold: 0.35,
    hybridAlpha: 0,
    maxHitsPerDocument: 2,
    expandNeighbors: 0,
  },
  {
    key: 'techdoc',
    label: '技术文档 / API 手册',
    description: '章节清晰、代码与表格多：按句子切，表格走双版本',
    chunkConfig: { strategy: 'custom', chunkSize: 800, overlap: 80, boundary: 'sentence' },
    parseConfig: {
      removeHeaderFooter: true,
      removePageNumbers: false,
      removeDuplicateBlocks: true,
      tableDualVersion: true,
      contextEnhancement: true,
    cloudOcr: false,
    cloudVlm: false,
    vlmModelConfigId: null,
    },
    topK: 8,
    scoreThreshold: 0.35,
    hybridAlpha: 0.2,
    maxHitsPerDocument: 2,
    expandNeighbors: 0,
  },
  {
    key: 'faq',
    label: 'FAQ 问答',
    description: '一问一答、短句为主：切片更小、召回更多',
    chunkConfig: { strategy: 'custom', chunkSize: 400, overlap: 40, boundary: 'sentence' },
    parseConfig: {
      removeHeaderFooter: false,
      removePageNumbers: false,
      removeDuplicateBlocks: true,
      tableDualVersion: true,
      contextEnhancement: true,
    cloudOcr: false,
    cloudVlm: false,
    vlmModelConfigId: null,
    },
    topK: 10,
    scoreThreshold: 0.3,
    hybridAlpha: 0.3,
    maxHitsPerDocument: 4,
    expandNeighbors: 1,
  },
  {
    key: 'meeting',
    label: '会议纪要',
    description: '按发言人段落组织：段落边界切分，保留时间结构',
    chunkConfig: { strategy: 'custom', chunkSize: 700, overlap: 70, boundary: 'paragraph' },
    parseConfig: {
      removeHeaderFooter: false,
      removePageNumbers: true,
      removeDuplicateBlocks: true,
      tableDualVersion: false,
      contextEnhancement: true,
    cloudOcr: false,
    cloudVlm: false,
    vlmModelConfigId: null,
    },
    topK: 6,
    scoreThreshold: 0.3,
    hybridAlpha: 0,
    maxHitsPerDocument: 3,
    expandNeighbors: 1,
  },
  {
    key: 'contract',
    label: '合同制度',
    description: '条款严格、不能漏：段落切分 + 更高相似度阈值',
    chunkConfig: { strategy: 'custom', chunkSize: 600, overlap: 60, boundary: 'paragraph' },
    parseConfig: {
      removeHeaderFooter: true,
      removePageNumbers: true,
      removeDuplicateBlocks: false,
      tableDualVersion: true,
      contextEnhancement: true,
    cloudOcr: false,
    cloudVlm: false,
    vlmModelConfigId: null,
    },
    topK: 6,
    scoreThreshold: 0.4,
    hybridAlpha: 0,
    maxHitsPerDocument: 2,
    expandNeighbors: 0,
  },
];

export const findTemplate = (key: string | undefined) =>
  KB_TEMPLATES.find((t) => t.key === key);

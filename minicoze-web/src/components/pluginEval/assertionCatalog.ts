// minicoze-web/src/components/pluginEval/assertionCatalog.ts
//
// 「期望」在后端不是一个值，而是 expect 对象里的键（EvalScorer 逐键 switch）。
// 这个文件把那套键翻译成界面要用的元数据：中文标签、值控件、默认值、校验。
// 只放数据和纯函数，不 import antd 组件也不导出组件 —— 否则该文件的 HMR 会失效
// （react-refresh 只导出组件的规则），断言目录这种一改全动的表更得留成可 console 验证的纯模块。
import type { EvalExpect, EvalStatus, JsonSchemaType } from '../../types/pluginEval';

/** 值控件的形状。组件里按这个 switch 出具体控件 */
export type AssertionControl = 'status' | 'text' | 'regex' | 'duration' | 'jsonSchema';

export type AssertionGroup = 'structure' | 'content' | 'error';

export interface AssertionMeta {
  /** expect 里的键名，和后端 EvalScorer 的常量一一对应 */
  key: keyof EvalExpect;
  label: string;
  group: AssertionGroup;
  control: AssertionControl;
  /** 未填值时的初值 */
  initialValue: () => unknown;
  /** 表单里常驻的一行说明，写后端真实语义，不写我的猜测 */
  hint: string;
  placeholder?: string;
}

/**
 * 七条可用断言。
 *
 * 后端其实有八个键，这里刻意**不放 maxTokens**：runPluginCase 传给评分器的 tokens 恒为 null
 * （EvalServiceImpl:553），scoreMaxTokens 把 null 当 0（EvalScorer:224），
 * 于是「消耗 0 token 未超上限」永远绿。给界面加一个不可能失败的控件，等于批量制造假绿。
 */
export const ASSERTIONS: AssertionMeta[] = [
  {
    key: 'statusEquals',
    label: '运行状态等于',
    group: 'structure',
    control: 'status',
    initialValue: () => 'success',
    hint: '工具调用本身的成功/失败。Python 没启动、工具没注册都会是 failed',
    placeholder: 'success'
  },
  {
    key: 'maxDurationMs',
    label: '耗时不超过(ms)',
    group: 'structure',
    control: 'duration',
    initialValue: () => 15000,
    hint: '默认 15000。天气这类外部接口单次就能到 8 秒以上，卡太紧会天天误报',
    placeholder: '15000'
  },
  {
    key: 'jsonSchema',
    label: '输出结构',
    group: 'structure',
    control: 'jsonSchema',
    initialValue: () => ({ required: [], properties: {} }),
    hint: '后端只认「必填字段存在」+「字段类型对得上」这一子集，其他 Schema 关键字一概不看'
  },
  {
    key: 'contains',
    label: '输出包含',
    group: 'content',
    control: 'text',
    initialValue: () => '',
    hint: '在整条输出序列化后的字符串上找，不认路径；输出结构变了也能继续跑',
    placeholder: '例如 Beijing'
  },
  {
    key: 'notContains',
    label: '输出不含',
    group: 'content',
    control: 'text',
    initialValue: () => '',
    hint: '用来钉住「不该再出现的字段/文案」',
    placeholder: '例如 null'
  },
  {
    key: 'regex',
    label: '输出匹配正则',
    group: 'content',
    control: 'regex',
    initialValue: () => '',
    hint: 'Java Pattern 语法，find 语义（不要求整串匹配）。写错正则会直接判失败并说明原因',
    placeholder: '例如 "\\d{4}-\\d{2}-\\d{2}"'
  },
  {
    key: 'errorContains',
    label: '错误信息包含',
    group: 'error',
    control: 'text',
    initialValue: () => '',
    hint: '断言「这次调用就该被挡下」。缺必填参数抛的 40000 文案也能匹配，坏入参用例靠它才能判通过',
    placeholder: '例如 缺少必填参数'
  }
];

/**
 * 断言分组的展示顺序与标题。
 * 前三分组对应 docs/68 §5.1「结构断言（默认、零配置）」——外部数据天天变，
 * 只有这三条不会因为天气明天的温度不同而误报。
 */
export const ASSERTION_GROUPS: Array<{ value: AssertionGroup; label: string }> = [
  { value: 'structure', label: '结构断言（推荐，不随外部数据变化误报）' },
  { value: 'content', label: '内容断言（输出稳定时才适合用）' },
  { value: 'error', label: '期望失败（坏入参）' }
];

/** Select 的 options：按组分段，同一时间一个键只能出现一次（由调用方把已用的置灰） */
export const ASSERTION_OPTIONS = ASSERTION_GROUPS.map((group) => ({
  label: group.label,
  options: ASSERTIONS.filter((meta) => meta.group === group.value).map((meta) => ({
    label: meta.label,
    value: meta.key as string
  }))
}));

const BY_KEY = new Map<string, AssertionMeta>(ASSERTIONS.map((meta) => [meta.key as string, meta]));

/** 查元数据。返回 undefined 意味着这个键名后端不认识 */
export function assertionMeta(key: string): AssertionMeta | undefined {
  return BY_KEY.get(key);
}

/**
 * 断言键名 -> 界面标签。
 *
 * 后端在结果里还会塞两条**不是用例配置**的伪规则，必须一起认：
 * - expect：这条用例一条断言都没配（EvalScorer:82），整条判失败；
 * - run：工作流没跑起来（EvalServiceImpl:478），插件路径不会产生这一条。
 * 剩下的兜底分支是「未识别的断言」，键名是用户写错的那个原样，所以不能查不到就显示空白。
 */
export function scoreRuleLabel(rule: string): string {
  if (rule === 'expect') return '未配置断言';
  if (rule === 'run') return '运行未能启动';
  const meta = BY_KEY.get(rule);
  return meta ? `${meta.label}（${rule}）` : `未识别的断言（${rule}）`;
}

/** 用例状态可选值。后端只有这三种终态，running 不会出现在单条结果上 */
export const STATUS_OPTIONS: Array<{ label: string; value: EvalStatus }> = [
  { label: 'success（成功）', value: 'success' },
  { label: 'failed（失败）', value: 'failed' },
  { label: 'skipped（未执行）', value: 'skipped' }
];

export const JSON_SCHEMA_TYPES: JsonSchemaType[] = [
  'string',
  'number',
  'integer',
  'boolean',
  'object',
  'array',
  'null'
];

/** 编辑器内部一行：一个断言键 + 它的值 */
export interface AssertionRow {
  /** React key，只用于列表渲染，不进请求体 */
  id: string;
  key: string;
  value: unknown;
}

let rowSeq = 0;

/** 造一个稳定且不会撞的列表 key（雪花 id 用不上，这里只要进程内唯一） */
export function nextRowId(): string {
  rowSeq += 1;
  return `assert-${rowSeq}`;
}

export function emptyRow(): AssertionRow {
  const meta = ASSERTIONS[0];
  return { id: nextRowId(), key: meta.key, value: meta.initialValue() };
}

export function rowForKey(key: string): AssertionRow {
  const meta = assertionMeta(key);
  return { id: nextRowId(), key, value: meta ? meta.initialValue() : '' };
}

/** expect 对象 -> 编辑行。保持后端给的键序，Object.keys 对字符串键是插入序 */
export function expectToRows(expect: EvalExpect | null | undefined): AssertionRow[] {
  if (!expect || typeof expect !== 'object') return [];
  return Object.keys(expect).map((key) => ({
    id: nextRowId(),
    key,
    value: (expect as Record<string, unknown>)[key]
  }));
}

export interface RowsResult {
  ok: boolean;
  expect?: EvalExpect;
  /** 逐行的问题，用于在行内提示；整批的问题放最后一条 */
  errors: string[];
}

/**
 * 编辑行 -> expect 对象。
 *
 * 为什么要在这一步就拦（而不是发给后端等 40000）：后端只在 expect 是空对象时拒绝，
 * 对 `{"contains": ""}` 这种**有键没值**的配置照样入库，然后 contains 会拿空串去
 * contains("") —— 任何字符串都包含空串，于是每条用例都绿。这是最典型的假绿，
 * 必须在入库前挡掉。
 */
export function rowsToExpect(rows: AssertionRow[]): RowsResult {
  const errors: string[] = [];
  const out: Record<string, unknown> = {};

  if (!rows.length) {
    return { ok: false, errors: ['至少配置一条断言。没有断言的用例后端会直接判失败'] };
  }

  const seen = new Set<string>();
  rows.forEach((row, index) => {
    const meta = assertionMeta(row.key);
    if (!meta) {
      errors.push(`第 ${index + 1} 条断言：断言名 ${row.key} 后端不认识，会直接判失败`);
      return;
    }
    if (seen.has(row.key)) {
      errors.push(`第 ${index + 1} 条断言：${meta.label} 重复配置了`);
      return;
    }
    seen.add(row.key);

    const problem = validateValue(meta, row.value);
    if (problem) {
      errors.push(`第 ${index + 1} 条断言：${meta.label} ${problem}`);
      return;
    }
    out[row.key] = row.value;
  });

  if (errors.length) return { ok: false, errors };
  return { ok: true, expect: out as EvalExpect, errors: [] };
}

function validateValue(meta: AssertionMeta, value: unknown): string | undefined {
  switch (meta.control) {
    case 'text':
    case 'regex':
      if (typeof value !== 'string' || !value.trim()) return '必须填内容（空串会让「包含」永远成立）';
      return undefined;
    case 'status':
      if (typeof value !== 'string' || !value) return '必须选一个状态';
      return undefined;
    case 'duration':
      // 后端 scoreMaxDuration 判的是 asLong(-1) <= 0 就报错，这里对齐同一个口径
      if (typeof value !== 'number' || !Number.isFinite(value) || value <= 0) return '必须是正数';
      return undefined;
    case 'jsonSchema': {
      const schema = value as { required?: unknown; properties?: unknown };
      const hasRequired = Array.isArray(schema?.required) && schema.required.length > 0;
      const props = schema?.properties;
      const hasProps = isNonEmptyObject(props);
      if (!hasRequired && !hasProps) return '至少要填一个必填字段名或一条字段类型';
      if (hasProps) {
        const bad = Object.entries(props as Record<string, unknown>).filter(
          ([, node]) => !(node as { type?: unknown })?.type
        );
        if (bad.length) return `字段 ${bad.map(([name]) => name).join('、')} 没选类型`;
      }
      return undefined;
    }
    default:
      return undefined;
  }
}

function isNonEmptyObject(value: unknown): boolean {
  return typeof value === 'object' && value !== null && !Array.isArray(value) && Object.keys(value).length > 0;
}

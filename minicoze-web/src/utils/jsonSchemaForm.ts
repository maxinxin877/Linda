// minicoze-web/src/utils/jsonSchemaForm.ts
//
// 把工具声明的 JSON Schema（后端 plugin_tool.parameters）翻译成一份扁平的字段清单，
// 供三处复用：测试弹窗与新建工具表单「消费」它渲染控件，详情页「消费」它做说明与示例。
//
// 这一层刻意不写任何 JSX：纯函数、输入什么必得什么，可以直接 console.log 手搓验证，
// 也让 SchemaFieldList 只剩「类型 → 控件」一张映射表，不掺解析逻辑。
import type { Rule } from 'antd/es/form';
import type { JsonSchema, ToolArgs } from '../types/plugin';

export type SchemaType = 'string' | 'number' | 'integer' | 'boolean' | 'array' | 'object' | 'unknown';

/**
 * 一个可渲染的表单项。
 * 嵌套 object 不递归渲染，而是把子字段平铺进同一个数组，靠 path 还原层级 ——
 * AntD 的 Form.Item name 支持数组路径（name={['geo','city']}），提交时自动组装成嵌套对象。
 */
export interface SchemaField {
  /** 直接当 Form.Item 的 name 用 */
  path: string[];
  /** 属性名，作 label */
  label: string;
  /** 父路径。非空说明它是某个嵌套对象的子字段，渲染时前面插一条分隔线 */
  group?: string;
  /** 所属父对象本身是必填的。父级被平铺掉后，靠这个字段把「geo 整体必填」这件事留住 */
  groupRequired?: boolean;
  type: SchemaType;
  required: boolean;
  /** schema 的 description，作 Form.Item 的 extra 常驻显示，不作 placeholder */
  description?: string;
  enumValues?: Array<string | number>;
  /** 仅 array 有值，表示元素类型 */
  itemType?: SchemaType;
  /** 非空 = 这个字段画不出对应控件；值只说明原因，「以 JSON 文本填写」之类的动作提示由调用方自己补 */
  degrade?: string;
}

export interface ParsedSchema {
  fields: SchemaField[];
  /** 整个 Schema 都没法解析时给的原因；此时 fields 为空，调用方应只渲染一个 JSON 文本域 */
  wholeFallback?: string;
}

/** 新建工具里「按字段填」那一档的行形状 */
export interface SchemaRow {
  name: string;
  type: SchemaType;
  description?: string;
  required: boolean;
}

/** 只展开一层嵌套。再深的 object 一律降级成手写 JSON，避免表单无限套下去 */
const MAX_DEPTH = 2;

const SCALAR_TYPES: SchemaType[] = ['string', 'number', 'integer', 'boolean'];
const NUMERIC_TYPES: SchemaType[] = ['number', 'integer'];

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function normalizeType(raw: unknown): SchemaType {
  switch (raw) {
    case 'string':
    case 'number':
    case 'integer':
    case 'boolean':
    case 'array':
    case 'object':
      return raw;
    default:
      return 'unknown';
  }
}

/** 取 type。兼容 `"type": ["string","null"]` 这种可空写法，取第一个非 null 的值 */
function pickType(node: unknown): SchemaType {
  if (!isPlainObject(node)) return 'unknown';
  const raw = node.type;
  if (Array.isArray(raw)) {
    const hit = raw.find((item) => item !== null && item !== 'null');
    return normalizeType(hit);
  }
  return normalizeType(raw);
}

function readRequired(node: Record<string, unknown>): Set<string> {
  const out = new Set<string>();
  if (Array.isArray(node.required)) {
    node.required.forEach((item) => {
      if (typeof item === 'string') out.add(item);
    });
  }
  return out;
}

function readDescription(node: Record<string, unknown>): string | undefined {
  if (typeof node.description === 'string' && node.description.trim()) return node.description.trim();
  if (typeof node.title === 'string' && node.title.trim()) return node.title.trim();
  return undefined;
}

function readEnum(node: Record<string, unknown>): Array<string | number> | undefined {
  if (!Array.isArray(node.enum)) return undefined;
  const values = node.enum.filter((item): item is string | number =>
    typeof item === 'string' || typeof item === 'number'
  );
  return values.length ? values : undefined;
}

function expand(
  entries: Array<[string, unknown]>,
  parentPath: string[],
  requiredSet: Set<string>,
  depth: number,
  parentRequired = false
): SchemaField[] {
  const out: SchemaField[] = [];

  for (const [key, node] of entries) {
    const path = [...parentPath, key];
    const base: SchemaField = {
      path,
      label: key,
      type: 'unknown',
      required: false
    };
    if (parentPath.length) {
      base.group = parentPath.join('.');
      if (parentRequired) base.groupRequired = true;
    }

    if (!isPlainObject(node)) {
      out.push({ ...base, degrade: '该属性的定义不是 JSON 对象' });
      continue;
    }

    const field: SchemaField = {
      ...base,
      type: pickType(node),
      required: requiredSet.has(key) || node.required === true,
      description: readDescription(node),
      enumValues: readEnum(node)
    };

    if (field.type === 'object') {
      const children = isPlainObject(node.properties) ? node.properties : null;
      const childEntries = children ? Object.entries(children) : [];
      if (!childEntries.length || depth >= MAX_DEPTH) {
        out.push({ ...field, degrade: '嵌套对象层级过深或未声明 properties' });
        continue;
      }
      out.push(...expand(childEntries, path, readRequired(children as Record<string, unknown>), depth + 1, field.required));
      continue;
    }

    if (field.type === 'array') {
      const itemType = pickType(node.items);
      if (!SCALAR_TYPES.includes(itemType)) {
        out.push({ ...field, degrade: '数组元素不是简单类型' });
        continue;
      }
      out.push({ ...field, itemType });
      continue;
    }

    if (field.type === 'unknown') {
      out.push({ ...field, degrade: '该属性未声明 type' });
      continue;
    }

    out.push(field);
  }

  return out;
}

/**
 * Schema -> 字段清单。
 * fields 为空且没有 wholeFallback，表示这个工具确实不需要入参，调用方显示「无需填参数」。
 */
export function parseSchema(schema: unknown): ParsedSchema {
  if (!isPlainObject(schema)) {
    return { fields: [], wholeFallback: '参数定义不是 JSON 对象' };
  }
  if (!isPlainObject(schema.properties)) {
    return { fields: [], wholeFallback: '参数定义缺少 properties' };
  }
  const entries = Object.entries(schema.properties);
  if (!entries.length) return { fields: [] };

  return { fields: expand(entries, [], readRequired(schema), 1) };
}

/** 「按字段填」那几行 -> Schema，产出后端 validateArgs 认的形状（顶层 required 数组） */
export function buildSchema(rows: SchemaRow[]): JsonSchema {
  const properties: Record<string, unknown> = {};
  const required: string[] = [];

  for (const row of rows) {
    const key = row.name.trim();
    if (!key) continue;
    const node: Record<string, unknown> = { type: row.type === 'unknown' ? 'string' : row.type };
    const description = row.description?.trim();
    if (description) node.description = description;
    properties[key] = node;
    if (row.required) required.push(key);
  }

  return { type: 'object', properties, required };
}

/**
 * 单个字段的校验规则。
 * 字符串必填额外带 whitespace：后端 validateArgs 判的是 value.asText().isBlank()，
 * 纯空格后端会拒，前端不同步拦住就会出现「表单过了、接口报 40000」。
 */
export function fieldRules(field: SchemaField): Rule[] {
  const rules: Rule[] = [];

  if (field.required) {
    rules.push(
      field.type === 'string'
        ? { required: true, whitespace: true, message: `请输入 ${field.label}` }
        : { required: true, message: `请填写 ${field.label}` }
    );
  }

  if (field.degrade) {
    rules.push({
      validator: (_, value) => {
        if (value === undefined || value === null || value === '') return Promise.resolve();
        try {
          JSON.parse(String(value));
          return Promise.resolve();
        } catch {
          return Promise.reject(new Error(`${field.label} 不是合法 JSON`));
        }
      }
    });
  }

  return rules;
}

function getByPath(source: Record<string, unknown>, path: string[]): unknown {
  return path.reduce<unknown>((acc, key) => (isPlainObject(acc) ? acc[key] : undefined), source);
}

function setByPath(target: Record<string, unknown>, path: string[], value: unknown): void {
  let cursor = target;
  for (let i = 0; i < path.length - 1; i += 1) {
    const key = path[i];
    if (!isPlainObject(cursor[key])) cursor[key] = {};
    cursor = cursor[key] as Record<string, unknown>;
  }
  cursor[path[path.length - 1]] = value;
}

/**
 * 表单值 -> 后端要的 args。
 * 只有降级成文本域的字段需要 JSON.parse；数字型 tags 需要把字符串转成数字。
 * 任一处失败就整体返回 errors，调用方据此不发请求。
 */
export function toArgs(
  fields: SchemaField[],
  values: Record<string, unknown>
): { ok: true; args: ToolArgs } | { ok: false; errors: string[] } {
  const errors: string[] = [];
  const args: Record<string, unknown> = {};

  for (const field of fields) {
    let value = getByPath(values, field.path);

    if (field.degrade && typeof value === 'string' && value.trim()) {
      try {
        value = JSON.parse(value);
      } catch {
        errors.push(`${field.label} 不是合法 JSON`);
        continue;
      }
    }

    if (field.type === 'array' && field.itemType && NUMERIC_TYPES.includes(field.itemType)) {
      if (Array.isArray(value)) {
        const parsed = value.map((item) => Number(item));
        if (parsed.some((item) => Number.isNaN(item))) {
          errors.push(`${field.label} 的每一项都必须是数字`);
          continue;
        }
        value = parsed;
      }
    }

    setByPath(args, field.path, value);
  }

  return errors.length ? { ok: false, errors } : { ok: true, args };
}

function sampleFor(field: SchemaField): unknown {
  if (field.enumValues?.length) return field.enumValues[0];
  switch (field.type) {
    case 'string':
      // 后端 testTool 只按 args 里有没有 city 决定回哪一套假数据，这是唯一能看出「接口真的在动」的探针。
      // 注意 /test 不是无条件成功的：它在造假数据之前先跑 validateArgs，缺必填一样报 40000。
      return field.label === 'city' ? '杭州' : `示例_${field.label}`;
    case 'integer':
      return 1;
    case 'number':
      return 1.5;
    case 'boolean':
      return true;
    case 'array':
      return field.itemType === 'string' ? ['a', 'b'] : [1];
    default:
      return null;
  }
}

/** 详情页「示例入参」：照字段清单造一份能直接粘进测试弹窗的 JSON */
export function buildExample(fields: SchemaField[]): ToolArgs {
  const out: Record<string, unknown> = {};
  for (const field of fields) {
    setByPath(out, field.path, field.degrade ? null : sampleFor(field));
  }
  return out;
}

export interface ToolExample {
  /** 示例的原始对象，供 JSON 视图渲染成可折叠结构 */
  value: unknown;
  /** 缩进 2 空格的 JSON 文本，可直接粘进测试弹窗的「以 JSON 填写」 */
  json: string;
  /**
   * 照抄这份示例**必然被后端拒掉**的顶层必填字段名。
   * 空数组表示这份示例能直接跑。
   */
  unfillable: string[];
}

/**
 * Schema -> 调用示例。
 *
 * 为什么要单独标出 unfillable：后端 validateArgs 判的是
 * `value == null || value.isNull() || value.asText().isBlank()`，
 * 而 Jackson 的 ObjectNode / ArrayNode 的 asText() 返回**空串**（它不是通用转字符串），
 * 所以只要一个字段同时满足「在顶层 required 里」+「object / array / 画不出控件被降级成 null」，
 * 那它传什么都不过 —— 数组传 `["a"]` 也被拒。这类必填字段是后端校验的既有缺陷，
 * 不是前端示例写得不对，但示例界面不能装作它照抄就能跑。
 *
 * 只看没有 group 的字段：validateArgs 读的是 Schema 顶层的 required 数组，
 * 嵌套对象自己的 required 根本不参与校验。
 */
export function toolExample(schema: unknown): ToolExample {
  const fields = parseSchema(schema).fields;
  const unfillable = fields
    .filter((field) => !field.group && field.required)
    .filter((field) => !!field.degrade || field.type === 'object' || field.type === 'array')
    .map((field) => field.label);

  const example = buildExample(fields);
  return { value: example, json: JSON.stringify(example, null, 2), unfillable };
}

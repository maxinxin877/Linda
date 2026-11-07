/**
 * 极轻量的代码着色。
 *
 * 为什么不用 highlight.js / shiki：
 * - shiki 体积大（含 wasm + 主题），对话页只为渲染几段代码不值得
 * - highlight.js 全量引入约 1MB，按语言拆分又要维护映射表
 * - 对话里出现的代码以 Java / JS / Python / SQL / JSON 为主，
 *   关键字 + 字符串 + 注释 + 数字四类染色已能覆盖 90% 的扫读需求
 *
 * 安全约束：本模块只产出「token 数组」，由 React 渲染成 <span>，
 * 全程不拼 HTML 字符串，因此不存在 XSS 面。
 */

export type CodeTokenKind = 'plain' | 'keyword' | 'string' | 'comment' | 'number' | 'type' | 'function';

export interface CodeToken {
  text: string;
  kind: CodeTokenKind;
}

/** 各语言的关键字表。表不存在时退化为「只染字符串、注释、数字」的通用规则 */
const KEYWORDS: Record<string, string[]> = {
  java: [
    'abstract', 'assert', 'boolean', 'break', 'byte', 'case', 'catch', 'char', 'class', 'const',
    'continue', 'default', 'do', 'double', 'else', 'enum', 'extends', 'final', 'finally', 'float',
    'for', 'goto', 'if', 'implements', 'import', 'instanceof', 'int', 'interface', 'long', 'native',
    'new', 'package', 'private', 'protected', 'public', 'return', 'short', 'static', 'strictfp',
    'super', 'switch', 'synchronized', 'this', 'throw', 'throws', 'transient', 'try', 'void',
    'volatile', 'while', 'var', 'record', 'yield', 'sealed', 'permits'
  ],
  javascript: [
    'async', 'await', 'break', 'case', 'catch', 'class', 'const', 'continue', 'debugger', 'default',
    'delete', 'do', 'else', 'export', 'extends', 'finally', 'for', 'function', 'if', 'import', 'in',
    'instanceof', 'let', 'new', 'of', 'return', 'static', 'super', 'switch', 'this', 'throw', 'try',
    'typeof', 'var', 'void', 'while', 'yield', 'interface', 'type', 'enum', 'implements', 'readonly'
  ],
  python: [
    'and', 'as', 'assert', 'async', 'await', 'break', 'class', 'continue', 'def', 'del', 'elif',
    'else', 'except', 'False', 'finally', 'for', 'from', 'global', 'if', 'import', 'in', 'is',
    'lambda', 'None', 'nonlocal', 'not', 'or', 'pass', 'raise', 'return', 'True', 'try', 'while',
    'with', 'yield', 'match', 'case'
  ],
  sql: [
    'select', 'from', 'where', 'insert', 'into', 'values', 'update', 'set', 'delete', 'create',
    'table', 'alter', 'drop', 'index', 'join', 'left', 'right', 'inner', 'outer', 'on', 'group',
    'by', 'order', 'having', 'limit', 'offset', 'and', 'or', 'not', 'null', 'as', 'distinct',
    'union', 'case', 'when', 'then', 'else', 'end', 'primary', 'key', 'foreign', 'references'
  ],
  go: [
    'break', 'case', 'chan', 'const', 'continue', 'default', 'defer', 'else', 'fallthrough', 'for',
    'func', 'go', 'goto', 'if', 'import', 'interface', 'map', 'package', 'range', 'return',
    'select', 'struct', 'switch', 'type', 'var', 'nil', 'true', 'false'
  ],
  rust: [
    'as', 'async', 'await', 'break', 'const', 'continue', 'crate', 'dyn', 'else', 'enum', 'extern',
    'false', 'fn', 'for', 'if', 'impl', 'in', 'let', 'loop', 'match', 'mod', 'move', 'mut', 'pub',
    'ref', 'return', 'self', 'Self', 'static', 'struct', 'super', 'trait', 'true', 'type', 'unsafe',
    'use', 'where', 'while'
  ],
  csharp: [
    'abstract', 'as', 'base', 'bool', 'break', 'byte', 'case', 'catch', 'char', 'class', 'const',
    'continue', 'decimal', 'default', 'delegate', 'do', 'double', 'else', 'enum', 'event', 'explicit',
    'extern', 'false', 'finally', 'fixed', 'float', 'for', 'foreach', 'goto', 'if', 'implicit', 'in',
    'int', 'interface', 'internal', 'is', 'lock', 'long', 'namespace', 'new', 'null', 'object',
    'operator', 'out', 'override', 'params', 'private', 'protected', 'public', 'readonly', 'ref',
    'return', 'sbyte', 'sealed', 'short', 'sizeof', 'stackalloc', 'static', 'string', 'struct',
    'switch', 'this', 'throw', 'true', 'try', 'typeof', 'uint', 'ulong', 'unchecked', 'unsafe',
    'ushort', 'using', 'virtual', 'void', 'volatile', 'while', 'var', 'async', 'await'
  ]
};

/**
 * 未声明语言时的兜底关键字表：所有语言关键字的并集。
 *
 * 模型经常忘记在 ``` 后面写语言名，此时若完全不染，整块代码就是一片灰。
 * 用并集做「尽量识别」好过什么都不做；误标几个词术语化的损失远小于全灰。
 */
const FALLBACK_KEYWORDS: Set<string> = new Set(
  Object.values(KEYWORDS).flatMap((list) => list.map((word) => word.toLowerCase()))
);

/** 语言别名归一：```js / ```ts / ```py 都要命中同一张表 */
const LANG_ALIAS: Record<string, string> = {
  js: 'javascript', jsx: 'javascript', mjs: 'javascript', cjs: 'javascript',
  ts: 'javascript', tsx: 'javascript',
  py: 'python',
  sh: 'bash', shell: 'bash', zsh: 'bash',
  yml: 'yaml',
  cs: 'csharp',
  rs: 'rust',
  golang: 'go',
  mysql: 'sql', postgres: 'sql', postgresql: 'sql', psql: 'sql'
};

/** 单行注释前缀；用于先切掉注释再染关键字，避免注释里的关键词被误标 */
const LINE_COMMENT: Record<string, string> = {
  java: '//',
  javascript: '//',
  csharp: '//',
  go: '//',
  rust: '//',
  python: '#',
  bash: '#',
  yaml: '#',
  sql: '--'
};

function normalizeLang(raw: string | undefined): string {
  const value = (raw ?? '').toLowerCase().trim();
  if (!value) return '';
  return LANG_ALIAS[value] ?? value;
}

/** 判断一行是否是注释行（只做行首判断，块注释交给逐行状态机太复杂，收益低） */
function commentPrefixFor(lang: string): string | null {
  return LINE_COMMENT[lang] ?? null;
}

/**
 * 把一段代码切成 token。
 *
 * 逐行处理而非整段正则：跨行匹配（尤其字符串和块注释）在正则里极易回溯爆炸，
 * 而且行内着色已经能满足阅读需求。
 */
export function tokenizeCode(code: string, rawLang?: string): CodeToken[][] {
  const lang = normalizeLang(rawLang);
  const keywords = KEYWORDS[lang];
  // 没有声明语言时退化到并集，而不是完全不染色
  const keywordSet = keywords ? new Set(keywords) : FALLBACK_KEYWORDS;
  const comment = commentPrefixFor(lang);

  return code.split('\n').map((line) => tokenizeLine(line, lang, keywordSet, comment));
}

function tokenizeLine(
  line: string,
  lang: string,
  keywordSet: Set<string>,
  commentPrefix: string | null
): CodeToken[] {
  // 整行注释：直接整段灰掉，不再往下切
  const trimmed = line.trimStart();
  if (commentPrefix && trimmed.startsWith(commentPrefix)) {
    return [{ text: line, kind: 'comment' }];
  }

  const tokens: CodeToken[] = [];
  let index = 0;
  let plainStart = 0;

  const flushPlain = (end: number) => {
    if (end > plainStart) {
      tokens.push({ text: line.slice(plainStart, end), kind: 'plain' });
    }
  };

  while (index < line.length) {
    const ch = line[index];

    // 行尾注释：// 或 -- 出现在非字符串位置
    if (commentPrefix && line.startsWith(commentPrefix, index)) {
      flushPlain(index);
      tokens.push({ text: line.slice(index), kind: 'comment' });
      return tokens;
    }

    // 字符串：单双引号 + 反引号（JS 模板串）
    if (ch === '"' || ch === "'" || ch === '`') {
      const quote = ch;
      let end = index + 1;
      while (end < line.length) {
        if (line[end] === '\\') {
          end += 2;
          continue;
        }
        if (line[end] === quote) {
          end += 1;
          break;
        }
        end += 1;
      }
      flushPlain(index);
      tokens.push({ text: line.slice(index, end), kind: 'string' });
      index = end;
      plainStart = index;
      continue;
    }

    // 数字
    if (/[0-9]/.test(ch)) {
      let end = index;
      while (end < line.length && /[0-9a-fA-FxX._]/.test(line[end])) {
        end += 1;
      }
      flushPlain(index);
      tokens.push({ text: line.slice(index, end), kind: 'number' });
      index = end;
      plainStart = index;
      continue;
    }

    // 标识符：判断是否关键字 / 类型 / 函数调用
    if (/[A-Za-z_$]/.test(ch)) {
      let end = index;
      while (end < line.length && /[A-Za-z0-9_$]/.test(line[end])) {
        end += 1;
      }
      const word = line.slice(index, end);
      flushPlain(index);

      let kind: CodeTokenKind = 'plain';
      if (keywordSet?.has(word) || keywordSet?.has(word.toLowerCase())) {
        // 小写再查一次：SQL / Bash 习惯大写写关键字，表里存的是小写
        kind = 'keyword';
      } else if (isConstant(word)) {
        // 全大写常量（ONE / MAX_SIZE）不要被下面的「首字母大写=类型」抢走
        kind = 'plain';
      } else if (isTypeLike(word)) {
        kind = 'type';
      } else if (line[end] === '(') {
        kind = 'function';
      }
      tokens.push({ text: word, kind });
      index = end;
      plainStart = index;
      continue;
    }

    index += 1;
  }

  flushPlain(line.length);
  return tokens.length > 0 ? tokens : [{ text: line, kind: 'plain' }];
}

/** 全大写常量：ONE / MAX_SIZE / DEFAULT。不含小写字母即视为常量，不做类型着色 */
function isConstant(word: string): boolean {
  return /^[A-Z][A-Z0-9_]*$/.test(word) && word.length > 1;
}

/**
 * 看起来像类型名：首字母大写的 CamelCase。
 *
 * 排除全大写（那是常量，见 isConstant），避免 BigInteger.ONE 里的 ONE 被染成类型色。
 */
function isTypeLike(word: string): boolean {
  if (!/^[A-Z][A-Za-z0-9_$]*$/.test(word)) {
    return false;
  }
  if (isConstant(word)) {
    return false;
  }
  // 单个大写字母（泛型占位 T / K / V）不染色
  return word.length > 1;
}

/** 语言显示名：把 java / Java 统一成人读到的大小写 */export function displayLangName(raw: string | undefined): string {
  const normalized = normalizeLang(raw);
  if (!normalized) return '';
  const pretty: Record<string, string> = {
    javascript: 'JavaScript', typescript: 'TypeScript', python: 'Python',
    java: 'Java', sql: 'SQL', csharp: 'C#', go: 'Go', rust: 'Rust',
    bash: 'Shell', yaml: 'YAML', json: 'JSON', html: 'HTML', css: 'CSS',
    xml: 'XML', kotlin: 'Kotlin', php: 'PHP', ruby: 'Ruby', swift: 'Swift'
  };
  return pretty[normalized] ?? normalized.charAt(0).toUpperCase() + normalized.slice(1);
}

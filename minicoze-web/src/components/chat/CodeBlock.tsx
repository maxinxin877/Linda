import { useCallback, useMemo, useState } from 'react';
import { CheckOutlined, CopyOutlined } from '@ant-design/icons';
import { displayLangName, tokenizeCode, type CodeTokenKind } from '../../utils/codeHighlight';

interface CodeBlockProps {
  code: string;
  lang?: string;
}

/**
 * 对话里的代码块。
 *
 * 相比裸 <pre>：
 * - 右上角显示语言名：让读者一眼知道这是 Java 还是 Python，不用从语法猜
 * - 右上角复制按钮：读代码的人十个里有九个要复制走，比手选更可靠
 * - 轻量着色：关键字 / 字符串 / 注释 / 数字分开染，长代码能快速定位结构
 *
 * 复制按钮的位置与语言标签共存于顶部工具条，悬停时才明显，
 * 避免在静息状态下抢走正文的注意力。
 */
export function CodeBlock({ code, lang }: CodeBlockProps) {
  const [copied, setCopied] = useState(false);
  const lines = useMemo(() => tokenizeCode(code, lang), [code, lang]);
  const langName = displayLangName(lang);

  const copy = useCallback(async () => {
    try {
      await navigator.clipboard.writeText(code);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      // 非 https 或浏览器禁用剪贴板时静默失败，不打断阅读
    }
  }, [code]);

  return (
    <div className="chat-code">
      <div className="chat-code__bar">
        <span className="chat-code__lang">{langName || '代码'}</span>
        <button
          type="button"
          className={`chat-code__copy${copied ? ' chat-code__copy--done' : ''}`}
          onClick={() => void copy()}
          aria-label={copied ? '已复制' : '复制代码'}
          title={copied ? '已复制' : '复制代码'}
        >
          {copied ? <CheckOutlined /> : <CopyOutlined />}
          <span>{copied ? '已复制' : '复制'}</span>
        </button>
      </div>

      <pre className="chat-code__pre">
        <code>
          {lines.map((tokens, lineIndex) => (
            // 行是结构单位，用行号做 key 是稳定的
            <span key={lineIndex} className="chat-code__line">
              {tokens.map((token, tokenIndex) => (
                <TokenSpan key={tokenIndex} kind={token.kind} text={token.text} />
              ))}
              {'\n'}
            </span>
          ))}
        </code>
      </pre>
    </div>
  );
}

function TokenSpan({ kind, text }: { kind: CodeTokenKind; text: string }) {
  if (kind === 'plain') {
    return <>{text}</>;
  }
  return <span className={`chat-code__tok chat-code__tok--${kind}`}>{text}</span>;
}

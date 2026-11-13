import { Lexer, type Token, type Tokens } from 'marked';

/**
 * Agent 预览面板的轻量 Markdown 渲染。
 *
 * 为什么不复用 ConversationChatPage 里那份：那份是页面内的私有函数，
 * 出口成百上千行才会导出；这里只需要最常用的几种块级语法，
 * 单独实现一份反而更好审。两者渲染结果在气泡内保持一致的视觉（都走 chat-markdown 类名）。
 *
 * 不渲染原始 HTML：marked 默认不输出 raw html token 的内容，这里也不做 dangerouslySetInnerHTML，
 * 避免预览内容里混入脚本。
 */
export function MarkdownBlock({ content }: { content: string }) {
  let tokens: Token[];
  try {
    tokens = Lexer.lex(content, { gfm: true, breaks: true });
  } catch {
    return <div className="chat-markdown">{content}</div>;
  }
  return <div className="chat-markdown">{tokens.map((token, index) => renderToken(token, index))}</div>;
}

function renderToken(token: Token, key: number) {
  switch (token.type) {
    case 'paragraph':
      return <p key={key}>{renderInline((token as Tokens.Paragraph).tokens)}</p>;
    case 'heading': {
      const heading = token as Tokens.Heading;
      const Tag = `h${Math.min(heading.depth, 6)}` as 'h1';
      return <Tag key={key}>{renderInline(heading.tokens)}</Tag>;
    }
    case 'list': {
      const list = token as Tokens.List;
      const Tag = list.ordered ? 'ol' : 'ul';
      return (
        <Tag key={key} start={list.ordered ? (list.start as number) : undefined}>
          {list.items.map((item, itemIndex) => (
            <li key={itemIndex}>{renderInline(item.tokens)}</li>
          ))}
        </Tag>
      );
    }
    case 'code':
      return (
        <pre key={key} className="chat-code__pre">
          <code>{(token as Tokens.Code).text}</code>
        </pre>
      );
    case 'blockquote':
      return <blockquote key={key}>{renderInline((token as Tokens.Blockquote).tokens)}</blockquote>;
    case 'table':
      return <div key={key}>{renderTable(token as Tokens.Table)}</div>;
    case 'hr':
      return <hr key={key} />;
    case 'space':
    case 'def':
      return null;
    default:
      return <p key={key}>{token.raw}</p>;
  }
}

/**
 * 表格渲染。
 *
 * 此前缺这个分支，表格落到 default 用 token.raw 原样输出，用户看到的是
 * "| 模型 | 能力 |" 加一行 "|---|---|" 的竖线原文 —— 模型答对比类问题基本都会用表格，
 * 所以这个缺口实际很常见。
 *
 * 结构与 ConversationChatPage 里的 renderMarkdownTable 保持一致（同样的
 * chat-markdown__table-wrap 外层与 is-left/center/right 对齐类），
 * 否则同一个表格在对话页与预览页的横向滚动和对齐会不一样。
 */
function renderTable(token: Tokens.Table) {
  return (
    <div className="chat-markdown__table-wrap">
      <table>
        <thead>
          <tr>
            {token.header.map((cell, index) => (
              <th key={index} className={cell.align ? `is-${cell.align}` : undefined}>
                {renderInline(cell.tokens)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {token.rows.map((row, rowIndex) => (
            <tr key={rowIndex}>
              {row.map((cell, cellIndex) => (
                <td key={cellIndex} className={cell.align ? `is-${cell.align}` : undefined}>
                  {renderInline(cell.tokens)}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function renderInline(tokens: Token[] | undefined) {
  if (!tokens) return null;
  return tokens.map((token, index) => {
    if (token.type === 'strong') {
      return <strong key={index}>{renderInline((token as Tokens.Strong).tokens)}</strong>;
    }
    if (token.type === 'em') {
      return <em key={index}>{renderInline((token as Tokens.Em).tokens)}</em>;
    }
    if (token.type === 'codespan') {
      return <code key={index}>{(token as Tokens.Codespan).text}</code>;
    }
    if (token.type === 'br') {
      return <br key={index} />;
    }
    if (token.type === 'link') {
      const link = token as Tokens.Link;
      return (
        <a key={index} href={link.href} target="_blank" rel="noreferrer">
          {renderInline(link.tokens)}
        </a>
      );
    }
    return <span key={index}>{token.raw}</span>;
  });
}

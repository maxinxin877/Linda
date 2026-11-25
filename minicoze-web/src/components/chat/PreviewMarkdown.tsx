import type { ReactNode } from 'react';
import { Lexer, type Token, type Tokens } from 'marked';
import { CodeBlock } from './CodeBlock';

/** 预览面板使用安全的 React 节点渲染 Markdown，避免执行模型返回的 HTML。 */
export function MarkdownBlock({ content }: { content: string }) {
  try {
    return <div className="chat-markdown">{renderBlocks(Lexer.lex(content, { gfm: true, breaks: true }))}</div>;
  } catch {
    return <div className="chat-markdown">{content}</div>;
  }
}

function children(token: Token): Token[] {
  return 'tokens' in token && Array.isArray(token.tokens) ? token.tokens : [];
}

function safeHref(href: string | undefined): string | undefined {
  const value = href?.trim();
  if (!value) return undefined;
  return /^(https?:|mailto:)/i.test(value) || value.startsWith('/') || value.startsWith('#') ? value : undefined;
}

function renderInline(tokens: Token[]): ReactNode[] {
  return tokens.map((token, index) => {
    const key = `inline-${index}`;
    switch (token.type) {
      case 'text': return children(token).length > 0 ? <span key={key}>{renderInline(children(token))}</span> : (token as Tokens.Text).text;
      case 'escape': return (token as Tokens.Escape).text;
      case 'strong': return <strong key={key}>{renderInline(children(token))}</strong>;
      case 'em': return <em key={key}>{renderInline(children(token))}</em>;
      case 'del': return <del key={key}>{renderInline(children(token))}</del>;
      case 'codespan': return <code key={key} className="chat-markdown__inline-code">{(token as Tokens.Codespan).text}</code>;
      case 'br': return <br key={key} />;
      case 'link': {
        const link = token as Tokens.Link;
        const href = safeHref(link.href);
        return href ? <a key={key} href={href} target="_blank" rel="noreferrer">{renderInline(children(link))}</a> : <span key={key}>{renderInline(children(link))}</span>;
      }
      case 'image': {
        const image = token as Tokens.Image;
        const src = safeHref(image.href);
        return src ? <img key={key} src={src} alt={image.text} referrerPolicy="no-referrer" /> : <span key={key}>{image.text}</span>;
      }
      case 'html': return <span key={key}>{(token as Tokens.HTML).text}</span>;
      default: return children(token).length > 0 ? <span key={key}>{renderInline(children(token))}</span> : <span key={key}>{token.raw}</span>;
    }
  });
}

function renderTable(token: Tokens.Table) {
  return <div className="chat-markdown__table-wrap"><table><thead><tr>{token.header.map((cell, index) => <th key={index} className={cell.align ? `is-${cell.align}` : undefined}>{renderInline(cell.tokens)}</th>)}</tr></thead><tbody>{token.rows.map((row, rowIndex) => <tr key={rowIndex}>{row.map((cell, cellIndex) => <td key={cellIndex} className={cell.align ? `is-${cell.align}` : undefined}>{renderInline(cell.tokens)}</td>)}</tr>)}</tbody></table></div>;
}

function renderBlocks(tokens: Token[]): ReactNode[] {
  return tokens.map((token, index) => {
    const key = `block-${index}`;
    switch (token.type) {
      case 'space':
      case 'def': return null;
      case 'code': { const code = token as Tokens.Code; return <CodeBlock key={key} code={code.text} lang={code.lang} />; }
      case 'heading': { const heading = token as Tokens.Heading; const Tag = `h${Math.min(6, Math.max(1, heading.depth))}` as 'h1'; return <Tag key={key}>{renderInline(heading.tokens)}</Tag>; }
      case 'paragraph': return <p key={key}>{renderInline((token as Tokens.Paragraph).tokens)}</p>;
      case 'blockquote': return <blockquote key={key}>{renderBlocks((token as Tokens.Blockquote).tokens)}</blockquote>;
      case 'list': { const list = token as Tokens.List; const Tag = list.ordered ? 'ol' : 'ul'; return <Tag key={key} start={list.ordered && list.start !== '' ? list.start : undefined}>{list.items.map((item, itemIndex) => <li key={itemIndex} className={item.task ? 'chat-markdown__task' : undefined}>{item.task && <input type="checkbox" checked={Boolean(item.checked)} readOnly disabled />}{renderBlocks(item.tokens)}</li>)}</Tag>; }
      case 'table': return <div key={key}>{renderTable(token as Tokens.Table)}</div>;
      case 'hr': return <hr key={key} />;
      case 'html': return <pre key={key} className="chat-code__pre"><code>{(token as Tokens.HTML).text}</code></pre>;
      case 'text': return children(token).length > 0 ? <p key={key}>{renderInline(children(token))}</p> : <p key={key}>{(token as Tokens.Text).text}</p>;
      default: return children(token).length > 0 ? <div key={key}>{renderBlocks(children(token))}</div> : <p key={key}>{token.raw}</p>;
    }
  });
}

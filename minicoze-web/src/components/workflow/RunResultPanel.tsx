import type { ReactNode } from "react";
import { Lexer, type Token, type Tokens } from "marked";
import type { WorkflowRunResultState } from "../../types/workflow";
import {
  normalizeWorkflowNodeStatus,
  summarizeWorkflowRunResult,
  type WorkflowRunNodeResult,
} from "../../utils/workflowRunResult";
import { CodeBlock } from "../chat/CodeBlock";

type RunResultPanelProps = {
  result: WorkflowRunResultState;
  onClose: () => void;
};

function safeHref(href: string | undefined): string | undefined {
  const value = href?.trim();
  if (!value) return undefined;
  if (/^(https?:|mailto:)/i.test(value) || value.startsWith("/") || value.startsWith("#")) {
    return value;
  }
  return undefined;
}

function childTokens(token: Token): Token[] {
  return "tokens" in token && Array.isArray(token.tokens) ? token.tokens : [];
}

function renderInline(tokens: Token[]): ReactNode[] {
  return tokens.map((token, index) => {
    const key = `inline-${index}`;
    switch (token.type) {
      case "text":
        return childTokens(token).length > 0
          ? <span key={key}>{renderInline(childTokens(token))}</span>
          : (token as Tokens.Text).text;
      case "escape":
        return (token as Tokens.Escape).text;
      case "strong":
        return <strong key={key}>{renderInline(childTokens(token))}</strong>;
      case "em":
        return <em key={key}>{renderInline(childTokens(token))}</em>;
      case "del":
        return <del key={key}>{renderInline(childTokens(token))}</del>;
      case "codespan":
        return <code key={key}>{(token as Tokens.Codespan).text}</code>;
      case "br":
        return <br key={key} />;
      case "link": {
        const link = token as Tokens.Link;
        const href = safeHref(link.href);
        return href ? (
          <a key={key} href={href} target="_blank" rel="noreferrer">
            {renderInline(childTokens(link))}
          </a>
        ) : (
          <span key={key}>{renderInline(childTokens(link))}</span>
        );
      }
      case "image": {
        const image = token as Tokens.Image;
        const src = safeHref(image.href);
        return src ? (
          <img key={key} src={src} alt={image.text} referrerPolicy="no-referrer" />
        ) : (
          image.text
        );
      }
      case "html":
        return (token as Tokens.HTML).text;
      default:
        return childTokens(token).length > 0
          ? <span key={key}>{renderInline(childTokens(token))}</span>
          : token.raw;
    }
  });
}

function renderMarkdownBlocks(tokens: Token[]): ReactNode[] {
  return tokens.map((token, index) => {
    const key = `block-${index}`;
    switch (token.type) {
      case "space":
      case "def":
        return null;
      case "code":
        return (
          <CodeBlock
            key={key}
            code={(token as Tokens.Code).text}
            lang={(token as Tokens.Code).lang}
          />
        );
      case "heading": {
        const heading = token as Tokens.Heading;
        const Heading = `h${Math.min(6, Math.max(1, heading.depth))}` as
          | "h1"
          | "h2"
          | "h3"
          | "h4"
          | "h5"
          | "h6";
        return <Heading key={key}>{renderInline(heading.tokens)}</Heading>;
      }
      case "paragraph":
        return <p key={key}>{renderInline((token as Tokens.Paragraph).tokens)}</p>;
      case "blockquote":
        return (
          <blockquote key={key}>
            {renderMarkdownBlocks((token as Tokens.Blockquote).tokens)}
          </blockquote>
        );
      case "list": {
        const list = token as Tokens.List;
        const List = list.ordered ? "ol" : "ul";
        return (
          <List key={key} start={list.ordered && list.start !== "" ? list.start : undefined}>
            {list.items.map((item, itemIndex) => (
              <li key={itemIndex}>
                {item.task && (
                  <input type="checkbox" checked={Boolean(item.checked)} readOnly disabled />
                )}
                {renderMarkdownBlocks(item.tokens)}
              </li>
            ))}
          </List>
        );
      }
      case "table": {
        const table = token as Tokens.Table;
        return (
          <div key={key} className="workflow-run-output__table-wrap">
            <table>
              <thead>
                <tr>
                  {table.header.map((cell, cellIndex) => (
                    <th key={cellIndex}>{renderInline(cell.tokens)}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {table.rows.map((row, rowIndex) => (
                  <tr key={rowIndex}>
                    {row.map((cell, cellIndex) => (
                      <td key={cellIndex}>{renderInline(cell.tokens)}</td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        );
      }
      case "hr":
        return <hr key={key} />;
      case "html":
        return <p key={key}>{(token as Tokens.HTML).text}</p>;
      case "text":
        return childTokens(token).length > 0
          ? <p key={key}>{renderInline(childTokens(token))}</p>
          : <p key={key}>{(token as Tokens.Text).text}</p>;
      default:
        return childTokens(token).length > 0
          ? <div key={key}>{renderMarkdownBlocks(childTokens(token))}</div>
          : <p key={key}>{token.raw}</p>;
    }
  });
}

function MarkdownOutput({ content }: { content: string }) {
  try {
    const tokens = Lexer.lex(content, { gfm: true, breaks: true });
    return <div className="workflow-run-output__markdown">{renderMarkdownBlocks(tokens)}</div>;
  } catch {
    return <p className="workflow-run-output__text">{content}</p>;
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isImageUrl(value: string): boolean {
  return /^(https?:\/\/|data:image\/)\S+\.(png|jpe?g|gif|webp|svg)(\?\S*)?$/i.test(value)
    || value.startsWith("data:image/");
}

function StructuredOutput({ value, depth = 0 }: { value: unknown; depth?: number }) {
  if (depth > 3) return <span className="workflow-run-output__muted">内容层级过深</span>;
  if (value === null || value === undefined) {
    return <span className="workflow-run-output__muted">—</span>;
  }
  if (typeof value === "string") {
    return <span className="workflow-run-output__text">{value}</span>;
  }
  if (typeof value === "number" || typeof value === "boolean") {
    return <span>{String(value)}</span>;
  }
  if (Array.isArray(value)) {
    return (
      <ul className="workflow-run-output__list">
        {value.map((item, index) => (
          <li key={index}>
            <StructuredOutput value={item} depth={depth + 1} />
          </li>
        ))}
      </ul>
    );
  }
  if (isRecord(value)) {
    return (
      <dl className="workflow-run-output__object">
        {Object.entries(value).map(([key, item]) => (
          <div key={key}>
            <dt>{key}</dt>
            <dd><StructuredOutput value={item} depth={depth + 1} /></dd>
          </div>
        ))}
      </dl>
    );
  }
  return <span>{String(value)}</span>;
}

function ArrayOutput({ value }: { value: unknown[] }) {
  if (value.length === 0) {
    return <p className="workflow-run-output__muted">暂无数据</p>;
  }

  const records = value.filter(isRecord);
  if (records.length === value.length && records.length > 0) {
    const columns = Array.from(
      new Set(records.flatMap((record) => Object.keys(record))),
    ).slice(0, 8);
    return (
      <div className="workflow-run-output__table-wrap">
        <table>
          <thead>
            <tr>
              {columns.map((column) => <th key={column}>{column}</th>)}
            </tr>
          </thead>
          <tbody>
            {records.map((record, index) => (
              <tr key={index}>
                {columns.map((column) => (
                  <td key={column}><StructuredOutput value={record[column]} /></td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    );
  }

  return <StructuredOutput value={value} />;
}

function OutputValue({ value }: { value: unknown }) {
  if (isRecord(value) && value.type === "code" && typeof value.content === "string") {
    return (
      <CodeBlock
        code={value.content}
        lang={typeof value.language === "string" ? value.language : undefined}
      />
    );
  }
  if (isRecord(value) && value.type === "image" && typeof value.url === "string") {
    const src = safeHref(value.url);
    return src ? (
      <figure className="workflow-run-output__image">
        <img src={src} alt={typeof value.alt === "string" ? value.alt : "运行输出图片"} />
      </figure>
    ) : null;
  }
  if (typeof value === "string") {
    return isImageUrl(value)
      ? <figure className="workflow-run-output__image"><img src={value} alt="运行输出图片" /></figure>
      : <MarkdownOutput content={value} />;
  }
  if (Array.isArray(value)) return <ArrayOutput value={value} />;
  if (isRecord(value)) return <StructuredOutput value={value} />;
  return <p className="workflow-run-output__text">{String(value ?? "—")}</p>;
}

function formatDuration(value?: number): string {
  if (value === undefined) return "暂无数据";
  return value >= 1000 ? `${(value / 1000).toFixed(2)} 秒` : `${value} 毫秒`;
}

function formatMetric(value?: number): string {
  return value === undefined ? "暂无数据" : value.toLocaleString("zh-CN");
}

/** 单条节点记录卡片：主流程与循环体每轮共用同一套展示 */
function NodeResultCard({
  node,
  heading,
}: {
  node: WorkflowRunNodeResult;
  heading?: string;
}) {
  return (
    <article>
      <header>
        <strong>{heading ?? node.nodeId}</strong>
        {heading && <span>{node.nodeId}</span>}
        <span>{node.nodeType || "未知节点"}</span>
        <span>{statusText(node.status)}</span>
      </header>
      <div>
        <h4>输入</h4>
        {node.hasInput ? (
          <StructuredOutput value={node.input} />
        ) : (
          <span className="workflow-run-output__muted">暂无数据</span>
        )}
      </div>
      <div>
        <h4>输出</h4>
        {node.hasOutput ? (
          <StructuredOutput value={node.output} />
        ) : (
          <span className="workflow-run-output__muted">暂无数据</span>
        )}
      </div>
      <footer>
        <span>耗时 {formatDuration(node.durationMs)}</span>
        <span>
          错误 {node.error === undefined || node.error === null ? "暂无数据" : String(node.error)}
        </span>
      </footer>
    </article>
  );
}

function statusText(status: string | undefined): string {
  switch (status?.toLowerCase()) {
    case "pending":
      return "等待执行";
    case "running":
      return "工作流运行中";
    case "success":
    case "succeeded":
      return "工作流运行成功";
    case "failed":
    case "error":
      return "执行失败";
    case "skipped":
      return "未执行";
    default:
      return "暂无数据";
  }
}

export default function RunResultPanel({
  result,
  onClose,
}: RunResultPanelProps) {
  const data = "data" in result ? result.data : undefined;
  const summary = data === undefined ? null : summarizeWorkflowRunResult(data);
  const report = summary?.report;
  const displayedStatus = report?.status ?? (
    result.status === "running"
      ? "running"
      : result.status === "success"
        ? "success"
        : "failed"
  );

  /*
   * 循环体节点同一个 nodeId 会有多轮记录（后端按 iteration 1..N 落行），
   * 这里按 nodeId 分组、组内按 iteration 升序展示；主流程节点保持平铺。
   */
  const plainNodes: WorkflowRunNodeResult[] = [];
  const loopGroups = new Map<string, WorkflowRunNodeResult[]>();
  (summary?.nodes ?? []).forEach((node) => {
    if (node.iteration === undefined) {
      plainNodes.push(node);
      return;
    }
    const group = loopGroups.get(node.nodeId) ?? [];
    group.push(node);
    loopGroups.set(node.nodeId, group);
  });

  return (
    <aside
      className="workflow-run-result-panel"
      aria-live="polite"
    >
      <div className="workflow-run-result-panel__header">
        <div>
          <h2>运行结果</h2>
          <span
            className={`workflow-run-result-panel__status workflow-run-result-panel__status--${result.status}`}
          >
            {statusText(displayedStatus)}
          </span>
        </div>
        <div className="workflow-run-result-panel__actions">
          <button type="button" aria-label="关闭运行结果" onClick={onClose}>
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="m7 7 10 10M17 7 7 17" />
            </svg>
          </button>
        </div>
      </div>

      <div className="workflow-run-result-panel__body">
        {result.detailError && (
          <div className="workflow-run-result-panel__detail-unavailable" role="status">
            <strong>运行详情暂不可用</strong>
            <span>
              {result.detailError}。已保留工作流执行返回的结果，节点实时状态和统计暂不可用。
            </span>
          </div>
        )}

        {result.status === "running" && (
          <div className="workflow-run-result-panel__loading">
            <span className="workflow-run-result-panel__spinner" />
            <p>工作流正在执行，节点状态将随运行快照更新。</p>
          </div>
        )}

        {result.status === "error" && (
          <section className="workflow-run-result-panel__error">
            <h3>执行失败</h3>
            <p>{result.error || summary?.errorMessage || "工作流执行失败"}</p>
          </section>
        )}

        {summary && (
          <>
            <section className="workflow-run-result-section">
              <div className="workflow-run-result-section__title">
                <h3>最终输出</h3>
                {summary.primaryField && <span>{summary.primaryField}</span>}
              </div>
              <div className="workflow-run-output">
                {summary.primaryOutput === undefined || summary.primaryOutput === null ? (
                  <p className="workflow-run-output__muted">
                    {result.status === "running"
                      ? "等待最终输出…"
                      : `运行状态：${statusText(report?.status)}${
                          summary.errorMessage ? `；${summary.errorMessage}` : ""
                        }。后端未返回最终 result。`}
                  </p>
                ) : summary.primaryOutput === "" ? (
                  <p className="workflow-run-output__muted">最终结果为空</p>
                ) : (
                  <OutputValue value={summary.primaryOutput} />
                )}
              </div>
            </section>

            <section className="workflow-run-result-section">
              <h3>运行报告</h3>
              <div className="workflow-run-report">
                <div><span>运行状态</span><strong>{statusText(report?.status)}</strong></div>
                <div><span>总耗时</span><strong>{formatDuration(report?.durationMs)}</strong></div>
                <div><span>Token 消耗</span><strong>{formatMetric(report?.totalTokens)}</strong></div>
                <div><span>输入 Token</span><strong>{formatMetric(report?.promptTokens)}</strong></div>
                <div><span>输出 Token</span><strong>{formatMetric(report?.completionTokens)}</strong></div>
                <div><span>模型调用</span><strong>{formatMetric(report?.modelCalls)}</strong></div>
                <div><span>节点记录</span><strong>{formatMetric(report?.nodeCount)}</strong></div>
                <div><span>成功节点</span><strong>{formatMetric(report?.successNodes)}</strong></div>
                <div><span>失败节点数</span><strong>{formatMetric(report?.failedNodes)}</strong></div>
                <div><span>未执行节点</span><strong>{formatMetric(report?.skippedNodes)}</strong></div>
                <div><span>失败节点</span><strong>{summary.failedNodeId || "暂无数据"}</strong></div>
              </div>
            </section>

            <details className="workflow-run-debug">
              <summary>节点调试详情</summary>
              <div className="workflow-run-debug__list">
                {summary.nodes.length === 0 ? (
                  <p className="workflow-run-output__muted">暂无数据</p>
                ) : (
                  <>
                    {plainNodes.map((node) => (
                      <NodeResultCard key={`${node.id}-${node.seq ?? ""}`} node={node} />
                    ))}

                    {[...loopGroups.entries()].map(([nodeId, rows]) => {
                      const ordered = [...rows].sort(
                        (left, right) => (left.iteration ?? 0) - (right.iteration ?? 0)
                      );
                      const failed = ordered.filter(
                        (row) => normalizeWorkflowNodeStatus(row.status) === "failed"
                      ).length;
                      return (
                        <section className="workflow-run-loop-group" key={nodeId}>
                          <h4>
                            循环体节点 {nodeId} · 共 {ordered.length} 轮
                            {failed > 0 ? ` · 失败 ${failed} 轮` : ""}
                          </h4>
                          {ordered.map((row) => (
                            <NodeResultCard
                              key={`${nodeId}-${row.iteration}`}
                              node={row}
                              heading={`第 ${row.iteration} 轮`}
                            />
                          ))}
                        </section>
                      );
                    })}
                  </>
                )}
              </div>
            </details>
          </>
        )}
      </div>
    </aside>
  );
}

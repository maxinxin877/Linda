import type { WorkflowRunResultState } from "../../types/workflow";
import {
  formatRunResultValue,
  summarizeWorkflowRunResult,
} from "../../utils/workflowRunResult";

type RunResultPanelProps = {
  result: WorkflowRunResultState;
  onClose: () => void;
};

export default function RunResultPanel({
  result,
  onClose,
}: RunResultPanelProps) {
  const successData = result.status === "success" ? result.data : undefined;
  const summary =
    result.status === "success"
      ? summarizeWorkflowRunResult(successData)
      : null;

  return (
    <aside className="workflow-run-result-panel" aria-live="polite">
      <div className="workflow-run-result-panel__header">
        <div>
          <h2>运行结果</h2>
          <span
            className={`workflow-run-result-panel__status workflow-run-result-panel__status--${result.status}`}
          >
            {result.status === "running"
              ? "运行中"
              : result.status === "success"
                ? "运行成功"
                : "运行失败"}
          </span>
        </div>
        <button type="button" aria-label="关闭运行结果" onClick={onClose}>
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="m7 7 10 10M17 7 7 17" />
          </svg>
        </button>
      </div>

      <div className="workflow-run-result-panel__body">
        {result.status === "running" && (
          <div className="workflow-run-result-panel__loading">
            <span className="workflow-run-result-panel__spinner" />
            <p>正在执行工作流，请稍候…</p>
          </div>
        )}

        {result.status === "error" && (
          <section className="workflow-run-result-panel__error">
            <h3>执行失败</h3>
            <pre>{result.error}</pre>
          </section>
        )}

        {summary && (
          <>
            <section className="workflow-run-result-section">
              <div className="workflow-run-result-section__title">
                <h3>最终输出</h3>
                {summary.primaryField && <span>{summary.primaryField}</span>}
              </div>
              <pre>{formatRunResultValue(summary.primaryOutput)}</pre>
            </section>

            {summary.nodes.length > 0 && (
              <section className="workflow-run-result-section">
                <h3>节点执行详情</h3>
                <div className="workflow-run-node-results">
                  {summary.nodes.map((node, index) => (
                    <article key={`${node.id}-${index}`}>
                      <header>
                        <strong>{node.name || node.id}</strong>
                        {node.status && <span>{node.status}</span>}
                      </header>
                      {node.hasInput && (
                        <div>
                          <h4>输入</h4>
                          <pre>{formatRunResultValue(node.input)}</pre>
                        </div>
                      )}
                      {node.hasOutput && (
                        <div>
                          <h4>输出</h4>
                          <pre>{formatRunResultValue(node.output)}</pre>
                        </div>
                      )}
                      {node.error !== undefined && (
                        <div className="workflow-run-node-results__error">
                          <h4>错误</h4>
                          <pre>{formatRunResultValue(node.error)}</pre>
                        </div>
                      )}
                      {!node.hasInput &&
                        !node.hasOutput &&
                        node.error === undefined && (
                          <details>
                            <summary>节点原始数据</summary>
                            <pre>{formatRunResultValue(node.raw)}</pre>
                          </details>
                        )}
                    </article>
                  ))}
                </div>
              </section>
            )}

            {summary.logs !== undefined && (
              <section className="workflow-run-result-section">
                <h3>
                  执行日志{summary.logsField ? ` · ${summary.logsField}` : ""}
                </h3>
                <pre>{formatRunResultValue(summary.logs)}</pre>
              </section>
            )}

            {summary.duration && (
              <p className="workflow-run-result-panel__duration">
                耗时字段 {summary.duration.field}：
                {formatRunResultValue(summary.duration.value)}
              </p>
            )}

            <details className="workflow-run-result-json">
              <summary>完整 JSON 响应</summary>
              <pre>{formatRunResultValue(successData)}</pre>
            </details>
          </>
        )}
      </div>
    </aside>
  );
}

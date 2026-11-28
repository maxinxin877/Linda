import { useEffect, useState } from "react";
import { Alert, Button, Drawer, Input, Modal, Spin, Typography } from "antd";

import type { WorkflowVersionItem, WorkflowVersionList } from "../../api/workflow";
import { formatDateTime } from "../../utils/traceFormat";
import EmptyState from "../status/EmptyState";

const { Text } = Typography;

type PublishModalProps = {
  open: boolean;
  workflowName: string;
  loading: boolean;
  error: string | null;
  result: WorkflowVersionItem | null;
  onCancel: () => void;
  onConfirm: (note: string) => void;
  onShowVersions: () => void;
};

/** 发布确认弹窗：先保存草稿（由父组件保证），这里只收发布说明并展示真实返回 */
export function WorkflowPublishModal({
  open,
  workflowName,
  loading,
  error,
  result,
  onCancel,
  onConfirm,
  onShowVersions,
}: PublishModalProps) {
  const [note, setNote] = useState("");

  useEffect(() => {
    if (open) setNote("");
  }, [open]);

  return (
    <Modal
      open={open}
      title={result ? "发布成功" : "发布工作流"}
      onCancel={loading ? undefined : onCancel}
      maskClosable={!loading}
      footer={
        result
          ? [
              <Button key="close" onClick={onCancel}>
                关闭
              </Button>,
              <Button key="versions" type="primary" onClick={onShowVersions}>
                查看版本记录
              </Button>,
            ]
          : [
              <Button key="cancel" onClick={onCancel} disabled={loading}>
                取消
              </Button>,
              <Button
                key="confirm"
                type="primary"
                loading={loading}
                onClick={() => onConfirm(note)}
              >
                确认发布
              </Button>,
            ]
      }
    >
      {result ? (
        <div className="workflow-publish-result">
          <p>
            「{workflowName}」已发布，Agent 将使用这一版运行。
          </p>
          <dl>
            <div>
              <dt>版本号</dt>
              <dd>v{result.versionNo}</dd>
            </div>
            <div>
              <dt>节点数量</dt>
              <dd>{result.nodeCount}</dd>
            </div>
            <div>
              <dt>发布时间</dt>
              <dd>{formatDateTime(result.publishedAt)}</dd>
            </div>
          </dl>
        </div>
      ) : (
        <>
          <p className="workflow-publish-hint">发布后 Agent 才会使用新版本</p>
          <p>
            编辑器里的运行始终测试当前草稿；只有发布成功后，Agent
            调用才会切换到新版本。
          </p>
          <Input.TextArea
            value={note}
            onChange={(event) => setNote(event.target.value)}
            placeholder="本次发布说明（可选）"
            autoSize={{ minRows: 3, maxRows: 6 }}
            maxLength={200}
            showCount
          />
          {error && (
            <Alert
              type="error"
              showIcon
              message="发布失败"
              description={error}
              style={{ marginTop: 12 }}
            />
          )}
        </>
      )}
    </Modal>
  );
}

type VersionsDrawerProps = {
  open: boolean;
  loading: boolean;
  error: string | null;
  data: WorkflowVersionList | null;
  onClose: () => void;
  onRetry: () => void;
};

/** 版本记录：只读列表，接口没有分页/恢复/对比/删除能力，这里也不放对应按钮 */
export function WorkflowVersionsDrawer({
  open,
  loading,
  error,
  data,
  onClose,
  onRetry,
}: VersionsDrawerProps) {
  return (
    <Drawer
      open={open}
      onClose={onClose}
      title="版本记录"
      width={460}
      destroyOnClose
    >
      <div className="workflow-version-list">
        <div className="workflow-version-list__summary">
          共 {data?.total ?? 0} 个版本
        </div>

        {error && (
          <Alert
            type="error"
            showIcon
            message="版本记录加载失败"
            description={error}
            action={
              <Button size="small" onClick={onRetry}>
                重试
              </Button>
            }
          />
        )}

        {loading ? (
          <div className="workflow-version-list__state">
            <Spin />
            <Text type="secondary">正在加载版本记录…</Text>
          </div>
        ) : data && data.list.length === 0 ? (
          <EmptyState
            type="list"
            title="还没有发布版本"
            description="点击编辑器顶部的「发布」后，这里会出现版本记录"
          />
        ) : (
          (data?.list ?? []).map((version) => (
            <article className="workflow-version-item" key={version.versionId}>
              <header>
                <strong>v{version.versionNo}</strong>
                <span>{formatDateTime(version.publishedAt)}</span>
              </header>
              <p className={version.publishNote ? undefined : "is-empty"}>
                {version.publishNote || "未填写发布说明"}
              </p>
              <footer>{version.nodeCount} 个节点</footer>
            </article>
          ))
        )}
      </div>
    </Drawer>
  );
}

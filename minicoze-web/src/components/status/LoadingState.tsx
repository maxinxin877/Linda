import { Skeleton, Spin } from "antd";

type LoadingMode = "page" | "card" | "inline";

interface LoadingStateProps {
  mode?: LoadingMode;
  tip?: string;
  rows?: number;
}

export default function LoadingState({
  mode = "page",
  tip = "加载中...",
  rows = 4,
}: LoadingStateProps) {
  if (mode === "page") {
    return (
      <div style={{ padding: "24px" }}>
        <Skeleton active paragraph={{ rows }} />
      </div>
    );
  }

  if (mode === "card") {
    return (
      <div style={{ padding: "16px" }}>
        <Skeleton active paragraph={{ rows: 2 }} />
      </div>
    );
  }

  return (
    <div style={{ padding: "16px" }}>
      <Spin tip={tip}>
        <div style={{ height: "40px" }} />
      </Spin>
    </div>
  );
}

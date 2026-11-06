import { Button, Result } from "antd";
import { ReloadOutlined } from "@ant-design/icons";

export type ErrorType =
  | "network"
  | "server"
  | "permission"
  | "notfound"
  | "timeout"
  | "custom";

interface ErrorStateProps {
  type?: ErrorType;
  title?: string;
  description?: string;
  onRetry?: () => void;
}

const errorText: Record<
  ErrorType,
  {
    title: string;
    description: string;
    state: "error" | "500" | "404" | "403";
  }
> = {
  network: {
    title: "网络异常",
    description: "请检查网络连接后重试",
    state: "error",
  },
  server: {
    title: "服务暂不可用",
    description: "请稍后重试",
    state: "500",
  },
  permission: {
    title: "无权访问",
    description: "请联系管理员开通权限",
    state: "403",
  },
  notfound: {
    title: "资源不存在",
    description: "该资源可能已被删除",
    state: "404",
  },
  timeout: {
    title: "请求超时",
    description: "请稍后重试",
    state: "error",
  },
  custom: {
    title: "出错了",
    description: "发生未知错误",
    state: "error",
  },
};

export default function ErrorState({
  type = "network",
  title,
  description,
  onRetry,
}: ErrorStateProps) {
  const text = errorText[type];

  return (
    <Result
      status={text.state}
      title={title || text.title}
      subTitle={description || text.description}
      extra={
        onRetry && (
          <Button type="primary" icon={<ReloadOutlined />} onClick={onRetry}>
            重试
          </Button>
        )
      }
      style={{ padding: "40px 0" }}
    />
  );
}

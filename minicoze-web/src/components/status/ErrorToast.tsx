import { Alert } from "antd";
import "./ErrorToast.css";

type ErrorToastProps = {
  message: string;
  onDismiss?: () => void;
};

export default function ErrorToast({ message, onDismiss }: ErrorToastProps) {
  return (
    <div className="app-error-toast" role="alert">
      <Alert
        type="error"
        showIcon
        message="操作失败"
        description={message}
        closable={Boolean(onDismiss)}
        onClose={onDismiss}
      />
    </div>
  );
}

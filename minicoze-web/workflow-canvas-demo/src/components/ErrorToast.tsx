import '../styles/ErrorToast.css'

type ErrorToastProps = {
  message: string
  onDismiss?: () => void
}

export default function ErrorToast({
  message,
  onDismiss,
}: ErrorToastProps) {
  return (
    <div className="app-error-toast" role="alert">
      <svg
        className="app-error-toast__icon"
        viewBox="0 0 24 24"
        aria-hidden="true"
      >
        <path d="M12 3 2.8 19h18.4L12 3Z" />
        <path d="M12 9v4.5" />
        <path d="M12 17h.01" />
      </svg>

      <div className="app-error-toast__content">
        <strong>操作失败</strong>
        <p>{message}</p>
      </div>

      {onDismiss && (
        <button type="button" aria-label="关闭错误提示" onClick={onDismiss}>
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="m7 7 10 10M17 7 7 17" />
          </svg>
        </button>
      )}
    </div>
  )
}

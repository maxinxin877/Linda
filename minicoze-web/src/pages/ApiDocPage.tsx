// minicoze-web/src/pages/ApiDocPage.tsx
// API 文档页：内嵌 Knife4j UI。
// /api 已被 vite 代理到 8080（见 vite.config.ts），同源无 CORS 问题。
//
// ⚠️ iframe 能显示的前提：后端返回的 X-Frame-Options 必须是 SAMEORIGIN。
//    默认的 DENY 会让浏览器直接拦成「localhost 拒绝了我们的连接请求」。
//    已在 SecurityConfig 里改为 sameOrigin()；若将来前后端不同源部署，
//    这里会再次被拦，用右上角「新窗口打开」兜底。
//
// 遵循《MiniCoze UI 设计规范》§1.2 / §7.3：业务代码不写死颜色、圆角，一律取 theme token。
import { Alert, Button, Space, Typography, theme } from 'antd';
import { ApiOutlined } from '@ant-design/icons';

export default function ApiDocPage() {
  const { token } = theme.useToken();

  return (
    <div>
      <div style={{ marginBottom: token.marginMD }}>
        <Space align="center">
          <ApiOutlined style={{ fontSize: token.fontSizeHeading4, color: token.colorPrimary }} />
          <Typography.Title level={4} style={{ margin: 0 }}>
            API 文档
          </Typography.Title>
          <Button type="link" size="small" href="/api/doc.html" target="_blank" rel="noreferrer">
            新窗口打开
          </Button>
        </Space>
      </div>

      <Alert
        type="info"
        showIcon
        style={{ marginBottom: token.marginSM }}
        message="左上角下拉可切换分组，核心 D 的接口在「开放平台（Agent 运行 / API Key）」里"
        description="共 8 个接口：2 个 Agent 运行 + 6 个 API Key 管理。默认打开的是第一个分组，切到「开放平台」才能看到本模块接口。"
      />

      <iframe
        src="/api/doc.html"
        title="API 文档"
        style={{
          width: '100%',
          height: 'calc(100vh - 200px)',
          border: `1px solid ${token.colorBorderSecondary}`,
          // 规范 §4.2：卡片圆角 12px（AntD 的 borderRadiusLG 只有 8，弹窗才用它）
          borderRadius: 12,
          background: token.colorBgContainer
        }}
      />
    </div>
  );
}

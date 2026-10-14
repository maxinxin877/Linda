// minicoze-web/src/pages/HomePage.tsx
import { useEffect, useState } from 'react';
import { Alert, Card, Empty, Spin, Typography } from 'antd';
import { getHealth } from '../api/health';
import type { HealthData } from '../types/api';

/** 首页占位：仅验证 /api/health 连通性，接口失败显示 Empty 占位 */
function HomePage() {
  const [loading, setLoading] = useState(true);
  const [health, setHealth] = useState<HealthData | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    getHealth()
      .then((data) => setHealth(data))
      .catch(() => setFailed(true))
      .finally(() => setLoading(false));
  }, []);

  return (
    <Card title="miniCoze 基础框架">
      <Typography.Paragraph>
        前端 minicoze-web → 后端 minicoze-server(/api) → AI 服务 minicoze-ai(/ai)，本阶段不含任何业务逻辑。
      </Typography.Paragraph>
      {loading && <Spin />}
      {!loading && failed && <Empty description="后端未就绪（/api/health 调用失败）" />}
      {!loading && !failed && health && (
        <Alert type="success" showIcon message={`${health.service} · ${health.status}`} />
      )}
    </Card>
  );
}

export default HomePage
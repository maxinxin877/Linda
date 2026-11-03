// minicoze-web/src/pages/models/ModelsPage.tsx
import { useCallback, useEffect, useState } from 'react';
import { Card, Space, Tabs, Typography } from 'antd';
import ErrorBoundary from '@/components/status/ErrorBoundary';
import { modelApi } from '@/api/model';
import type { ModelProvider } from '@/types/model';
import ModelsTab from './ModelsTab';
import ProvidersTab from './ProvidersTab';

/**
 * 模型管理页（基础 D）。
 *
 * <p>两块内容：模型配置（日常维护）与服务商（内置只读 / 自定义可维护）。
 * 出参只含 apiKeyPrefix，页面不提供「查看完整 Key」的入口。
 */
export default function ModelsPage() {
  const [activeKey, setActiveKey] = useState('models');
  const [providers, setProviders] = useState<ModelProvider[]>([]);
  const [providersLoading, setProvidersLoading] = useState(true);
  const [providersFailed, setProvidersFailed] = useState(false);

  const reloadProviders = useCallback(async () => {
    setProvidersLoading(true);
    setProvidersFailed(false);
    try {
      // includeDisabled=true：筛选下拉需要能看到停用的服务商
      const result = await modelApi.listProviders({ includeDisabled: true });
      setProviders(result.list ?? []);
    } catch {
      setProvidersFailed(true);
    } finally {
      setProvidersLoading(false);
    }
  }, []);

  useEffect(() => {
    void reloadProviders();
  }, [reloadProviders]);

  return (
    <ErrorBoundary>
      <Space direction="vertical" size={24} style={{ width: '100%' }}>
        <div>
          <Typography.Title level={2} style={{ marginBottom: 8 }}>
            模型管理
          </Typography.Title>
          <Typography.Text type="secondary">
            维护平台可调用的大模型接入配置。API Key 加密入库且只显示前 4 位，任何接口都不会返回明文。
          </Typography.Text>
        </div>

        <Card styles={{ body: { paddingTop: 8 } }}>
          <Tabs
            activeKey={activeKey}
            onChange={setActiveKey}
            items={[
              {
                key: 'models',
                label: '模型配置',
                children: <ModelsTab providers={providers} />
              },
              {
                key: 'providers',
                label: '服务商',
                children: (
                  <ProvidersTab
                    providers={providers}
                    loading={providersLoading}
                    failed={providersFailed}
                    reloadProviders={() => void reloadProviders()}
                  />
                )
              }
            ]}
          />
        </Card>
      </Space>
    </ErrorBoundary>
  );
}

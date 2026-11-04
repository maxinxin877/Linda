import { useState, useEffect, useCallback } from 'react';
import { Typography, Button, Card, Space, message, Tag, Empty, Tooltip, Alert } from 'antd';
import { ArrowLeftOutlined, ReloadOutlined } from '@ant-design/icons';
import { useParams, useNavigate } from 'react-router-dom';
import { http } from '@/utils/request';

const { Title, Text } = Typography;

interface ChunkItem {
  chunkId: string;
  chunkOrd: number;
  content: string;
  charCount: number;
  enabled: boolean;
}

function ChunkManagePage() {
  const { docId } = useParams();
  const navigate = useNavigate();
  
  const [data, setData] = useState<ChunkItem[]>([]);
  const [loading, setLoading] = useState(true);

  // 1. 获取切片列表
  const fetchChunks = useCallback(async () => {
    try {
      setLoading(true);
      const res = await http.get<{ list: ChunkItem[]; total: number }>(`/documents/${docId}/chunks`);
      setData(res?.list || []);
    } catch (error) {
      message.error('获取切片列表失败');
      console.error('获取切片列表失败',error);
    } finally {
      setLoading(false);
    }
  }, [docId]);

  useEffect(() => {
    if (docId) fetchChunks();
  }, [docId, fetchChunks]);

  // 2. 重新切片：后端只允许「索引失败」的文档重新解析，READY 文档调用会返回 44002
  const handleReparse = async () => {
    try {
      const hide = message.loading('正在触发重新切片...', 0);
      await http.post(`/documents/${docId}/reparse`);
      hide(); // 关闭 loading
      message.success('已触发重新切片，请稍后刷新查看');
      // 重新拉取列表
      fetchChunks();
    } catch (error) {
      // 业务错误码已由 request 拦截器统一提示，这里只记录，避免双重弹窗
      console.error('触发重新切片失败', error);
    }
  };

  return (
    <div style={{ maxWidth: 1000, margin: '0 auto' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 24 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 16 }}>
          <Button type="text" icon={<ArrowLeftOutlined />} onClick={() => navigate(-1)} />
          <Title level={2} style={{ margin: 0 }}>切片管理</Title>
          <Text type="secondary">文档 ID: {docId}</Text>
        </div>
        
        <Space>
          <Tooltip title="仅「索引失败」的文档可重新解析；已就绪的文档调用会返回 44002">
            <Button 
              type="primary" 
              icon={<ReloadOutlined />}
              onClick={handleReparse}
            >
              重新切片
            </Button>
          </Tooltip>
        </Space>
      </div>

      <Alert
        type="info"
        showIcon
        style={{ marginBottom: 16 }}
        message="当前切片为只读"
        description="后端暂未开放切片的新增 / 编辑 / 删除接口（切片由索引流程自动生成）；需要调整内容请重新上传文档。"
      />

      {loading ? (
        <div style={{ textAlign: 'center', padding: '50px 0' }}>加载中...</div>
      ) : data.length === 0 ? (
        <Empty description="暂无切片数据" />
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
          {data.map((item) => (
            <Card 
              key={item.chunkId}
              title={
                <Space>
                  <Tag color="blue">切片 #{item.chunkOrd + 1}</Tag>
                  <Text type="secondary" style={{ fontSize: 12 }}>{item.charCount} 字符</Text>
                  {!item.enabled && <Tag color="error">已禁用</Tag>}
                </Space>
              }
              bodyStyle={{ padding: '16px 24px', background: '#fafafa' }}
            >
              <Text style={{ fontSize: 15, lineHeight: 1.6 }}>{item.content}</Text>
            </Card>
          ))}
        </div>
      )}
    </div>
  );
}

export default ChunkManagePage;

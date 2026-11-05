import { useState } from 'react';
import { Typography, Input, InputNumber, Button, Card, List, Tag, Progress, Space, Empty, Tooltip, message } from 'antd';
import { SearchOutlined, ArrowLeftOutlined, FileTextOutlined } from '@ant-design/icons';
import { useParams, useNavigate } from 'react-router-dom';
import { http } from '@/utils/request';

const { Title, Text, Paragraph } = Typography;

interface HitItem {
  chunkId: string;
  content: string;
  documentId: string;
  documentName: string;
  kbId: string;
  kbName: string;
  score: number;
}

function KnowledgeTestPage() {
  const { id } = useParams(); // 知识库 ID
  const navigate = useNavigate();
  
  const [query, setQuery] = useState('');
  const [loading, setLoading] = useState(false);
  const [hits, setHits] = useState<HitItem[]>([]);
  const [hasSearched, setHasSearched] = useState(false); // 标记是否搜索过
  // 相似度阈值：不同 embedding 模型的分值分布差异很大，阈值写死会让检索经常空结果
  const [minScore, setMinScore] = useState(0.1);

  // 发起检索请求
  const handleSearch = async () => {
    if (!query.trim()) {
      message.warning('请输入检索内容');
      return;
    }

    try {
      setLoading(true);
      setHasSearched(true);
      
      const res = await http.post<{ hits: HitItem[] }>(
        `/knowledge-bases/${id}/retrieve-test`,
        { query, topK: 5, minScore }
      );
      
      setHits(res?.hits || []);
    } catch (error) {
      console.error('检索失败', error);
      message.error('检索失败，请检查网络或接口配置');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div style={{ maxWidth: 1000, margin: '0 auto' }}>
      {/* 顶部操作区 */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 16, marginBottom: 24 }}>
        <Button type="text" icon={<ArrowLeftOutlined />} onClick={() => navigate(-1)} />
        <Title level={2} style={{ margin: 0 }}>检索测试</Title>
        <Text type="secondary">知识库 ID: {id}</Text>
      </div>

      {/* 搜索区 */}
      <Card bordered={false} style={{ marginBottom: 24, borderRadius: 12 }}>
        <Space.Compact style={{ width: '100%' }}>
          <Input 
            size="large" 
            placeholder="请输入你想测试的问题，例如：退货政策是什么？" 
            prefix={<SearchOutlined />} 
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onPressEnter={handleSearch}
          />
          <Tooltip title="相似度阈值：低于该分值的切片不返回">
            <InputNumber
              size="large"
              style={{ width: 160 }}
              min={0}
              max={1}
              step={0.05}
              value={minScore}
              onChange={(v) => setMinScore(typeof v === 'number' ? v : 0.1)}
              addonBefore="阈值"
            />
          </Tooltip>
          <Button size="large" type="primary" loading={loading} onClick={handleSearch}>
            立即检索
          </Button>
        </Space.Compact>
      </Card>

      {/* 结果展示区 */}
      <div>
        {!hasSearched ? (
          <Empty description="输入问题，测试你的知识库检索能力" style={{ marginTop: 60 }} />
        ) : hits.length === 0 ? (
          <Empty description="没有找到相关内容，试试其他关键词" style={{ marginTop: 60 }} />
        ) : (
          <List
            dataSource={hits}
            renderItem={(item, index) => (
              <Card 
                style={{ marginBottom: 16, borderRadius: 12 }}
                bodyStyle={{ padding: '24px' }}
              >
                {/* 头部：排名、文档名、分数 */}
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16 }}>
                  <Space>
                    <Tag color="blue">Top {index + 1}</Tag>
                    <Text strong><FileTextOutlined /> {item.documentName}</Text>
                  </Space>
                  <div style={{ width: 200, textAlign: 'right' }}>
                    <Text type="secondary" style={{ fontSize: 12, marginRight: 8 }}>相似度</Text>
                    <Tooltip title={`原始分值 ${item.score}`}>
                      <Progress 
                        percent={Number((item.score * 100).toFixed(2))} 
                        size="small" 
                        status="success"
                        style={{ width: 100, margin: 0 }} 
                      />
                    </Tooltip>
                  </div>
                </div>
                
                {/* 正文：切片内容 */}
                <Paragraph style={{ fontSize: 15, lineHeight: 1.6, background: '#fafafa', padding: 16, borderRadius: 8 }}>
                  {item.content}
                </Paragraph>
              </Card>
            )}
          />
        )}
      </div>
    </div>
  );
}

export default KnowledgeTestPage;
import { Button, Row, Col, Typography, Tag, Modal, Form, Input, Select, message } from 'antd';
import { DatabaseOutlined, PlusOutlined } from '@ant-design/icons';
import HoverCard from '@/components/cssComponents/HoverCard';
import { useEffect, useState, useCallback } from 'react';
import { http } from '@/utils/request';
import LoadingState from '@/components/status/LoadingState';
import EmptyState from '@/components/status/EmptyState';
import { Link } from 'react-router-dom';

const { Title, Text } = Typography;

interface KnowledgeBaseItems {
  kbId: string;
  name: string;
  description: string;
  documentCount: number;
  status: string;
}

function KnowledgePage() {
  const [isModalOpen, setIsModalOpen] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [form] = Form.useForm();
  
  const [data, setData] = useState<KnowledgeBaseItems[]>([]);
  const [loading, setLoading] = useState(true);

  // 1. 获取列表
  const fetchList = useCallback(async () => {
    try {
      setLoading(true);
      const res = await http.get<{ list: KnowledgeBaseItems[]; total: number }>(
        '/knowledge-bases',
        { params: { page: 1, pageSize: 20 } }
      );
      setData(res?.list || []);
    } catch (error) {
      console.error("获取列表失败", error);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    fetchList();
  }, [fetchList]);

  const handleOk = async () => {
    try {
      const values = await form.validateFields();
      setSubmitting(true);

      await http.post('/knowledge-bases', {
        name: values.name,
        description: values.description,
        embeddingModelId: values.embeddingModelId, 
      });
      
      message.success('新建知识库成功！');
      setIsModalOpen(false);
      form.resetFields();
      
      fetchList(); 

    } catch (error) {
      console.error('创建失败', error);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div>
      {/* 顶部标题和操作区 */}
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 24 }}>
        <Title level={2} style={{ margin: 0 }}>我的知识库</Title>
        <Button type="primary" size="large" icon={<PlusOutlined />} onClick={() => setIsModalOpen(true)}>
          新建知识库
        </Button>
      </div>

      {/* 列表渲染 */}
      {loading ? (
        <LoadingState mode='page' />
      ) : data.length === 0 ? (
        <EmptyState 
          type='list' 
          action={
            <Button type='primary' icon={<PlusOutlined />} onClick={() => setIsModalOpen(true)}>
              新建第一个知识库
            </Button> 
          }
        />
      ) : (
        <Row gutter={[24, 24]}>
          {data.map((item) => (
            <Col xs={24} sm={12} lg={8} xl={6} key={item.kbId}>
              <Link to={`/app/knowledge/${item.kbId}`}>
                <HoverCard 
                  bodyStyle={{ padding: '0', justifyContent: 'flex-start' }}
                  style={{ height: 'auto', width: '100%' }}
                >
                  <div style={{ padding: '20px', textAlign: 'left' }}>
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12 }}>
                      <div style={{ display: 'flex', alignItems: 'center', gap: 8, flex: 1, minWidth: 0 }}>
                        <DatabaseOutlined style={{ color: '#ed9ac6', fontSize: 20 }} />
                        <Text strong style={{ fontSize: 16, flex: 1, minWidth: 0, textAlign: 'left' }} ellipsis={{ tooltip: item.name }}>
                          {item.name}
                        </Text>
                      </div>
                      <Tag color="#ed9ac6" style={{ color: '#fff', flexShrink: 0 }}>
                        {item.documentCount || 0} 个文档
                      </Tag>
                    </div>
                    <Text type="secondary" style={{ display: '-webkit-box', WebkitLineClamp: 2, WebkitBoxOrient: 'vertical', overflow: 'hidden', fontSize: 13 }}>
                      {item.description || '暂无描述'}
                    </Text>
                  </div>
                </HoverCard>
              </Link>
            </Col>
          ))}
        </Row>
      )}

      {/* 知识库弹窗 */}
      <Modal
        title="新建知识库"
        open={isModalOpen}
        onOk={handleOk}
        confirmLoading={submitting}
        onCancel={() => {
          setIsModalOpen(false);
          form.resetFields();
        }}
        okText="确认创建"
        cancelText="取消"
        width={520}
      >
        <Form layout="vertical" form={form} style={{ marginTop: 24 }}>
          <Form.Item label="知识库名称" name="name" rules={[{ required: true, message: '请输入知识库名称' }]}>
            <Input placeholder="请输入知识库名称" maxLength={64} />
          </Form.Item>
          
          <Form.Item label="知识库描述" name="description">
            <Input.TextArea placeholder="请输入知识库描述（可选）" rows={3} maxLength={200} />
          </Form.Item>

          {/*向量模型下拉框 */}
          <Form.Item 
            label="向量模型 (Embedding Model)" 
            name="embeddingModelId" 
            rules={[{ required: true, message: '请选择向量模型' }]}
            initialValue="1900000000000000001" // 默认选中第一个，方便测试
          >
            <Select placeholder="请选择向量模型">
              <Select.Option value="1900000000000000001">
                text-embedding-v4 (1024维) - 推荐
              </Select.Option>
              <Select.Option value="1900000000000000002">
                text-embedding-v3 (1536维)
              </Select.Option>
            </Select>
          </Form.Item>
        </Form>
      </Modal>
    </div>
  );
}

export default KnowledgePage;
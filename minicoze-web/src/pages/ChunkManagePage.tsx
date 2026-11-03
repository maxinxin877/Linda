import { useState, useEffect, useCallback } from 'react';
import { Typography, Button, Card, Space, message, Tag, Empty, Modal, Form, Input } from 'antd';
import { EditOutlined, DeleteOutlined, ArrowLeftOutlined, PlusOutlined } from '@ant-design/icons';
import { useParams, useNavigate } from 'react-router-dom';
import { http } from '@/utils/request';
import { ConfirmDelete } from '@/utils/confirm';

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

  const [isModalOpen, setIsModalOpen] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  // 如果是 null，代表当前是“新增”；如果有值，代表当前是“编辑”
  const [editingChunk, setEditingChunk] = useState<ChunkItem | null>(null); 
  const [form] = Form.useForm();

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

  // 2. 点击“新增”按钮
  const handleAdd = () => {
    setEditingChunk(null); // 清空当前编辑的对象，代表是新增
    form.resetFields();    // 清空表单
    setIsModalOpen(true);
  };

  // 3. 点击“编辑”按钮
  const handleEdit = (item: ChunkItem) => {
    setEditingChunk(item);
    form.setFieldsValue({ content: item.content }); 
    setIsModalOpen(true);
  };

  // 4. 提交（新增和编辑共用一个提交函数）
  const handleOk = async () => {
    try {
      const values = await form.validateFields();
      setSubmitting(true);

      if (editingChunk) {
        // 编辑模式：发 PUT 请求
        await http.put(`/documents/chunks/${editingChunk.chunkId}`, {
          content: values.content,
        });
        message.success('切片修改成功');
      } else {
        // 新增模式：发 POST 请求
        await http.post(`/documents/${docId}/chunks`, {
          content: values.content,
        });
        message.success('切片新增成功');
      }

      setIsModalOpen(false);
      form.resetFields();
      fetchChunks();
    } catch (error) {
      console.error('操作失败', error);
      message.error(editingChunk ? '修改失败' : '新增失败');
    } finally {
      setSubmitting(false);
    }
  };

  // 5. 删除切片
  const handleDelete = (chunkId: string) => {
    ConfirmDelete(async () => {
      try {
        await http.delete(`/documents/chunks/${chunkId}`);
        message.success('切片已删除');
        fetchChunks();
      } catch (error) {
        message.error('删除失败');
        console.error('删除失败',error);
      }
    }, '确认删除该切片？', '删除后可能会影响 AI 的检索结果，确定要继续吗？');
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
          <Button type="default" icon={<PlusOutlined />} onClick={handleAdd}>
            新增切片
          </Button>
          <Button 
            type="primary" 
            onClick={async () => {
                try {
                    const hide = message.loading('正在触发重新切片...', 0);
                    
                    await http.post(`/documents/${docId}/reparse`);
                    
                    hide(); // 关闭 loading
                    message.success('已触发重新切片，请稍后刷新查看');
                    
                    // 重新拉取列表
                    fetchChunks();
                    } catch (error) {
                    message.error('触发失败，请检查网络');
                    console.error('触发重新切片失败', error);
                    }
            }}
        >
            重新切片
        </Button>
        </Space>
      </div>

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
              extra={
                <Space>
                  <Button type="text" size="small" icon={<EditOutlined />} onClick={() => handleEdit(item)}>编辑</Button>
                  <Button type="text" size="small" danger icon={<DeleteOutlined />} onClick={() => handleDelete(item.chunkId)}>删除</Button>
                </Space>
              }
              bodyStyle={{ padding: '16px 24px', background: '#fafafa' }}
            >
              <Text style={{ fontSize: 15, lineHeight: 1.6 }}>{item.content}</Text>
            </Card>
          ))}
        </div>
      )}

      {/* 根据 editingChunk 自动切换文案 */}
      <Modal
        title={editingChunk ? `编辑切片 #${editingChunk.chunkOrd + 1}` : '新增切片'}
        open={isModalOpen}
        onOk={handleOk}
        confirmLoading={submitting}
        onCancel={() => {
          setIsModalOpen(false);
          form.resetFields();
        }}
        okText={editingChunk ? '保存修改' : '确认新增'}
        cancelText="取消"
        width={720}
      >
        <Form layout="vertical" form={form} style={{ marginTop: 24 }}>
          <Form.Item 
            label="切片内容" 
            name="content" 
            rules={[{ required: true, message: '切片内容不能为空' }]}
          >
            <Input.TextArea 
              rows={10} 
              placeholder={editingChunk ? "请输入修改后的切片内容..." : "请输入要新增的切片内容..."} 
            />
          </Form.Item>
        </Form>
      </Modal>
    </div>
  );
}

export default ChunkManagePage;
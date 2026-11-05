import { useState, useEffect, useCallback } from 'react';
import { Typography, Button, Card, Space, message, Tag, Empty, Modal, Form, Input, Switch, Tooltip, Alert } from 'antd';
import { EditOutlined, DeleteOutlined, ArrowLeftOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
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
  // null = 新增模式；有值 = 编辑模式
  const [editingChunk, setEditingChunk] = useState<ChunkItem | null>(null);
  const [form] = Form.useForm();

  // 1. 获取切片列表
  const fetchChunks = useCallback(async () => {
    try {
      setLoading(true);
      const res = await http.get<{ list: ChunkItem[]; total: number }>(`/documents/${docId}/chunks?page=1&pageSize=100`);
      setData(res?.list || []);
    } catch (error) {
      message.error('获取切片列表失败');
      console.error('获取切片列表失败', error);
    } finally {
      setLoading(false);
    }
  }, [docId]);

  useEffect(() => {
    if (docId) fetchChunks();
  }, [docId, fetchChunks]);

  // 2. 新增
  const handleAdd = () => {
    setEditingChunk(null);
    form.resetFields();
    form.setFieldsValue({ enabled: true });
    setIsModalOpen(true);
  };

  // 3. 编辑
  const handleEdit = (item: ChunkItem) => {
    setEditingChunk(item);
    form.setFieldsValue({ content: item.content, enabled: item.enabled });
    setIsModalOpen(true);
  };

  // 4. 提交（新增 / 编辑共用）
  const handleOk = async () => {
    try {
      const values = await form.validateFields();
      setSubmitting(true);

      if (editingChunk) {
        // 编辑模式：PUT /documents/chunks/{chunkId}
        // 🔴 后端会在同一事务里重算向量（内容变了向量必须跟着变）
        await http.put(`/documents/chunks/${editingChunk.chunkId}`, {
          content: values.content,
        });
        message.success('切片修改成功');
      } else {
        // 新增模式：POST /documents/{docId}/chunks
        await http.post(`/documents/${docId}/chunks`, {
          content: values.content,
          enabled: values.enabled !== false,
        });
        message.success('切片新增成功');
      }

      setIsModalOpen(false);
      form.resetFields();
      fetchChunks();
    } catch (error) {
      // 业务错误码（44002 状态非法 / 40400 不存在）已由 request 拦截器统一提示
      console.error('切片操作失败', error);
    } finally {
      setSubmitting(false);
    }
  };

  // 5. 启用 / 禁用
  const handleToggleEnabled = async (item: ChunkItem, enabled: boolean) => {
    try {
      await http.patch(`/documents/chunks/${item.chunkId}/enabled`, { enabled });
      message.success(enabled ? '切片已启用' : '切片已禁用（不再参与检索召回）');
      fetchChunks();
    } catch (error) {
      message.error('操作失败');
      console.error('切换切片启用状态失败', error);
    }
  };

  // 6. 删除切片
  const handleDelete = (chunkId: string) => {
    ConfirmDelete(async () => {
      try {
        await http.delete(`/documents/chunks/${chunkId}`);
        message.success('切片已删除');
        fetchChunks();
      } catch (error) {
        console.error('删除切片失败', error);
      }
    }, '确认删除该切片？', '删除后该切片内容与向量都会被移除，将不再参与检索召回。');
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
          <Tooltip title="仅「索引失败」的文档可重新解析；已就绪的文档调用会返回 44002">
            <Button
              type="primary"
              icon={<ReloadOutlined />}
              onClick={async () => {
                try {
                  const hide = message.loading('正在触发重新切片...', 0);
                  await http.post(`/documents/${docId}/reparse`);
                  hide();
                  message.success('已触发重新切片，请稍后刷新查看');
                  fetchChunks();
                } catch (error) {
                  console.error('触发重新切片失败', error);
                }
              }}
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
        message="手工修改会同步重算向量"
        description="新增 / 编辑切片时，后端会在同一事务里写入向量（维度与知识库冻结值一致），修改后即可被检索召回；禁用切片只是不参与召回，内容与向量仍然保留。注意：重新切片会按原文重建全部切片，手工修改会被覆盖。"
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
              extra={
                <Space>
                  <Space size={4}>
                    <Text type="secondary" style={{ fontSize: 12 }}>启用</Text>
                    <Switch
                      size="small"
                      checked={item.enabled}
                      onChange={(checked) => handleToggleEnabled(item, checked)}
                    />
                  </Space>
                  <Button type="text" size="small" icon={<EditOutlined />} onClick={() => handleEdit(item)}>编辑</Button>
                  <Button type="text" size="small" danger icon={<DeleteOutlined />} onClick={() => handleDelete(item.chunkId)}>删除</Button>
                </Space>
              }
              styles={{ body: { padding: '16px 24px', background: '#fafafa' } }}
            >
              <Text style={{ fontSize: 15, lineHeight: 1.6 }}>{item.content}</Text>
            </Card>
          ))}
        </div>
      )}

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
              placeholder={editingChunk ? '请输入修改后的切片内容...' : '请输入要新增的切片内容...'}
            />
          </Form.Item>
          {!editingChunk && (
            <Form.Item label="是否启用" name="enabled" valuePropName="checked">
              <Switch checkedChildren="启用" unCheckedChildren="禁用" />
            </Form.Item>
          )}
        </Form>
      </Modal>
    </div>
  );
}

export default ChunkManagePage;

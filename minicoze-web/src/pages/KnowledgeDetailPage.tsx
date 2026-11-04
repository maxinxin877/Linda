import { useState, useEffect, useCallback } from 'react';
import { Typography, Button, Table, Tag, Space, message } from 'antd';
import { ArrowLeftOutlined, ExperimentOutlined } from '@ant-design/icons';
import { useParams, useNavigate } from 'react-router-dom';
import type { ColumnsType } from 'antd/es/table';
import { http } from '@/utils/request'; 
import FileUploader from '@/components/FileUploader';
import { ConfirmDelete } from '@/utils/confirm'; 

const { Title, Text } = Typography;

interface DocItem {
  docId: string;
  originalName: string;
  fileType: string;
  fileSize: number;
  status: 'UPLOADED' | 'PARSING' | 'CHUNKING' | 'EMBEDDING' | 'READY' | 'FAILED';
  totalChunks: number;
  createdAt: string;
}

function KnowledgeDetailPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  
  const [data, setData] = useState<DocItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [kbInfo, setKbInfo] = useState<{ name: string; description: string } | null>(null);

  const fetchData = useCallback(async () => {
    try {
      setLoading(true);
      const infoRes = await http.get<{ name: string; description: string }>(`/knowledge-bases/${id}`);
      setKbInfo(infoRes);

      const docRes = await http.get<{ list: DocItem[]; total: number }>(
        `/knowledge-bases/${id}/documents`,
        { params: { page: 1, pageSize: 20 } }
      );
      setData(docRes?.list || []);
    } catch (error) {
      console.error('获取数据失败', error);
      message.error('获取数据失败，请检查 Apifox 配置或网络');
    } finally {
      setLoading(false);
    }
  }, [id]);

  useEffect(() => {
    if (id) {
      fetchData();
    }
  }, [id, fetchData]); 

  const formatSize = (bytes: number) => {
    if (bytes === 0) return '0 B';
    const k = 1024;
    const sizes = ['B', 'KB', 'MB', 'GB'];
    const i = Math.floor(Math.log(bytes) / Math.log(k));
    return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i];
  };

  const renderStatus = (status: string) => {
    switch (status) {
      case 'READY': return <Tag color="success">就绪</Tag>;
      case 'PARSING':
      case 'CHUNKING':
      case 'EMBEDDING': return <Tag color="processing">解析中</Tag>;
      case 'FAILED': return <Tag color="error">失败</Tag>;
      default: return <Tag>未知</Tag>;
    }
  };

  // 文档删除函数
  const handleDelete = (docId: string) => {
    ConfirmDelete(async () => {
      try {
        setLoading(true);
        // 调用删除文档接口
        await http.delete(`/documents/${docId}`);
        message.success('文档删除成功');
        fetchData();
      } catch (error) {
        message.error('删除失败，请重试');
        console.error('删除文档失败', error);
      } finally {
        setLoading(false);
      }
    }, '确认删除该文档？', '删除后，该文档及所有相关的切片将被永久移除，确定要继续吗？');
  };

  const columns: ColumnsType<DocItem> = [
    { title: '文档名称', dataIndex: 'originalName', key: 'originalName', ellipsis: true },
    { title: '格式', dataIndex: 'fileType', key: 'fileType', render: (text) => <Tag>{text ? text.toUpperCase() : '未知'}</Tag> },
    { title: '大小', dataIndex: 'fileSize', key: 'fileSize', render: (size) => formatSize(size) },
    { title: '解析状态', dataIndex: 'status', key: 'status', render: (status) => renderStatus(status) },
    { title: '切片数', dataIndex: 'totalChunks', key: 'totalChunks' },
    { title: '上传时间', dataIndex: 'createdAt', key: 'createdAt', render: (time) => time ? time.replace('T', ' ') : '-' },
    {
      title: '操作',
      key: 'action',
      render: (_, record) => (
        <Space size="middle">
          <Button 
            type="link" 
            size="small" 
            onClick={() => navigate(`/app/knowledge/documents/${record.docId}/chunks`)}
          >
            切片管理
          </Button>
          <Button 
            type="link" 
            size="small" 
            danger 
            onClick={() => handleDelete(record.docId)} // 绑定删除函数
          >
            删除
          </Button>
        </Space>
      ),
    },
  ];

  return (
    <div>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 24 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 16 }}>
          <Button type="text" icon={<ArrowLeftOutlined />} onClick={() => navigate('/app/knowledge')} />
          <Title level={2} style={{ margin: 0 }}>
            {kbInfo?.name || '知识库详情'}
          </Title>
          <Text type="secondary">知识库 ID: {id}</Text>
        </div>
        
         <Space size="middle">
          {/* 去检索测试页的入口 */}
          <Button 
            type="default" 
            icon={<ExperimentOutlined />} 
            onClick={() => navigate(`/app/knowledge/test/${id}`)}
          >
            检索测试
          </Button>

          {/* 上传按钮 */}
        <FileUploader
          type="file"
          buttonText="上传文档"
          onSuccess={async (fileInfo) => {
            console.log('拿到 fileId 了：', fileInfo.fileId);
            
            try {
              // 调登记接口
              await http.post(`/knowledge-bases/${id}/documents`, {
                fileAssetId: fileInfo.fileId, 
                originalName: fileInfo.fileName,
              });
              message.success('文档已成功登记到知识库！');
            } catch (error) {
              message.error('文档登记失败');
              console.error('文档登记失败',error);
            }
            fetchData(); 
          }}
        />
        </Space>
      </div>

      <Table
        columns={columns}
        dataSource={data}
        rowKey="docId" 
        loading={loading} 
        scroll={{ x: 'max-content' }} 
        pagination={{ pageSize: 10, showSizeChanger: false }} 
        style={{ background: '#fff', borderRadius: 8 }} 
      />
    </div>
  );
}

export default KnowledgeDetailPage;
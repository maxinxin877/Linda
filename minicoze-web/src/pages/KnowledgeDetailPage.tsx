import { useState, useEffect, useCallback } from 'react';
import { Typography, Button, Table, Tag, Space, message } from 'antd';
import { ArrowLeftOutlined, ExperimentOutlined } from '@ant-design/icons';
import { useParams, useNavigate } from 'react-router-dom';
import type { ColumnsType } from 'antd/es/table';
import { http, ApiError } from '@/utils/request'; 
import FileUploader from '@/components/FileUploader';
import { ConfirmDelete } from '@/utils/confirm'; 

const { Title, Text } = Typography;

interface DocItem {
  docId: string;
  originalName: string;
  fileType: string;
  fileSize: number;
  status: 'UPLOADED' | 'PARSING' | 'CHUNKING' | 'EMBEDDING' | 'READY' | 'FAILED';
  /** 索引状态（与 status 同值，轮询用） */
  indexStatus?: string;
  /** 失败原因（脱敏，后端仅失败时给值） */
  failedReason?: string | null;
  /** 失败阶段 PARSING/CHUNKING/EMBEDDING */
  errorStage?: string | null;
  totalChunks: number;
  createdAt: string;
}

/** 索引状态轮询返回（GET /documents/{docId}/index-status） */
interface IndexStatus {
  docId: string;
  status: string;
  failedReason?: string | null;
  errorStage?: string | null;
  progress?: { stage: string; totalChunks: number; embeddedChunks: number };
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
        // pageSize 取后端上限 100：表格是本地分页，一次取全量，避免第 21 条以后看不到
        { params: { page: 1, pageSize: 100 } }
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

  // 登记后轮询索引状态：UPLOADED → PARSING → CHUNKING → EMBEDDING → READY / FAILED
  // 后端索引是异步的，登记接口立刻返回时文档还停在 UPLOADED
  const waitForIndex = async (docId: string): Promise<IndexStatus> => {
    for (let i = 0; i < 40; i++) {
      const st = await http.get<IndexStatus>(`/documents/${docId}/index-status`);
      if (st.status === 'READY' || st.status === 'FAILED') return st;
      await new Promise((resolve) => setTimeout(resolve, 1500));
    }
    throw new Error('索引超时，请稍后刷新查看');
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
    {
      title: '失败原因',
      dataIndex: 'failedReason',
      key: 'failedReason',
      width: 200,
      ellipsis: true,
      render: (reason: string | null, record) =>
        record.status === 'FAILED' ? (reason || record.errorStage || '未知') : '-',
    },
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
              // 调登记接口：后端契约字段是 fileId / fileName / fileUrl（三个都必填）
              // ⚠️ 后端实际返回的是扁平的 DocVO（data.docId），不是 {doc:{...}}；
              //    两种形状都兼容取，避免取不到 docId 就不轮询索引（切片数永远 0）。
              const res = await http.post<{ docId?: string; doc?: { docId: string } }>(
                `/knowledge-bases/${id}/documents`,
                {
                  fileId: fileInfo.fileId,
                  fileName: fileInfo.fileName,
                  fileUrl: fileInfo.fileUrl,
                }
              );
              message.success('文档已成功登记到知识库！');

              // 索引是异步的：轮询到 READY / FAILED 再刷新列表
              const docId = res?.docId ?? res?.doc?.docId;
              if (docId) {
                const st = await waitForIndex(docId);
                if (st.status === 'READY') {
                  message.success(`索引完成，共 ${st.progress?.totalChunks ?? 0} 个切片`);
                } else {
                  message.error(`索引失败：${st.failedReason || st.errorStage || '未知原因'}`);
                }
              }
            } catch (error) {
              // 业务错误码与 HTTP 错误已由 request 拦截器统一提示，这里只记录，避免双重弹窗
              console.error('文档登记失败', error);
              // 44005 = 同库同 file_hash 重复登记（后端幂等，data 里带原 docId）
              if (error instanceof ApiError && error.code === 44005) {
                message.info('该文档已在此知识库中，无需重复上传');
              }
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
// src/pages/FileListPage.tsx
import { useState, useEffect, useMemo } from 'react';
import { Typography, Table, Tag, Space, Button, message, Tabs, Input } from 'antd';
import { DownloadOutlined, DeleteOutlined, EyeOutlined, SearchOutlined} from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import type { FileItem } from '@/types/file'; 
import FileUploader from '@/components/FileUploader';
import { http } from '@/utils/request';
import { ConfirmDelete } from '@/utils/confirm'; 

const { Title } = Typography;

function FileListPage() {
  const [debouncedSearchText, setDebouncedSearchText] = useState('');
  const [data, setData] = useState<FileItem[]>([]);
  const [loading, setLoading] = useState(true);
  
  // 搜索和分类筛选的状态
  const [searchText, setSearchText] = useState('');
  const [activeTab, setActiveTab] = useState('all');

   useEffect(() => {
    if (!searchText) {
      setDebouncedSearchText('');
      setLoading(false);
      return;
    }

    setLoading(true); 
    
    const timer = setTimeout(() => {
      setDebouncedSearchText(searchText);
      setLoading(false); 
    }, 3000);

    return () => clearTimeout(timer);
  }, [searchText]);

  const filteredData = useMemo(() => {
    return data.filter((item) => {
      const matchSearch = item.fileName.toLowerCase().includes(debouncedSearchText.toLowerCase());
      const matchTab = activeTab === 'all' || item.fileType === activeTab;
      return matchSearch && matchTab;
    });
  }, [data, debouncedSearchText, activeTab]);

  const fetchFiles = async () => {
    try {
      setLoading(true);
      const res = await http.get<FileItem[]>('/upload/files');
      setData(res || []); 
    } catch (error) {
      console.error('获取文件失败', error);
      message.error('获取文件列表失败');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    fetchFiles();
  }, []);

  const formatSize = (bytes: number) => {
    if (bytes === 0) return '0 B';
    const k = 1024;
    const sizes = ['B', 'KB', 'MB', 'GB'];
    const i = Math.floor(Math.log(bytes) / Math.log(k));
    return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i];
  };

    const renderType = (type: string) => {
    const map: Record<string, { color: string; text: string }> = {
      avatar: { color: 'green', text: '头像' },
      image: { color: 'purple', text: '图片' },
      file: { color: 'blue', text: '文档/文件' }, 
    };
    return <Tag color={map[type]?.color}>{map[type]?.text || '未知'}</Tag>;
  };


  const columns: ColumnsType<FileItem> = [
    { title: '文件名称', dataIndex: 'fileName', key: 'fileName', ellipsis: true },
    { title: '分类', dataIndex: 'fileType', key: 'fileType', render: (text) => renderType(text) },
    { title: '大小', dataIndex: 'fileSize', key: 'fileSize', render: (size) => formatSize(size) },
    { title: '上传时间', dataIndex: 'createdAt', key: 'createdAt',  render: (time) => time ? time.replace('T', ' ') : '-'  },
    {
      title: '操作',
      key: 'action',
      render: (_, record) => (
        <Space size="middle">
          <Button type="link" size="small" icon={<EyeOutlined />} onClick={() => message.info('预览待开发')}>预览</Button>
          <Button type="link" size="small" icon={<DownloadOutlined />} onClick={() => window.open(record.fileUrl)}>下载</Button>
          <Button 
            type="link" 
            size="small" 
            danger 
            icon={<DeleteOutlined />} 
            onClick={() => {
              ConfirmDelete(async () => { // 
                try {
                  setLoading(true);
                  await http.delete(`/upload/files/${record.id}`);
                  message.success('删除成功');
                  fetchFiles(); 
                } catch (error) {
                  message.error('删除失败');
                  console.error('删除失败', error);
                } finally {
                  setLoading(false);
                }
              }, '确认删除该文件？', '该文件可能已被关联到知识库或对话中，删除后将无法恢复，确定要继续吗？');
            }}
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
        <Title level={2} style={{ margin: 0 }}>文件资源</Title>
        
        <Space size="middle">
          <Input 
            placeholder="搜索文件名..." 
            prefix={<SearchOutlined />} 
            style={{ width: 250 }} 
            allowClear
            value={searchText} 
            onChange={(e) => setSearchText(e.target.value)} 
          />
          <FileUploader
            type="file"
            buttonText="上传文件"
            onSuccess={() => {
              message.success('文件上传成功，准备刷新列表');
              fetchFiles();
            }}
          />
        </Space>
      </div>

      <Tabs 
        defaultActiveKey="all"
        items={[
          { key: 'all', label: '全部文件' },
          { key: 'file', label: '文档' },  
          { key: 'image', label: '图片' },
          { key: 'avatar', label: '头像' },
        ]}
        style={{ marginBottom: 16 }}
        onChange={(key) => setActiveTab(key)} 
      />

      <Table
        columns={columns}
        dataSource={filteredData} // 6. 表格数据换成过滤后的数据
        rowKey="id"
        loading={loading}
        scroll={{ x: 'max-content' }}
        pagination={{ pageSize: 10, showSizeChanger: false }}
        style={{ background: '#fff', borderRadius: 8 }}
      />
    </div>
  );
}

export default FileListPage;
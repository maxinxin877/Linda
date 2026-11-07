// src/pages/FileListPage.tsx
import { useState, useEffect, useMemo } from 'react';
import { Typography, Table, Tag, Space, Button, Tabs, Input } from 'antd';
import { SearchOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import type { FileItem } from '@/types/file'; 
import FileUploader from '@/components/FileUploader';
import FilePreviewModal from '@/components/FilePreviewModal';
import EmptyState from '@/components/status/EmptyState';
import { http } from '@/utils/request';
import { message } from '@/utils/message';
import { ConfirmDelete } from '@/utils/confirm'; 

const { Title } = Typography;

function FileListPage() {
  const [debouncedSearchText, setDebouncedSearchText] = useState('');
  const [data, setData] = useState<FileItem[]>([]);
  const [loading, setLoading] = useState(true);
  
  // 搜索和分类筛选的状态
  const [searchText, setSearchText] = useState('');
  const [activeTab, setActiveTab] = useState('all');

  // 预览弹窗：预览中的文件（null = 未打开）
  const [previewFile, setPreviewFile] = useState<FileItem | null>(null);

   useEffect(() => {
    if (!searchText) {
      setDebouncedSearchText('');
      setLoading(false);
      return;
    }

    setLoading(true); 
    
    // 防抖 300ms：原来 3s，边打字边等，体感像卡死
    const timer = setTimeout(() => {
      setDebouncedSearchText(searchText);
      setLoading(false); 
    }, 300);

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
      // 后端 /upload/files 不排序，返回是旧→新：刚上传的文件落到最后一页，传完看不到。
      // 这里按上传时间倒序，新文件置顶。
      const list = (res || []).slice().sort((a, b) =>
        (b.createdAt || '').localeCompare(a.createdAt || '')
      );
      setData(list); 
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

  // 格式标签：原先所有文档一律显示「文档/文件」，PDF / DOCX / MD / TXT
  // 全糊成一个标签，看不出真实格式。现在按扩展名区分。
  const FORMAT_COLOR: Record<string, string> = {
    pdf: 'volcano',
    docx: 'blue',
    doc: 'blue',
    md: 'geekblue',
    markdown: 'geekblue',
    txt: 'default',
    csv: 'orange',
    json: 'cyan',
  };

  const extOf = (fileName: string) => {
    const i = fileName.lastIndexOf('.');
    return i > 0 ? fileName.slice(i + 1).toLowerCase() : '';
  };

  const renderFormat = (record: FileItem) => {
    // 头像 / 图片的「分类」信息价值高于扩展名，保留原语义
    if (record.fileType === 'avatar') return <Tag color="green">头像</Tag>;
    if (record.fileType === 'image') return <Tag color="purple">图片</Tag>;

    const ext = extOf(record.fileName);
    if (!ext) return <Tag>未知</Tag>;
    return <Tag color={FORMAT_COLOR[ext]}>{ext.toUpperCase()}</Tag>;
  };


  const columns: ColumnsType<FileItem> = [
    { title: '文件名称', dataIndex: 'fileName', key: 'fileName', ellipsis: true },
    { title: '格式', key: 'format', width: 96, render: (_, record) => renderFormat(record) },
    { title: '大小', dataIndex: 'fileSize', key: 'fileSize', width: 100, render: (size) => formatSize(size) },
    { title: '上传时间', dataIndex: 'createdAt', key: 'createdAt', width: 170, render: (time) => time ? time.replace('T', ' ').slice(0, 16) : '-'  },
    {
      // 规范：操作列固定最右、文字按钮不用图标
      title: '操作',
      key: 'action',
      width: 168,
      fixed: 'right',
      render: (_, record) => (
        <Space size={4}>
          <Button type="link" size="small" onClick={() => setPreviewFile(record)}>预览</Button>
          <Button type="link" size="small" onClick={() => window.open(record.fileUrl)}>下载</Button>
          <Button 
            type="link" 
            size="small" 
            danger 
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
            // 文件资源页是通用文件管理，不限文档格式（accept="*" 表示不做扩展名限制）
            accept="*"
            // 成功提示由本页自己给出，避免两条 toast
            silentSuccess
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
        pagination={{ pageSize: 10, showSizeChanger: false, showTotal: (t) => `共 ${t} 条` }}
        locale={{
          emptyText:
            searchText || activeTab !== 'all' ? (
              <EmptyState type="search" description="换个关键词或切换分类试试" />
            ) : (
              <EmptyState type="upload" />
            ),
        }}
        style={{ borderRadius: 8 }}
      />

      <FilePreviewModal
        file={previewFile}
        open={!!previewFile}
        onClose={() => setPreviewFile(null)}
      />
    </div>
  );
}

export default FileListPage;
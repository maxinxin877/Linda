// React Hooks：
// useState    管理页面状态
// useEffect   处理副作用，例如页面初始化、搜索防抖
// useMemo     缓存计算结果，避免不必要的重复计算
// useCallback 缓存函数，避免 useEffect 因函数引用变化而重复执行
import { useState, useEffect, useMemo, useCallback } from 'react';

import {
  Typography,
  Table,
  Tag,
  Space,
  Button,
  Tabs,
  Input,
  Card,
  Row,
  Col,
  Statistic,
} from 'antd';

import { SearchOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import type { FileItem } from '@/types/file';
import FileUploader from '@/components/FileUploader';
import FilePreviewModal from '@/components/FilePreviewModal';
import EmptyState from '@/components/status/EmptyState';
import { http } from '@/utils/request';
import { message } from '@/utils/message';
import { ConfirmDelete } from '@/utils/confirm';

const { Title, Text } = Typography;

/**
 * 文件分类类型
 *
 * file：文档
 * image：图片
 * avatar：头像
 * other：其他文件
 *
 * 注意：
 * 文件分类和文件格式是两个不同概念。
 * 例如 PDF 是文件格式，文档才是文件分类。
 */
type FileCategory = 'file' | 'image' | 'avatar' | 'other';

/**
 * 文件分类配置
 *
 * 用于统一管理分类名称和标签颜色。
 */
const CATEGORY_CONFIG: Record<
  FileCategory,
  { label: string; color: string }
> = {
  file: {
    label: '文档',
    color: 'blue',
  },
  image: {
    label: '图片',
    color: 'purple',
  },
  avatar: {
    label: '头像',
    color: 'green',
  },
  other: {
    label: '其他',
    color: 'default',
  },
};

/**
 * 支持识别的图片扩展名
 *
 * 如果后端把图片也统一标记为 file，
 * 前端可以通过扩展名进行补充识别。
 */
const IMAGE_EXTENSIONS = new Set([
  'jpg',
  'jpeg',
  'png',
  'gif',
  'webp',
  'bmp',
  'svg',
  'ico',
  'tif',
  'tiff',
  'heic',
]);

/**
 * 支持识别的文档扩展名
 *
 * 可以根据项目实际支持的文件类型继续扩充。
 */
const DOCUMENT_EXTENSIONS = new Set([
  'pdf',
  'doc',
  'docx',
  'xls',
  'xlsx',
  'ppt',
  'pptx',
  'txt',
  'md',
  'markdown',
  'csv',
  'json',
  'xml',
  'html',
  'htm',
  'rtf',
]);

/**
 * 文件格式对应的标签颜色
 *
 * 这里只负责展示格式，不负责判断文件分类。
 */
const FORMAT_COLOR: Record<string, string> = {
  pdf: 'volcano',
  docx: 'blue',
  doc: 'blue',
  xls: 'green',
  xlsx: 'green',
  ppt: 'orange',
  pptx: 'orange',
  md: 'geekblue',
  markdown: 'geekblue',
  txt: 'default',
  csv: 'orange',
  json: 'cyan',
  png: 'purple',
  jpg: 'purple',
  jpeg: 'purple',
  gif: 'purple',
  webp: 'purple',
  svg: 'purple',
};

/**
 * 获取文件扩展名
 *
 * 例如：
 * report.pdf  -> pdf
 * photo.PNG   -> png
 * README.md   -> md
 */
const getFileExtension = (fileName: string): string => {
  const index = fileName.lastIndexOf('.');

  if (index <= 0) {
    return '';
  }

  return fileName.slice(index + 1).toLowerCase();
};

/**
 * 判断文件所属分类
 *
 * 优先级：
 * 1. 如果后端明确标记为头像，归类为头像。
 * 2. 如果后端明确标记为图片，归类为图片。
 * 3. 根据文件扩展名识别图片。
 * 4. 根据文件扩展名识别文档。
 * 5. 根据后端 fileType 识别文档。
 * 6. 无法识别的文件归类为其他。
 *
 * 注意：
 * 普通 JPG/PNG 图片不会自动变成头像。
 * 头像必须由后端或业务逻辑明确标记。
 */
const getFileCategory = (record: FileItem): FileCategory => {
  const fileType = String(record.fileType || '').toLowerCase();
  const extension = getFileExtension(record.fileName);

  // 头像优先判断，因为头像也是一种图片
  if (fileType === 'avatar') {
    return 'avatar';
  }

  // 后端明确标记为图片
  if (fileType === 'image') {
    return 'image';
  }

  // 即使后端统一返回 file，也尝试通过扩展名识别图片
  if (IMAGE_EXTENSIONS.has(extension)) {
    return 'image';
  }

  // 通过扩展名识别文档
  if (DOCUMENT_EXTENSIONS.has(extension)) {
    return 'file';
  }

  // 后端明确标记为文档
  if (
    fileType === 'file' ||
    fileType === 'document' ||
    fileType === 'doc'
  ) {
    return 'file';
  }

  // 其他无法识别的文件
  return 'other';
};

/**
 * 文件大小格式化
 *
 * 例如：
 * 1024      -> 1 KB
 * 1048576   -> 1 MB
 * 1073741824 -> 1 GB
 */
const formatSize = (size: number | string | null | undefined) => {
  const bytes = Number(size);

  if (!Number.isFinite(bytes) || bytes < 0) {
    return '-';
  }

  if (bytes === 0) {
    return '0 B';
  }

  const units = ['B', 'KB', 'MB', 'GB', 'TB'];

  let value = bytes;
  let unitIndex = 0;

  while (value >= 1024 && unitIndex < units.length - 1) {
    value /= 1024;
    unitIndex++;
  }

  return `${value.toFixed(2)} ${units[unitIndex]}`;
};

/**
 * 文件资源页面
 */
function FileListPage() {
  // ==============================
  // 1. 页面状态管理
  // ==============================

  // 后端获取的原始文件数据
  const [data, setData] = useState<FileItem[]>([]);

  // 表格加载状态
  const [loading, setLoading] = useState(true);

  // 用户当前输入的搜索内容
  const [searchText, setSearchText] = useState('');

  // 防抖之后真正参与筛选的搜索内容
  const [debouncedSearchText, setDebouncedSearchText] = useState('');

  // 当前选中的文件分类
  const [activeTab, setActiveTab] = useState<FileCategory | 'all'>('all');

  // 当前需要预览的文件
  // null 表示没有打开预览弹窗
  const [previewFile, setPreviewFile] = useState<FileItem | null>(null);


  // ==============================
  // 2. 搜索防抖
  // ==============================

  /**
   * 用户输入时不立即执行筛选。
   *
   * 等待 300ms 后再更新 debouncedSearchText。
   * 如果用户持续输入，就重新计算等待时间。
   *
   * 这样可以减少频繁的筛选计算。
   *
   * 注意：
   * 搜索是本地数据筛选，不需要修改表格的 loading 状态。
   */
  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedSearchText(searchText.trim());
    }, 300);

    // 清除上一次定时器，防止旧搜索结果覆盖新搜索
    return () => window.clearTimeout(timer);
  }, [searchText]);


  // ==============================
  // 3. 获取文件列表
  // ==============================

  /**
   * 从后端获取文件列表。
   *
   * 接口：GET /upload/files
   *
   * 获取成功后：
   * 1. 复制数组，避免直接修改原始数据。
   * 2. 按上传时间倒序排列。
   * 3. 最新上传的文件显示在最前面。
   */
  const fetchFiles = useCallback(async () => {
    try {
      setLoading(true);

      const res = await http.get<FileItem[]>('/upload/files');

      // 防止直接修改后端返回的数组
      const list = (res || []).slice().sort((a, b) =>
        (b.createdAt || '').localeCompare(a.createdAt || ''),
      );

      setData(list);
    } catch (error) {
      console.error('获取文件失败：', error);
      message.error('获取文件列表失败');
    } finally {
      setLoading(false);
    }
  }, []);

  /**
   * 页面首次加载时获取文件。
   */
  useEffect(() => {
    fetchFiles();
  }, [fetchFiles]);


  // ==============================
  // 4. 计算文件分类统计
  // ==============================

  /**
   * 统计各种分类的文件数量。
   *
   * useMemo 可以避免每次页面渲染都重新统计。
   */
  const statistics = useMemo(() => {
    const result = {
      all: data.length,
      file: 0,
      image: 0,
      avatar: 0,
      other: 0,
    };

    data.forEach((item) => {
      const category = getFileCategory(item);
      result[category] += 1;
    });

    return result;
  }, [data]);


  // ==============================
  // 5. 文件搜索与分类筛选
  // ==============================

  /**
   * 根据搜索关键词和当前分类过滤文件。
   *
   * 搜索条件：
   * 文件名称包含搜索关键词。
   *
   * 分类条件：
   * 当前分类为 all，或者文件分类与当前分类一致。
   */
  const filteredData = useMemo(() => {
    const keyword = debouncedSearchText.toLowerCase();

    return data.filter((item) => {
      // 文件名称匹配
      const matchSearch = item.fileName
        .toLowerCase()
        .includes(keyword);

      // 使用统一分类函数判断文件分类
      const category = getFileCategory(item);

      // 分类匹配
      const matchCategory =
        activeTab === 'all' || category === activeTab;

      return matchSearch && matchCategory;
    });
  }, [data, debouncedSearchText, activeTab]);


  // ==============================
  // 6. 文件分类标签
  // ==============================

  /**
   * 显示文件分类。
   *
   * 例如：
   * 文档 -> 蓝色
   * 图片 -> 紫色
   * 头像 -> 绿色
   * 其他 -> 默认颜色
   */
  const renderCategory = (record: FileItem) => {
    const category = getFileCategory(record);
    const config = CATEGORY_CONFIG[category];

    return <Tag color={config.color}>{config.label}</Tag>;
  };


  // ==============================
  // 7. 文件格式标签
  // ==============================

  /**
   * 显示真实文件扩展名。
   *
   * 例如：
   * PDF、DOCX、PNG、JPG、CSV。
   *
   * 这里不再负责文件分类。
   */
  const renderFormat = (record: FileItem) => {
    const extension = getFileExtension(record.fileName);

    if (!extension) {
      return <Tag>未知格式</Tag>;
    }

    return (
      <Tag color={FORMAT_COLOR[extension] || 'default'}>
        {extension.toUpperCase()}
      </Tag>
    );
  };


  // ==============================
  // 8. 删除文件
  // ==============================

  /**
   * 删除指定文件。
   *
   * 删除前：
   * 弹出二次确认。
   *
   * 删除成功：
   * 提示成功，并重新获取文件列表。
   */
  const handleDelete = (record: FileItem) => {
    ConfirmDelete(
      async () => {
        try {
          await http.delete(`/upload/files/${record.id}`);

          message.success('删除成功');

          // 删除成功后刷新列表
          await fetchFiles();
        } catch (error) {
          console.error('删除失败：', error);
          message.error('删除失败');
        }
      },
      '确认删除该文件？',
      '该文件可能已被关联到知识库或对话中，删除后将无法恢复，确定要继续吗？',
    );
  };


  // ==============================
  // 9. 表格列配置
  // ==============================

  const columns: ColumnsType<FileItem> = [
    {
      // 文件名称
      title: '文件名称',
      dataIndex: 'fileName',
      key: 'fileName',
      ellipsis: true,
    },
    {
      // 文件分类：文档、图片、头像、其他
      title: '分类',
      key: 'category',
      width: 100,
      render: (_, record) => renderCategory(record),
    },
    {
      // 文件格式：PDF、DOCX、PNG 等
      title: '格式',
      key: 'format',
      width: 100,
      render: (_, record) => renderFormat(record),
    },
    {
      // 文件大小
      title: '大小',
      dataIndex: 'fileSize',
      key: 'fileSize',
      width: 100,
      render: (_, record) => formatSize(record.fileSize),
    },
    {
      // 文件上传时间
      title: '上传时间',
      dataIndex: 'createdAt',
      key: 'createdAt',
      width: 170,
      render: (time: string) =>
        time ? time.replace('T', ' ').slice(0, 16) : '-',
    },
    {
      // 文件操作列，固定在表格最右侧
      title: '操作',
      key: 'action',
      width: 168,
      fixed: 'right',
      render: (_, record) => (
        <Space size={4}>
          {/* 打开文件预览弹窗 */}
          <Button
            type="link"
            size="small"
            onClick={() => setPreviewFile(record)}
          >
            预览
          </Button>

          {/* 在新窗口打开文件下载地址 */}
          <Button
            type="link"
            size="small"
            onClick={() =>
              window.open(
                record.fileUrl,
                '_blank',
                'noopener,noreferrer',
              )
            }
          >
            下载
          </Button>

          {/* 删除文件 */}
          <Button
            type="link"
            size="small"
            danger
            onClick={() => handleDelete(record)}
          >
            删除
          </Button>
        </Space>
      ),
    },
  ];


  // ==============================
  // 10. 页面 UI
  // ==============================

  return (
    <div>
      {/* 页面标题和上传、搜索操作区域 */}
      <div
        style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          marginBottom: 24,
          flexWrap: 'wrap',
          gap: 16,
        }}
      >
        <div>
          <Title level={2} style={{ margin: 0 }}>
            文件资源
          </Title>

          <Text type="secondary">
            统一管理上传的文档、图片及其他文件
          </Text>
        </div>

        <Space size="middle" wrap>
          {/* 文件名称搜索框 */}
          <Input
            placeholder="搜索文件名..."
            prefix={<SearchOutlined />}
            style={{ width: 250 }}
            allowClear
            value={searchText}
            onChange={(e) => setSearchText(e.target.value)}
          />

          {/* 文件上传组件 */}
          <FileUploader
            type="file"
            buttonText="上传文件"
            accept="*"
            silentSuccess
            onSuccess={() => {
              message.success('文件上传成功，正在刷新列表');
              fetchFiles();
            }}
          />
        </Space>
      </div>


      {/* 文件分类统计卡片 */}
      <Row gutter={[16, 16]} style={{ marginBottom: 24 }}>
        <Col xs={12} sm={12} md={6}>
          <Card>
            <Statistic
              title="全部文件"
              value={statistics.all}
              suffix="个"
            />
          </Card>
        </Col>

        <Col xs={12} sm={12} md={6}>
          <Card>
            <Statistic
              title="文档"
              value={statistics.file}
              suffix="个"
            />
          </Card>
        </Col>

        <Col xs={12} sm={12} md={6}>
          <Card>
            <Statistic
              title="图片"
              value={statistics.image}
              suffix="个"
            />
          </Card>
        </Col>

        <Col xs={12} sm={12} md={6}>
          <Card>
            <Statistic
              title="其他文件"
              value={statistics.other}
              suffix="个"
            />
          </Card>
        </Col>
      </Row>


      {/* 文件分类筛选 Tab */}
      <Tabs
        activeKey={activeTab}
        onChange={(key) => setActiveTab(key as FileCategory | 'all')}
        items={[
          {
            key: 'all',
            label: `全部文件 (${statistics.all})`,
          },
          {
            key: 'file',
            label: `文档 (${statistics.file})`,
          },
          {
            key: 'image',
            label: `图片 (${statistics.image})`,
          },
          {
            key: 'avatar',
            label: `头像 (${statistics.avatar})`,
          },
          {
            key: 'other',
            label: `其他 (${statistics.other})`,
          },
        ]}
        style={{ marginBottom: 16 }}
      />


      {/* 文件列表表格 */}
      <Table
        columns={columns}
        dataSource={filteredData}
        rowKey="id"
        loading={loading}
        scroll={{ x: 'max-content' }}
        pagination={{
          pageSize: 10,
          showSizeChanger: false,
          showTotal: (total) => `共 ${total} 条`,
        }}
        locale={{
          emptyText:
            debouncedSearchText || activeTab !== 'all' ? (
              <EmptyState
                type="search"
                description="没有找到符合条件的文件，换个关键词或切换分类试试"
              />
            ) : (
              <EmptyState type="upload" />
            ),
        }}
        style={{ borderRadius: 8 }}
      />


      {/* 文件预览弹窗 */}
      <FilePreviewModal
        file={previewFile}
        open={!!previewFile}
        onClose={() => setPreviewFile(null)}
      />
    </div>
  );
}

export default FileListPage;

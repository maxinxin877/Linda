// src/components/FilePreviewModal.tsx
import { useCallback, useEffect, useMemo, useState } from 'react';
import { Alert, Button, Modal, Segmented, Skeleton, Space, Tabs, Typography, theme } from 'antd';
import { previewFile, fileRawUrl, type FilePreview } from '@/api/file';
import type { FileItem } from '@/types/file';
import EmptyState from './status/EmptyState';
import { MarkdownBlock } from './chat/PreviewMarkdown';
import '../styles/ChatPage.css';

const { Text } = Typography;

/**
 * 浏览器能直接当图片渲染的扩展名。
 *
 * <p>⚠️ 不含 svg：后端 /raw 端点对 SVG 返回 application/octet-stream
 * （防存储型 XSS，见 FileRawServiceImpl），浏览器不会把它当图片解码。
 * SVG 归入「不支持在线预览」，只给下载入口。
 */
const IMAGE_EXTENSIONS = ['png', 'jpg', 'jpeg', 'gif', 'bmp', 'webp', 'ico', 'avif'];

/** 浏览器能直接当纯文本渲染的扩展名（不需要后端解析） */
const PLAIN_TEXT_EXTENSIONS = ['txt', 'md', 'markdown', 'json', 'csv', 'log', 'xml', 'yaml', 'yml'];

/** 后端能提取正文（PDFBox / POI）的扩展名 —— 与后端 TEXT_EXTRACTABLE 一致 */
const SERVER_EXTRACTABLE = ['pdf', 'docx', 'doc'];

/** 预览分区 */
type PreviewKind = 'image' | 'pdf' | 'doc' | 'plainText' | 'unsupported';

function getExtension(fileName?: string): string {
  if (!fileName) return '';
  const idx = fileName.lastIndexOf('.');
  return idx >= 0 ? fileName.slice(idx + 1).toLowerCase() : '';
}

/** 需要按 Markdown 渲染的纯文本扩展名 */
const MARKDOWN_EXTENSIONS = ['md', 'markdown'];

/** 依据扩展名推断预览方式 */
function resolveKind(file: FileItem): PreviewKind {
  const ext = getExtension(file.fileName);
  if (IMAGE_EXTENSIONS.includes(ext)) return 'image';
  if (ext === 'pdf') return 'pdf';
  if (SERVER_EXTRACTABLE.includes(ext)) return 'doc';
  if (PLAIN_TEXT_EXTENSIONS.includes(ext)) return 'plainText';
  // 分类兜底：后端只给了 image / file / avatar，没有扩展名时按分类猜
  if (!ext && file.fileType === 'image') return 'image';
  return 'unsupported';
}

/** 预览弹窗里视图切换的 key：pdf 是 original/text，Markdown 是 rendered/raw */
type ViewKey = 'original' | 'text' | 'rendered' | 'raw';

interface FilePreviewModalProps {
  /** 预览的文件，null 表示关闭 */
  file: FileItem | null;
  open: boolean;
  onClose: () => void;
}

/**
 * 文件预览弹窗。
 *
 * - 图片：直接内联渲染
 * - PDF：两个视图 —— 原文预览（浏览器内置阅读器）+ 文本内容（后端提取）
 * - DOCX / DOC：只有后端提取的文本内容（浏览器无法原生渲染 OOXML）
 * - 纯文本（txt / md / json...）：直接读 OSS 原文展示
 * - 其它：无法预览，给出下载入口
 *
 * 后端预览接口（GET /upload/files/{id}/preview）把「能不能预览」通过
 * previewType 表达（text / empty / binary），本组件据此切换视图，
 * 而不是把它当成接口错误弹 toast。
 */
function FilePreviewModal({ file, open, onClose }: FilePreviewModalProps) {
  const { token } = theme.useToken();
  const kind = useMemo(() => (file ? resolveKind(file) : 'unsupported'), [file]);

  const [preview, setPreview] = useState<FilePreview | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>('');
  const [view, setView] = useState<ViewKey>('original');
  const [plainText, setPlainText] = useState<string>('');
  const [plainLoading, setPlainLoading] = useState(false);
  const [plainError, setPlainError] = useState<string>('');

  // 需要调后端提取正文的两类：pdf（补充文本视图）与 doc（唯一视图）
  const needsServerExtract = kind === 'pdf' || kind === 'doc';

  const reset = useCallback(() => {
    setPreview(null);
    setLoading(false);
    setError('');
    setView('original');
    setPlainText('');
    setPlainLoading(false);
    setPlainError('');
  }, []);

  // 打开文件时：重置状态 → 需要就拉后端预览
  useEffect(() => {
    if (!open || !file) return;

    reset();

    if (!needsServerExtract) return;

    let cancelled = false;
    setLoading(true);

    previewFile(file.id)
      .then((data) => {
        if (cancelled) return;
        setPreview(data);
      })
      .catch((err) => {
        if (cancelled) return;
        setError(err?.message || '无法获取文件预览');
      })
      .finally(() => {
        if (cancelled) return;
        setLoading(false);
      });

    return () => {
      cancelled = true;
    };
  }, [open, file, needsServerExtract, reset]);

  // 纯文本类：直接读后端透传的原文（OSS 直链是强制下载的，取不到可用的内联响应）
  useEffect(() => {
    if (!open || !file || kind !== 'plainText') return;

    let cancelled = false;
    setPlainLoading(true);
    setPlainError('');
    // Markdown 默认给渲染视图，其它纯文本给原文视图
    setView(MARKDOWN_EXTENSIONS.includes(getExtension(file.fileName)) ? 'rendered' : 'raw');

    fetch(fileRawUrl(file.id))
      .then(async (res) => {
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        return await res.text();
      })
      .then((content) => {
        if (cancelled) return;
        setPlainText(content);
      })
      .catch((err) => {
        if (cancelled) return;
        setPlainError(
          `无法读取文件内容：${err?.message || '未知错误'}。文件可能受跨域限制或已失效，请下载后查看。`
        );
      })
      .finally(() => {
        if (cancelled) return;
        setPlainLoading(false);
      });

    return () => {
      cancelled = true;
    };
  }, [open, file, kind]);

  /** 文本内容视图（后端提取的正文） */
  const renderServerText = () => {
    if (loading) {
      return <Skeleton active paragraph={{ rows: 8 }} />;
    }
    if (error) {
      return <Alert type="error" message="预览失败" description={error} showIcon />;
    }
    if (!preview) return null;

    if (preview.previewType === 'binary') {
      return (
        <Alert
          type="warning"
          message="无法提取正文"
          description={preview.reason || '该文件暂时无法提取正文，可下载后用本地软件打开。'}
          showIcon
        />
      );
    }

    if (preview.previewType === 'empty') {
      return (
        <Alert
          type="info"
          message="这份文件没有文字层"
          description={
            preview.reason ||
            '这份文件可能是扫描件或纯图片文档，没有可提取的文字。可切换到「原文预览」查看。'
          }
          showIcon
        />
      );
    }

    return (
      <Space direction="vertical" size={8} style={{ width: '100%' }}>
        {preview.truncated && (
          <Alert type="info" message={preview.reason || '正文过长已截断'} showIcon />
        )}
        <div
          style={{
            margin: 0,
            padding: 16,
            maxHeight: '60vh',
            overflow: 'auto',
            background: token.colorFillAlter,
            borderRadius: token.borderRadius,
            fontSize: token.fontSize,
            lineHeight: 1.6,
            whiteSpace: 'pre-wrap',
            wordBreak: 'break-all',
            fontFamily: 'Consolas, Monaco, "Courier New", monospace',
          }}
        >
          {preview.text || '（空文件）'}
        </div>
        <Text type="secondary" style={{ fontSize: token.fontSizeSM }}>
          共 {preview.charCount} 字符
          {preview.pageCount > 0 ? ` · ${preview.pageCount} 页` : ''}
        </Text>
      </Space>
    );
  };

  /** PDF 原文视图 —— 走后端 /raw 端点，它自己设 Content-Disposition: inline */
  const renderOriginal = () => {
    if (!file) return null;
    return (
      <iframe
        title={file.fileName}
        src={fileRawUrl(file.id)}
        style={{
          width: '100%',
          height: '60vh',
          border: 'none',
          borderRadius: token.borderRadius,
          background: token.colorFillAlter,
        }}
      />
    );
  };

  /** 纯文本原文视图 */
  const renderPlainText = () => {
    if (plainLoading) {
      return <Skeleton active paragraph={{ rows: 8 }} />;
    }
    if (plainError) {
      return <Alert type="error" message="预览失败" description={plainError} showIcon />;
    }

    const isMarkdown = file ? MARKDOWN_EXTENSIONS.includes(getExtension(file.fileName)) : false;
    if (isMarkdown && view === 'rendered') {
      // Markdown 渲染视图：沿用对话气泡同一套排版（chat-markdown）
      return (
        <div
          style={{
            padding: 16,
            maxHeight: '60vh',
            overflow: 'auto',
            background: token.colorFillAlter,
            borderRadius: token.borderRadius,
            fontSize: token.fontSize,
            lineHeight: 1.6,
          }}
        >
          <MarkdownBlock content={plainText} />
        </div>
      );
    }

    return (
      <div
        style={{
          margin: 0,
          padding: 16,
          maxHeight: '60vh',
          overflow: 'auto',
          background: token.colorFillAlter,
          borderRadius: token.borderRadius,
          fontSize: token.fontSize,
          lineHeight: 1.6,
          whiteSpace: 'pre-wrap',
          wordBreak: 'break-all',
          fontFamily: 'Consolas, Monaco, "Courier New", monospace',
        }}
      >
        {plainText || '（空文件）'}
      </div>
    );
  };

  /** Markdown 文件的渲染/原文切换条 */
  const renderMarkdownSwitcher = () => {
    if (!file || !MARKDOWN_EXTENSIONS.includes(getExtension(file.fileName))) return null;
    return (
      <div style={{ marginBottom: 12 }}>
        <Segmented
          size="small"
          value={view}
          onChange={(v) => setView(v as ViewKey)}
          options={[
            { label: '渲染', value: 'rendered' },
            { label: '原文', value: 'raw' },
          ]}
        />
      </div>
    );
  };

  const renderContent = () => {
    if (!file) return null;

    if (kind === 'image') {
      return (
        <div
          style={{
            textAlign: 'center',
            background: token.colorFillAlter,
            padding: 8,
            borderRadius: token.borderRadius,
          }}
        >
          <img
            src={fileRawUrl(file.id)}
            alt={file.fileName}
            style={{ maxWidth: '100%', maxHeight: '68vh', objectFit: 'contain' }}
          />
        </div>
      );
    }

    if (kind === 'pdf') {
      // PDF 双视图：原文预览 + 文本内容
      // 扫描件 PDF（previewType=empty）仍保留原文预览入口
      return (
        <Tabs
          activeKey={view}
          onChange={(k) => setView(k as ViewKey)}
          items={[
            { key: 'original', label: '原文预览', children: renderOriginal() },
            { key: 'text', label: '文本内容', children: renderServerText() },
          ]}
        />
      );
    }

    if (kind === 'doc') {
      // DOCX/DOC 只有文本内容一个视图 —— 不做单选项 Tabs
      return renderServerText();
    }

    if (kind === 'plainText') {
      return (
        <Space direction="vertical" style={{ width: '100%' }} size={0}>
          {renderMarkdownSwitcher()}
          {renderPlainText()}
        </Space>
      );
    }

    return (
      <EmptyState
        type="custom"
        title="该文件类型暂不支持在线预览"
        description={`${file.fileName} · 可下载后用本地软件打开。`}
        action={
          <Button type="primary" onClick={() => window.open(file.fileUrl, '_blank')}>
            下载文件
          </Button>
        }
      />
    );
  };

  return (
    <Modal
      open={open}
      onCancel={onClose}
      width={kind === 'image' ? 800 : 960}
      style={{ top: 40 }}
      destroyOnClose
      title={file?.fileName || '文件预览'}
      footer={
        <Space>
          <Button onClick={onClose}>关闭</Button>
          {file && (
            <Button type="primary" onClick={() => window.open(file.fileUrl, '_blank')}>
              下载
            </Button>
          )}
        </Space>
      }
    >
      {renderContent()}
    </Modal>
  );
}

export default FilePreviewModal;

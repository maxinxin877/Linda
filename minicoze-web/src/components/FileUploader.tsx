import { http } from '@/utils/request';
import { Button, Upload } from 'antd';
import { message } from '@/utils/message';
import type { UploadProps, UploadFile } from 'antd/es/upload/interface';
import { useState } from 'react';
import { UploadOutlined } from '@ant-design/icons';

export interface UploadedFileInfo {
  fileId: string;
  fileUrl: string;
  fileName: string;
}

interface FileUploaderProps {
  type?: 'avatar' | 'image' | 'file';
  onSuccess?: (fileInfo: UploadedFileInfo, file: UploadFile) => void;
  accept?: string;
  buttonText?: string;
  maxSizeMB?: number;
  /**
   * 是否由本组件弹「上传成功」。
   * 知识库文档上传时传 false —— 用户关心的是「文档已登记」，
   * 由调用方在登记成功后自己提示，避免先弹「上传成功」再弹「已登记」两条。
   */
  silentSuccess?: boolean;
}

/**
 * 文档类文件的后端白名单（与后端 DocumentServiceImpl.ALLOWED_TYPES 对齐）。
 * ⚠️ accept 属性只对「文件选择器」生效，拖拽进来的文件不受限制，
 *    所以必须在 beforeUpload 里再校一次扩展名。
 */
const DOC_EXTENSIONS = ['pdf', 'md', 'txt', 'doc', 'docx'];

function FileUploader({
  type = 'file',
  onSuccess,
  accept,
  buttonText = '点击上传',
  maxSizeMB,
  silentSuccess = false
}: FileUploaderProps) {
  const [fileList, setFileList] = useState<UploadFile[]>([]);
  const [uploading, setUploading] = useState(false);

  const isDocType = type === 'file' && !accept;
  const defaultAccept =
    accept || (type === 'avatar' || type === 'image' ? 'image/*' : '.pdf,.md,.doc,.docx,.txt');
  const defaultMaxSizeMB = maxSizeMB || (type === 'file' ? 10 : 5);

  const beforeUpload = (file: File) => {
    // 空文件：直接拦下，不浪费一次网络往返
    if (file.size === 0) {
      message.error('文件内容为空，请重新选择');
      return Upload.LIST_IGNORE;
    }

    const fileSizeInMB = file.size / (1024 * 1024);
    if (fileSizeInMB >= defaultMaxSizeMB) {
      message.error(`文件大小不能超过${defaultMaxSizeMB}MB`);
      return Upload.LIST_IGNORE;
    }

    // 扩展名校验：accept 对拖拽无效，这里补一道
    if (isDocType) {
      const ext = file.name.split('.').pop()?.toLowerCase() ?? '';
      if (!DOC_EXTENSIONS.includes(ext)) {
        message.error(`不支持的文件格式，仅支持 ${DOC_EXTENSIONS.join(' / ')}`);
        return Upload.LIST_IGNORE;
      }
    }
    return true;
  };

  const customRequest: UploadProps['customRequest'] = async (options) => {
    const { file, onSuccess: onUploadSuccess, onError } = options;

    const formData = new FormData();
    formData.append('file', file as File);
    formData.append('type', type);

    try {
      setUploading(true);

      // 让后端返回 fileId 和 fileUrl
      // ⚠️ Content-Type 必须显式置空：axios 实例默认带 application/json
      //（见 utils/request.ts），FormData 会被带着 json 头发出 →
      // 后端报 "Current request is not a multipart request"。
      // 置空后由浏览器自动生成 multipart/form-data + boundary。
      const res = await http.post<{ fileId: string; fileUrl: string }>('/upload', formData, {
        headers: { 'Content-Type': undefined },
      });

      if (res?.fileUrl) {
        if (!silentSuccess) {
          message.success('上传成功');
        }

        onUploadSuccess?.(res.fileUrl, file as any);

        onSuccess?.(
          { 
            fileId: res.fileId, 
            fileUrl: res.fileUrl, 
            fileName: (file as File).name 
          }, 
          { url: res.fileUrl, name: (file as File).name } as UploadFile
        );
        // 上传完成后清空列表：否则 maxCount=1 会挡住下一次选择，
        // 而知识库场景需要连续上传多篇文档。
        setFileList([]);
      }
    } catch (error) {
      console.error('上传失败', error);
      // 拦截器已经统一弹过错误提示，这里不再重复弹一条
      onError?.(error as Error);
    } finally {
      setUploading(false);
    }
  };

  return (
    <Upload
      accept={defaultAccept}
      fileList={fileList}
      maxCount={1}
      beforeUpload={beforeUpload}
      customRequest={customRequest}
      onChange={(info) => setFileList(info.fileList)}
      onRemove={() => setFileList([])}
    >
      <Button icon={<UploadOutlined />} loading={uploading}>
        {buttonText}
      </Button>
    </Upload>
  );
}

export default FileUploader;


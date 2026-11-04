import { http } from '@/utils/request';
import { Button, message, Upload } from 'antd';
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
}

function FileUploader({
  type = 'file',
  onSuccess,
  accept,
  buttonText = '点击上传',
  maxSizeMB
}: FileUploaderProps) {
  const [fileList, setFileList] = useState<UploadFile[]>([]);
  const [uploading, setUploading] = useState(false);

  const defaultAccept = accept || (type === 'avatar' || type === 'image' ? 'image/*' : '.pdf,.md,.doc,.docx,.txt');
  const defaultMaxSizeMB = maxSizeMB || (type === 'file' ? 10 : 5);

  const beforeUpload = (file: File) => {
    const fileSizeInMB = file.size / (1024 * 1024);
    const isLtMax = fileSizeInMB < defaultMaxSizeMB;
    if (!isLtMax) {
      message.error(`文件大小不能超过${defaultMaxSizeMB}MB!`);
      return Upload.LIST_IGNORE;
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
        message.success('上传成功');

        onUploadSuccess?.(res.fileUrl, file as any);

        onSuccess?.(
          { 
            fileId: res.fileId, 
            fileUrl: res.fileUrl, 
            fileName: (file as File).name 
          }, 
          { url: res.fileUrl, name: (file as File).name } as UploadFile
        );
      }
    } catch (error) {
      console.error('上传失败', error);
      message.error('上传失败，请检查网络或后端接口');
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


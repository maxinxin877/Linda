// src/types/file.ts

/** 文件资源对象（严格对齐接口文档） */
export interface FileItem {
  /** 文件唯一 ID */
  id: string;  
  /** 文件名 */
  fileName: string;
  /** OSS 访问地址 */
  fileUrl: string;
  /** 文件大小（字节） */
  fileSize: number;
  /** 分类：document（文档）、image（图片）、other（其他） */
  fileType: 'document' | 'image' | 'other';
  /** 上传时间 */
  createdAt: string;
}
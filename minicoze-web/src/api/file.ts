// minicoze-web/src/api/file.ts
// 文件资源侧接口封装。
import { http, API_BASE_URL } from '@/utils/request';

/** 预览类型：text=有正文，empty=解析成功但无文字层，binary=无法提取文本 */
export type PreviewType = 'text' | 'empty' | 'binary';

/** 与后端 FilePreviewVO 对齐 */
export interface FilePreview {
  fileId: string;
  fileName: string;
  /** 扩展名（小写，不含点） */
  fileType: string;
  mimeType: string | null;
  /** 文件大小（字节）—— 后端全局 Jackson 把 Long 序列化成字符串，这里按 string 收 */
  fileSize: string | number;
  previewType: PreviewType;
  /** 提取出的正文（previewType=text 时非空） */
  text: string;
  /** PDF 页数（非 PDF 为 0） */
  pageCount: number;
  charCount: number;
  /** 正文是否因超长被截断 */
  truncated: boolean;
  /** 说明（empty / binary / 截断时给出原因） */
  reason: string | null;
}

/**
 * 提取文件正文（PDF / DOCX / DOC / MD / TXT）。
 *
 * 后端复用已有的 PDFBox + POI 解析能力，不引前端大依赖。
 * 除「文件不存在」外都返回 code=0，把「能不能预览」通过 previewType 表达。
 */
export const previewFile = (fileId: string) =>
  http.get<FilePreview>(`/upload/files/${fileId}/preview`);

/**
 * 原始内容直链（浏览器内嵌渲染用）。
 *
 * <p>🔑 为什么不用 OSS 直链：OSS 桶配了「匿名用户强制下载」
 * （`x-oss-force-download: true` + `Content-Disposition: attachment`），
 * 浏览器拿到直链只会下载，不会内嵌渲染；OSS 又拒绝匿名覆盖响应头，
 * `?response-content-disposition=inline` 绕不通。
 * 后端 `/raw` 端点自己设 `Content-Disposition: inline` + 正确 `Content-Type`。
 *
 * <p>用法：直接当 `<iframe src>` / `<img src>` 用，**不能**走 `http.get`
 * （那是 JSON 封装，会把二进制当文本）。同源，Cookie 自动带上。
 */
export const fileRawUrl = (fileId: string) => `${API_BASE_URL}/upload/files/${fileId}/raw`;

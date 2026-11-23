import { useRef, useState } from 'react';
import { message as toast, Tooltip } from 'antd';
import { PaperClipOutlined } from '@ant-design/icons';
import { http } from '@/utils/request';
import type { ChatAttachmentRef } from '@/types/api';

/** 单个附件最多 3 个（与后端 ChatRequestDTO 的 @Size(max=3) 对齐） */
export const MAX_CHAT_ATTACHMENTS = 3;

/** 单文件上限 10MB（与后端 TYPE_FILE 通道一致） */
const MAX_SIZE_MB = 10;

/**
 * 对话输入框能传的扩展名，必须与后端解析能力对齐。
 *
 * 刻意排除三类：
 * - `zip`：后端允许上传，但解压内容既不会解析也不会进模型，
 *   收上来只会让用户误以为「模型看过这个压缩包」
 * - `xls` / `ppt`（旧 Office 格式）：`DocumentTextParser` 只解析
 *   xlsx / pptx；旧格式需要额外的魔数校验分支，本期不支持。
 *   传得上去却没人解析 = 静默失效，比直接拦住更糟
 *
 * `doc` 保留：`DocumentTextParser` 用 HWPF 支持它。
 */
const ALLOWED_EXTENSIONS = [
  'pdf', 'doc', 'docx', 'md', 'txt', 'csv',
  'xlsx', 'pptx',
  'png', 'jpg', 'jpeg', 'gif', 'webp'
];

const IMAGE_EXTENSIONS = ['png', 'jpg', 'jpeg', 'gif', 'webp'];

interface Props {
  /** 已选数量：用来判断是否还能再加 */
  count: number;
  disabled?: boolean;
  onUploaded: (attachment: ChatAttachmentRef) => void;
}

function extensionOf(name: string): string {
  return name.split('.').pop()?.toLowerCase() ?? '';
}

/**
 * 对话输入框的附件按钮。
 *
 * 为什么不用现成的 FileUploader：那个是「按钮 + 自带成功 toast + maxCount=1」，
 * 适合表单里单文件上传；对话场景要的是图标按钮、连续多选、成功后由父组件
 * 维护 chip 列表，弹出「上传成功」反而是噪音。
 */
export default function ChatAttachmentPicker({ count, disabled, onUploaded }: Props) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [uploading, setUploading] = useState(false);

  const atLimit = count >= MAX_CHAT_ATTACHMENTS;

  const handleFiles = async (files: FileList | null) => {
    if (!files || files.length === 0) {
      return;
    }

    // 一次选多个时，剩余额度要按个扣，不能只判断总数
    const remaining = MAX_CHAT_ATTACHMENTS - count;
    const picked = Array.from(files);
    if (picked.length > remaining) {
      toast.warning(`单轮最多 ${MAX_CHAT_ATTACHMENTS} 个附件，本次只取前 ${remaining} 个`);
    }

    for (const file of picked.slice(0, remaining)) {
      const ext = extensionOf(file.name);
      if (!ALLOWED_EXTENSIONS.includes(ext)) {
        toast.error(`不支持的文件格式：.${ext || '(无扩展名)'}`);
        continue;
      }
      if (file.size === 0) {
        toast.error(`「${file.name}」是空文件`);
        continue;
      }
      if (file.size / (1024 * 1024) >= MAX_SIZE_MB) {
        toast.error(`「${file.name}」超过 ${MAX_SIZE_MB}MB`);
        continue;
      }

      const isImage = IMAGE_EXTENSIONS.includes(ext);
      const formData = new FormData();
      formData.append('file', file);
      // 图片走 image 通道（扩展名白名单更严），其余走 file 通道。
      // 后端的 kind（IMAGE/DOCUMENT）是按 mimeType 判的，不依赖这个参数。
      formData.append('type', isImage ? 'image' : 'file');

      try {
        setUploading(true);
        // Content-Type 必须置 undefined：axios 实例默认带 application/json，
        // FormData 会被带着 json 头发出，后端报 "not a multipart request"。
        const res = await http.post<{ fileId: string; fileUrl: string; fileName?: string }>(
          '/upload',
          formData,
          { headers: { 'Content-Type': undefined } }
        );
        if (!res?.fileId) {
          toast.error(`「${file.name}」上传失败`);
          continue;
        }
        onUploaded({
          fileId: String(res.fileId),
          fileName: res.fileName || file.name,
          kind: isImage ? 'IMAGE' : 'DOCUMENT'
        });
      } catch {
        // 拦截器已统一提示，这里不重复弹
      } finally {
        setUploading(false);
      }
    }

    // 清空 value 才能连续选同一个文件（否则 change 不触发）
    if (inputRef.current) {
      inputRef.current.value = '';
    }
  };

  return (
    <>
      <input
        ref={inputRef}
        type="file"
        multiple
        hidden
        accept={ALLOWED_EXTENSIONS.map((ext) => `.${ext}`).join(',')}
        onChange={(event) => void handleFiles(event.target.files)}
      />
      <Tooltip title={atLimit ? `最多 ${MAX_CHAT_ATTACHMENTS} 个附件` : '上传图片或文档'}>
        <button
          type="button"
          className="chat-attach-button"
          aria-label="上传附件"
          disabled={disabled || atLimit || uploading}
          onClick={() => inputRef.current?.click()}
        >
          <PaperClipOutlined spin={uploading} />
        </button>
      </Tooltip>
    </>
  );
}
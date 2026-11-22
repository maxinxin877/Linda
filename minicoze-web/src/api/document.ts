// minicoze-web/src/api/document.ts
// 知识库文档侧的接口封装（只放跨页面复用的部分）。
// 文档列表/登记/删除等页面内调用仍留在 KnowledgeDetailPage，避免过度抽象。
import { http } from '@/utils/request';
import type { ChunkConfigPayload } from '@/components/knowledge/ChunkConfigForm';
import type { ParseConfigValue } from '@/components/knowledge/ParseConfigForm';

/** 与后端 DocImpactVO 对齐 */
export interface DocumentImpact {
  documentId: string;
  documentName: string;
  kbId: string;
  kbName: string | null;
  /** 将一并软删的切片数 */
  chunkCount: number;
  /** 将一并物理删除的向量数 */
  vectorCount: number;
  /** 仍启用着该库绑定的 Agent 数（0 表示无人依赖） */
  boundAgentCount: number;
  status: string;
  /** 是否有失败原因（用于提示可重新解析） */
  failed: boolean;
}

/** 与后端 BatchResultVO 对齐 */
export interface BatchResult {
  total: number;
  succeeded: number;
  failed: number;
  items: Array<{
    documentId: string;
    success: boolean;
    code?: number | null;
    message?: string | null;
  }>;
}

export interface ChunkPreviewDTO {
  chunkConfig?: ChunkConfigPayload | null;
  parseConfig?: ParseConfigValue | null;
  limit?: number;
}

export interface ChunkPreviewItem {
  chunkOrd: number;
  content: string;
  charCount: number;
  pageStart: number | null;
  pageEnd: number | null;
  blockTypes: string[];
}

export interface ChunkPreviewVO {
  totalChunks: number;
  totalChars: number;
  truncated: boolean;
  chunks: ChunkPreviewItem[];
}

/**
 * 只读切分预览，不落库。
 * chunkConfig / parseConfig 为 null 或缺省时由后端按配置快照优先级链解析。
 */
export const chunkPreview = (kbId: string, docId: string, body: ChunkPreviewDTO) =>
  http.post<ChunkPreviewVO>(
    `/knowledge-bases/${kbId}/documents/${docId}/chunk-preview`,
    body,
    { timeout: 60000 }
  );

/**
 * 删除影响预览（只读）。
 *
 * 用于删除确认弹窗：告诉用户「删这文档会连带清掉多少切片/向量、是否被 Agent 依赖」。
 */
export const getDocumentImpact = (docId: string) =>
  http.get<DocumentImpact>(`/documents/${docId}/impact`);

/**
 * 批量删除文档。
 *
 * 逐条独立处理，单条失败不影响其余；所有 docId 必须属于该知识库。
 */
export const batchDeleteDocuments = (kbId: string, documentIds: string[]) =>
  http.post<BatchResult>(`/knowledge-bases/${kbId}/documents/batch-delete`, {
    documentIds,
  });

/**
 * 批量重新解析。
 *
 * FAILED 文档直接重建；READY 文档需要 confirmOverwrite=true（覆盖手工编辑过的切片），
 * 否则这些条目在结果里单独返回 44002，不影响其它条目。
 *
 * chunkConfig：给所有选中文档统一指定切分策略；不传则各自沿用自己的快照。
 */
export const batchReparseDocuments = (
  kbId: string,
  documentIds: string[],
  confirmOverwrite = false,
  chunkConfig?: ChunkConfigPayload | null,
  parseConfig?: ParseConfigValue | null
) =>
  http.post<BatchResult>(`/knowledge-bases/${kbId}/documents/batch-reparse`, {
    documentIds,
    confirmOverwrite,
    ...(chunkConfig ? { chunkConfig } : {}),
    ...(parseConfig ? { parseConfig } : {}),
  });

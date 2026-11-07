// minicoze-web/src/api/document.ts
// 知识库文档侧的接口封装（只放跨页面复用的部分）。
// 文档列表/登记/删除等页面内调用仍留在 KnowledgeDetailPage，避免过度抽象。
import { http } from '@/utils/request';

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
 * 批量重新解析（仅 FAILED 文档）。
 *
 * 非 FAILED 的文档会在结果里单独返回 44002，不影响其它条目。
 */
export const batchReparseDocuments = (kbId: string, documentIds: string[]) =>
  http.post<BatchResult>(`/knowledge-bases/${kbId}/documents/batch-reparse`, {
    documentIds,
  });

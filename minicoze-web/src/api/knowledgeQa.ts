import { http } from '@/utils/request';

/** 与后端 QaPairVO 对齐；ID 均为字符串雪花 ID。 */
export interface QaPairVO {
  qaId: string;
  kbId: string;
  /** null 表示该问答不归属某篇文档 */
  documentId: string | null;
  question: string;
  answer: string;
  enabled: boolean;
  /** false 表示尚未生成向量，当前无法通过检索命中 */
  vectorized: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface QaPairPayload {
  question: string;
  answer: string;
  /** 不关联文档时省略该字段 */
  documentId?: string | null;
}

/** 查询当前知识库的全部问答对。 */
export const getKnowledgeQaPairs = (kbId: string, options?: { silent?: boolean }) =>
  http.get<QaPairVO[]>(`/knowledge-bases/${kbId}/qa-pairs`, options);

/** 新建问答对。 */
export const createKnowledgeQaPair = (kbId: string, body: QaPairPayload) =>
  http.post<QaPairVO>(`/knowledge-bases/${kbId}/qa-pairs`, body);

/** 更新问答对；后端仅在 question 变化时重算向量。 */
export const updateKnowledgeQaPair = (
  kbId: string,
  qaId: string,
  body: QaPairPayload
) => http.put<QaPairVO>(`/knowledge-bases/${kbId}/qa-pairs/${qaId}`, body);

/** 启用或停用问答对。 */
export const setKnowledgeQaPairEnabled = (
  kbId: string,
  qaId: string,
  enabled: boolean
) => http.put<void>(
  `/knowledge-bases/${kbId}/qa-pairs/${qaId}/enabled`,
  { enabled }
);

/** 删除问答对。 */
export const deleteKnowledgeQaPair = (kbId: string, qaId: string) =>
  http.delete<void>(`/knowledge-bases/${kbId}/qa-pairs/${qaId}`);

/** 同步重建当前知识库全部问答向量，接口返回本次处理条数。 */
export const revectorizeKnowledgeQaPairs = (kbId: string) =>
  http.post<number>(`/knowledge-bases/${kbId}/qa-pairs/revectorize`);

import { http } from '@/utils/request';

export interface KnowledgeEvalSet {
  evalSetId: string;
  kbId: string;
  name: string;
  description: string | null;
  caseCount: number;
  createdAt: string;
  updatedAt?: string | null;
}

export interface KnowledgeEvalCase {
  caseId: string;
  evalSetId: string;
  question: string;
  expectedDocumentIds: string[];
  expectedChunkIds: string[];
  notes: string | null;
  createdAt: string;
  updatedAt?: string | null;
}

export interface KnowledgeEvalRunCase {
  caseId: string;
  question: string;
  returnedChunkIds: string[];
  returnedDocIds: string[];
  expectedDocumentIds: string[];
  expectedChunkIds: string[];
  hit: boolean;
  rank: number;
  docRecall: number;
  chunkRecall: number;
  costMs: number;
}

export interface KnowledgeEvalRunResult {
  evalSetId: string;
  topK: number;
  minScore: number | null;
  hybridAlpha: number | null;
  caseCount: number;
  hitCount: number;
  hitRate: number;
  mrr: number;
  meanDocRecall: number;
  meanChunkRecall: number;
  costMs: number;
  cases: KnowledgeEvalRunCase[];
}

export interface KnowledgeEvalRunConfig {
  topK?: number;
  minScore?: number;
  hybridAlpha?: number;
}

export const listKnowledgeEvalSets = (kbId: string, options?: { silent?: boolean }) =>
  http.get<{ list: KnowledgeEvalSet[] } | KnowledgeEvalSet[]>(
    `/knowledge-bases/${kbId}/eval-sets`, options
  );

export const createKnowledgeEvalSet = (
  kbId: string,
  body: { name: string; description?: string }
) => http.post<KnowledgeEvalSet>(`/knowledge-bases/${kbId}/eval-sets`, body);

export const updateKnowledgeEvalSet = (
  kbId: string,
  setId: string,
  body: { name: string; description?: string }
) => http.put<KnowledgeEvalSet>(`/knowledge-bases/${kbId}/eval-sets/${setId}`, body);

export const deleteKnowledgeEvalSet = (kbId: string, setId: string) =>
  http.delete<void>(`/knowledge-bases/${kbId}/eval-sets/${setId}`);

export const listKnowledgeEvalCases = (kbId: string, setId: string, options?: { silent?: boolean }) =>
  http.get<{ list: KnowledgeEvalCase[] } | KnowledgeEvalCase[]>(
    `/knowledge-bases/${kbId}/eval-sets/${setId}/cases`, options
  );

export const createKnowledgeEvalCase = (
  kbId: string,
  setId: string,
  body: {
    question: string;
    expectedDocumentIds: string[];
    expectedChunkIds: string[];
    notes?: string;
  }
) => http.post<KnowledgeEvalCase>(`/knowledge-bases/${kbId}/eval-sets/${setId}/cases`, body);

export const updateKnowledgeEvalCase = (
  kbId: string,
  setId: string,
  caseId: string,
  body: {
    question: string;
    expectedDocumentIds: string[];
    expectedChunkIds: string[];
    notes?: string;
  }
) => http.put<KnowledgeEvalCase>(
  `/knowledge-bases/${kbId}/eval-sets/${setId}/cases/${caseId}`, body
);

export const deleteKnowledgeEvalCase = (kbId: string, setId: string, caseId: string) =>
  http.delete<void>(`/knowledge-bases/${kbId}/eval-sets/${setId}/cases/${caseId}`);

export const runKnowledgeEvalSet = (
  kbId: string,
  setId: string,
  body: KnowledgeEvalRunConfig = {}
) => http.post<KnowledgeEvalRunResult>(
  `/knowledge-bases/${kbId}/eval-sets/${setId}/run`, body,
  { timeout: 300000 }
);

export const runKnowledgeEvalCase = (
  kbId: string,
  setId: string,
  caseId: string,
  body: KnowledgeEvalRunConfig = {}
) => http.post<KnowledgeEvalRunCase>(
  `/knowledge-bases/${kbId}/eval-sets/cases/${caseId}/run`, body,
  { timeout: 120000 }
);

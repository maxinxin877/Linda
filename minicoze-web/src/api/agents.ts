import { http } from '../utils/request';

export type AgentStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';

export type AgentItem = {
  id: string;
  name: string;
  description: string | null;
  avatarUrl?: string | null;
  status: AgentStatus;
  revision?: string;
  createdAt?: string;
  updatedAt?: string;
};

export type AgentListResponse = {
  items: AgentItem[];
  total: number;
  page: number;
  pageSize: number;
};

export function getAgents(): Promise<AgentListResponse> {
  return http.get<AgentListResponse>('/agents', {
    params: {
      page: 1,
      pageSize: 20,
      status: 'PUBLISHED'
    }
  });
}

// minicoze-web/src/api/health.ts
import type { HealthData } from '../types/api';
import { http } from '../utils/request';

/** 健康检查占位接口：GET /api/health */
export const getHealth = (): Promise<HealthData> => http.get<HealthData>('/health');

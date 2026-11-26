// minicoze-web/src/components/agentEval/useExperimentPoll.ts
import { useEffect, useRef, useState } from 'react';
import { getExperiment } from '../../api/agentEval';
import { isTerminal } from './evalStatus';
import type { ExperimentDetailVO } from '../../types/agentEval';

/** 文档 §6.1 建议的轮询间隔 */
const POLL_INTERVAL_MS = 2000;

/**
 * 轮询实验详情，直到终态或组件卸载。
 *
 * 三个不能省的细节：
 * - 用 setTimeout 链而不是 setInterval：一次请求没回来就发下一次，慢网络下会堆出并发请求；
 * - 请求配 silent：刚发起那一瞬查不到是常态，失败弹 toast 只会吓人；
 * - 失败之后仍然继续轮：单次网络抖动不该把页面钉死在错误态，但错误本身留着，
 *   调用方在「一条数据都没拿到」时才把它渲染成错误页。
 */
export function useExperimentPoll(experimentId: string | null) {
  const [data, setData] = useState<ExperimentDetailVO | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const aliveRef = useRef(true);
  const timerRef = useRef<number | null>(null);

  useEffect(() => {
    aliveRef.current = true;
    setData(null);
    setError(null);
    setLoading(true);

    if (!experimentId) {
      setLoading(false);
      return () => {
        aliveRef.current = false;
      };
    }

    const tick = async (): Promise<void> => {
      try {
        const detail = await getExperiment(experimentId, { silent: true });
        if (!aliveRef.current) return;
        setData(detail);
        setError(null);
        if (!isTerminal(detail.status)) {
          timerRef.current = window.setTimeout(tick, POLL_INTERVAL_MS);
        }
      } catch (requestError) {
        if (!aliveRef.current) return;
        setError(requestError);
        timerRef.current = window.setTimeout(tick, POLL_INTERVAL_MS);
      } finally {
        if (aliveRef.current) setLoading(false);
      }
    };

    void tick();

    return () => {
      aliveRef.current = false;
      if (timerRef.current !== null) window.clearTimeout(timerRef.current);
    };
  }, [experimentId]);

  return { data, loading, error };
}

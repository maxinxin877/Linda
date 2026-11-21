-- 上下文压缩耗时：本轮若触发了压缩，额外调一次模型所花的时间。
--
-- 为什么需要这一列（docs/74 第四章 4.2）：
--   compressIfNeeded() 在流开始**之前**同步执行，且压缩本身要再调一次 LLM。
--   一旦触发，首字前就多出一次完整模型往返（实测 1.2-2.0s，长上下文更久）。
--   此前完全没有这个指标，所以「压缩到底吃多少时间」只能估。
--
-- 为什么单独一列而不是并进 prepare_cost_ms：
--   两者发生在不同阶段、由不同代码产生：
--     prepare_cost_ms  请求线程，持行锁，含 6 次 SQL
--     compress_cost_ms 流式线程，不持锁，含一次 LLM 调用
--   合并后若数值异常，无法判断该去优化哪一边。分开才能定位。
--
-- 0 表示「本轮没触发压缩」；NULL 表示历史数据（没测过）。
-- 这个区分很重要：把「没压缩」记成 NULL 会让人误以为「没测」。
ALTER TABLE agent_trace ADD COLUMN IF NOT EXISTS compress_cost_ms INTEGER;

COMMENT ON COLUMN agent_trace.compress_cost_ms IS
    '上下文压缩耗时（毫秒）；0 表示本轮未触发压缩，NULL 表示历史数据未测量';

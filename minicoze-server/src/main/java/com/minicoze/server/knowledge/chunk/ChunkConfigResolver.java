package com.minicoze.server.knowledge.chunk;

import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 切片配置的优先级解析。
 *
 * 优先级链（从高到低）：
 * <pre>
 * 登记： 请求配置 → 库级默认 → 全局默认
 * reparse：请求配置 → 文档快照 → 库级默认 → 全局默认
 * </pre>
 *
 * 🔴 为什么 reparse 要排在库级默认前面：文档快照是「这份文档上次是按什么切的」
 * 的事实。存量文档重解析时若直接继承库级默认，用户改了库级设置就会把
 * 所有历史文档的切法静默换掉 —— 而这些文档的切片是已经写死、可能被人手工编辑过的。
 * 要换策略必须显式传配置。
 */
@Component
public class ChunkConfigResolver {

    /** 登记：请求配置优先，其次库级默认，最后全局默认 */
    public ChunkConfig resolveForRegister(ChunkConfig requested, Map<String, Object> kbChunkConfig) {
        if (requested != null) {
            return requested;
        }
        return fromDb(kbChunkConfig, ChunkConfig.defaults());
    }

    /** reparse：请求配置优先，其次文档快照，再次库级默认，最后全局默认 */
    public ChunkConfig resolveForReparse(ChunkConfig requested,
                                          Map<String, Object> docChunkConfig,
                                          Map<String, Object> kbChunkConfig) {
        if (requested != null) {
            return requested;
        }
        ChunkConfig snapshot = fromDb(docChunkConfig, null);
        if (snapshot != null) {
            return snapshot;
        }
        return fromDb(kbChunkConfig, ChunkConfig.defaults());
    }

    /**
     * 读库里的 JSONB 配置。
     *
     * 读库路径必须宽容：库里存的值都是写入时校验过的，但历史行可能缺字段
     * 或格式变了。解析失败时回退到兜底值，不能让一行脏数据把整个索引任务带崩。
     */
    private ChunkConfig fromDb(Map<String, Object> raw, ChunkConfig fallback) {
        if (raw == null || raw.isEmpty()) {
            return fallback;
        }
        ChunkConfig parsed = ChunkConfig.fromMap(raw);
        return parsed == null ? fallback : parsed;
    }
}

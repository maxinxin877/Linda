package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.parser.ParseConfig;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 解析配置的优先级解析。
 *
 * 优先级链（从高到低）：
 * <pre>
 * 登记：  请求配置 → 库级默认 → 全关
 * reparse：请求配置 → 文档快照 → 库级默认 → 全关
 * </pre>
 *
 * reparse 把文档快照排在库级默认前面，理由与 {@code ChunkConfigResolver} 相同：
 * 快照是「这份文档上次是按什么解析的事实」。改库级设置不该把历史文档的解析方式静默换掉 ——
 * 那些切片是已经写死、可能被人手工编辑过的。要换必须显式传配置。
 */
@Component
public class ParseConfigResolver {

    /** 登记：请求配置优先，其次库级默认，最后全关 */
    public ParseConfig resolveForRegister(ParseConfig requested, Map<String, Object> kbParseConfig) {
        if (requested != null) {
            return requested;
        }
        return fromDb(kbParseConfig, ParseConfig.defaults());
    }

    /** reparse：请求配置优先，其次文档快照，再次库级默认，最后全关 */
    public ParseConfig resolveForReparse(ParseConfig requested,
                                         Map<String, Object> docParseConfig,
                                         Map<String, Object> kbParseConfig) {
        if (requested != null) {
            return requested;
        }
        ParseConfig snapshot = fromDb(docParseConfig, null);
        if (snapshot != null) {
            return snapshot;
        }
        return fromDb(kbParseConfig, ParseConfig.defaults());
    }

    /**
     * 读库里的 JSONB 配置。
     *
     * 读库路径必须宽容：库里存的值都是写入时校验过的，但历史行可能缺字段或格式变了。
     * 解析失败回退到兜底值，不能让一行脏数据把整个索引任务带崩。
     */
    private ParseConfig fromDb(Map<String, Object> raw, ParseConfig fallback) {
        if (raw == null || raw.isEmpty()) {
            return fallback;
        }
        ParseConfig parsed = ParseConfig.fromMap(raw);
        return parsed == null ? fallback : parsed;
    }
}

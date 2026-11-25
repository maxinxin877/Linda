package com.minicoze.server.common.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 把超大 JSON 压成「截断标记 + 前 N 字符」再入库。
 *
 * 为什么必须压：run_node.input/output 与 plugin_invocation.args_summary/output_summary
 * 都是把用户/模型内容整段塞进 jsonb。一次长文档 LLM 调用或一个大 JSON 接口就能写进几 MB，
 * 单行膨胀后列表查询、备份、迁移全都跟着变慢，而这些内容的可读部分只有开头几 KB。
 *
 * 为什么换成标记对象，而不是把原字段截断：两列都是 jsonb，写非 JSON 直接报错；
 * 若在原字段里塞截断后的字符串，前端按原字段名取值会拿到一段「看起来正常其实不全」的数据。
 * 整体换成 {@code _truncated} 标记，调用方能明确判断「这里不全」，不会误当真实结果用。
 *
 * 为什么按字符数而不是字节数：列宽与 JSON 解析都以字符为单位，按 String.length 截断
 * 不会把多字节字符切成乱码（按字节切需要额外处理代理对）。
 */
public final class JsonTruncator {

    /**
     * 默认上限 100KB 字符。
     *
     * 取值依据：前端节点详情面板一次展示不了这么多，正常 LLM 回答在几千字符内；
     * 100KB 给「整段 JSON 结构化输出」留足余量，又能把几 MB 的异常写入挡在库外。
     */
    public static final int DEFAULT_MAX_CHARS = 100 * 1024;

    /** 截断标记：前端见到它就不该把该节点输出当正常数据解析 */
    public static final String FIELD_TRUNCATED = "_truncated";

    /** 截断前的字符数，用于判断「丢了多少」，也是排查大输出的唯一线索 */
    public static final String FIELD_ORIGINAL_CHARS = "_originalChars";

    /** 保留的前 N 字符原文，便于人工快速看一眼内容是什么 */
    public static final String FIELD_PREVIEW = "_preview";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private JsonTruncator() {
    }

    /**
     * 按默认上限截断。
     *
     * @param node 待入库的 JSON，允许为 null
     * @return 未超限时返回原对象（不做拷贝，避免无谓的对象构建）；超限时返回标记对象
     */
    public static JsonNode truncate(JsonNode node) {
        return truncate(node, DEFAULT_MAX_CHARS);
    }

    /**
     * 按指定上限截断。
     *
     * - null 与 JSON null 原样返回：调用方本来就没有内容可存，补一个标记对象反而会让
     *   「没输出」变成「输出被截断」，语义被改坏
     * - maxChars 非正时不截断：调用方显式关掉限制（如单测比对全文）
     * - 长度判定用 toString 后的字符数，与真实入库宽度一致
     */
    public static JsonNode truncate(JsonNode node, int maxChars) {
        if (node == null || node.isNull() || maxChars <= 0) {
            return node;
        }
        String text = node.toString();
        if (text.length() <= maxChars) {
            return node;
        }
        ObjectNode marked = NODES.objectNode();
        marked.put(FIELD_TRUNCATED, true);
        marked.put(FIELD_ORIGINAL_CHARS, text.length());
        marked.put(FIELD_PREVIEW, text.substring(0, maxChars));
        return marked;
    }

    /**
     * 判断一个已入库的 JSON 是不是截断标记对象。
     *
     * 供查询侧使用：返回给前端的运行详情要不要提示「内容不完整」，靠它判断。
     */
    public static boolean isTruncated(JsonNode node) {
        return node != null
                && node.isObject()
                && node.has(FIELD_TRUNCATED)
                && node.get(FIELD_TRUNCATED).asBoolean(false);
    }
}

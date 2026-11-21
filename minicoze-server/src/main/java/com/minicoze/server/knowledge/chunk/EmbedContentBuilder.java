package com.minicoze.server.knowledge.chunk;

import com.minicoze.server.knowledge.parser.ParseConfig;
import org.springframework.stereotype.Component;

/**
 * 向量输入文本的构造：表格双版本 + 上下文增强。
 *
 * 只影响**向量输入**，不改 {@code content} —— 人读的那份必须是表格、不能凭空多一行文档名。
 * 两者都没开（或算出来与 content 相同）时返回 null，落库即 NULL，
 * 检索与展示回退 {@code content}（存量行为零变化）。
 */
@Component
public class EmbedContentBuilder {

    private final TableNarrative narrative = new TableNarrative();

    /**
     * 构造向量输入文本。
     *
     * @param content      切片正文
     * @param config       解析配置；null 视为全关
     * @param documentName 文档名（上下文增强用）
     * @return 向量输入文本；与 {@code content} 无差别时返回 null
     */
    public String build(String content, ParseConfig config, String documentName) {
        return build(content, config, documentName, null);
    }

    /**
     * 构造向量输入文本（带切片配置）。
     *
     * {@code default} 档（字符窗）不做上下文增强：字符窗的语义是「固定 N 字符」，
     * 前置文档名会破坏窗口与重叠的语义 —— 切出来的「窗口」已经不是原来那个窗口了。
     * 表格双版本不受影响：它是内容改写，不是长度注入。
     *
     * @param content      切片正文
     * @param config       解析配置；null 视为全关
     * @param documentName 文档名（上下文增强用）
     * @param chunkConfig  切片配置；null = 不做档位限制
     * @return 向量输入文本；与 {@code content} 无差别时返回 null
     */
    public String build(String content, ParseConfig config, String documentName, ChunkConfig chunkConfig) {
        if (content == null || config == null) {
            return null;
        }
        String result = content;
        if (config.tableDualVersion()) {
            String tableText = narrative.toNarrative(result);
            if (tableText != null) {
                result = tableText;
            }
        }
        if (config.contextEnhancement() && documentName != null && !documentName.isBlank()
                && !isDefaultStrategy(chunkConfig)) {
            result = prependDocumentName(result, documentName.trim());
        }
        return result.equals(content) ? null : result;
    }

    /** default 档（字符窗）不做上下文增强 */
    private boolean isDefaultStrategy(ChunkConfig chunkConfig) {
        return chunkConfig != null && ChunkConfig.STRATEGY_DEFAULT.equals(chunkConfig.strategy());
    }

    /** 前置文档名；正文里已有同名标题就不重复注入 */
    private String prependDocumentName(String content, String documentName) {
        if (content.startsWith("# " + documentName) || content.startsWith(documentName + "\n")) {
            return content;
        }
        return documentName + "\n" + content;
    }
}

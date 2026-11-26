package com.minicoze.server.knowledge.parser;

/**
 * 文档解析器：把某种格式的字节流解析成统一的块序列。
 *
 * 实现类按 {@code @Component} 注册，{@link ParserRegistry} 在启动时按
 * {@link #supports(String)} 建索引；同一类型命中多个实现会在启动时失败，
 * 而不是等到运行时随机挑一个。
 */
public interface DocumentParser {

    /**
     * 是否处理该文件类型。
     *
     * @param fileType 文件类型（小写，不含点）：pdf / docx / md / txt / doc
     */
    boolean supports(String fileType);

    /**
     * 解析为块序列（带库级解析配置）。
     *
     * <p>默认实现忽略配置，只有需要「按库开关决定行为」的解析器（如 PDF 的云端补扫）才覆写。
     *
     * @param bytes    文件字节
     * @param fileType 文件类型（小写，不含点）
     * @param config   库级解析配置（null = 全关）
     * @throws com.minicoze.server.common.exception.BusinessException 解析失败（44017）
     *         或 PDF 无文本层（44018）
     */
    default ParsedDocument parse(byte[] bytes, String fileType,
                                 com.minicoze.server.knowledge.parser.ParseConfig config) {
        return parse(bytes, fileType);
    }

    /**
     * 解析为块序列（带库级配置 + 是否允许昂贵兜底）。
     *
     * <p>默认忽略「是否允许昂贵兜底」，只有 PDF 这类可能触发整篇模型（MinerU）的解析器才覆写。
     * 切分预览传 false，避免为了预览等几十秒的整篇解析。
     */
    default ParsedDocument parse(byte[] bytes, String fileType,
                                 com.minicoze.server.knowledge.parser.ParseConfig config,
                                 boolean allowExpensive) {
        return parse(bytes, fileType, config);
    }

    /**
     * 解析为块序列。
     *
     * @param bytes    文件字节
     * @param fileType 文件类型（小写，不含点）
     * @throws com.minicoze.server.common.exception.BusinessException 解析失败（44017）
     *         或 PDF 无文本层（44018）
     */
    ParsedDocument parse(byte[] bytes, String fileType);
}

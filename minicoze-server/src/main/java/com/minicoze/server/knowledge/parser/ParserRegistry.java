package com.minicoze.server.knowledge.parser;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 解析器注册表：按文件类型挑解析器。
 *
 * 装配期就暴露歧义：同一 fileType 命中多个实现直接抛异常（启动失败），
 * 而不是等到运行时随机挑一个 —— 后者会让「某个格式解析结果变了」这种问题
 * 变成查不出来的灵异事件。
 */
@Component
public class ParserRegistry {

    private final Map<String, DocumentParser> parsers = new HashMap<>();

    public ParserRegistry(List<DocumentParser> documentParsers) {
        for (DocumentParser parser : documentParsers) {
            for (String fileType : supportedTypes(parser)) {
                DocumentParser exists = parsers.putIfAbsent(fileType, parser);
                if (exists != null) {
                    throw new IllegalStateException("文件类型 " + fileType + " 有多个解析器："
                            + exists.getClass().getSimpleName() + " 与 " + parser.getClass().getSimpleName());
                }
            }
        }
    }

    /** 收集该解析器支持的所有类型（默认只认 markdown/txt/pdf/doc/docx） */
    private List<String> supportedTypes(DocumentParser parser) {
        return List.of("md", "txt", "pdf", "doc", "docx").stream()
                .filter(parser::supports)
                .toList();
    }

    /**
     * 解析文件字节为块序列（带库级解析配置）。
     *
     * @throws BusinessException 不支持的类型（44017）
     */
    public ParsedDocument parse(byte[] bytes, String fileType, ParseConfig config) {
        return parse(bytes, fileType, config, true);
    }

    /**
     * 解析文件字节为块序列（带库级配置 + 是否允许昂贵兜底）。
     *
     * @param allowExpensive 是否允许整篇模型（MinerU）等昂贵兜底；切分预览传 false
     */
    public ParsedDocument parse(byte[] bytes, String fileType, ParseConfig config,
                                boolean allowExpensive) {
        String type = fileType == null ? "" : fileType.toLowerCase();
        DocumentParser parser = parsers.get(type);
        if (parser == null) {
            throw new BusinessException(ErrorCode.DOCUMENT_PARSE_FAILED, "不支持的文件类型：" + fileType);
        }
        return parser.parse(bytes, type, config, allowExpensive);
    }

    /**
     * 解析文件字节为块序列（无库级配置，等价于全关）。
     *
     * @throws BusinessException 不支持的类型（44017）
     */
    public ParsedDocument parse(byte[] bytes, String fileType) {
        return parse(bytes, fileType, ParseConfig.defaults());
    }
}

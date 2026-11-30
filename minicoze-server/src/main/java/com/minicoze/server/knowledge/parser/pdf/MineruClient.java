package com.minicoze.server.knowledge.parser.pdf;

import com.minicoze.server.knowledge.parser.DocBlock;
import java.util.List;

/**
 * MinerU 整篇解析客户端（本地 CLI 兜底）。
 *
 * <p>只在「Fast/Standard 之后，文档级低质量页占比超阈值或无文本层」时调用；
 * 返回的是整篇结构化块（带页码），调用方用它对低质量结果做替换，而不是追加。
 *
 * <p>失败必须抛异常：编排层要降级为常规补扫，不能因为 MinerU 挂掉让整篇文档失败。
 */
public interface MineruClient {

    /** 整篇解析结果：页数 + 块序列 + 非致命提示 */
    record MineruResult(int pages, List<DocBlock> blocks, List<String> warnings) {

        public MineruResult {
            blocks = blocks == null ? List.of() : List.copyOf(blocks);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        public boolean isEmpty() {
            return blocks.isEmpty();
        }
    }

    /** 是否启用且已配置地址（未启用时路由不会走到这里） */
    boolean available();

    /**
     * 解析整篇 PDF。
     *
     * @param pdfBytes 原始字节（由 Java 传给 Python，Python 再交给 MinerU CLI）
     * @throws RuntimeException 调用失败/超时/返回异常
     */
    MineruResult parse(byte[] pdfBytes);
}
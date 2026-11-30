package com.minicoze.server.knowledge.parser.pdf;

import com.minicoze.server.knowledge.parser.DocBlock;
import java.util.List;

/**
 * PDF 探测结果：路由策略所依据的「廉价事实」。
 *
 * <p>探测本身就用 Fast 路径抽取一次（PDFBox），后续策略直接复用这份块，
 * 避免「为了决定用哪个策略先跑一次重活」——那样开启 STANDARD 后每个 PDF 都要解析两遍。
 *
 * @param pages          页数
 * @param blocks         逐页抽取出的段落块（已带页码）
 * @param charsPerPage   每页平均文本字符数
 * @param imageCoverage  含图片页的占比（0..1）
 * @param garbledRatio   替换字符/不可打印字符占比（0..1）
 */
public record PdfProbe(int pages,
                       List<DocBlock> blocks,
                       double charsPerPage,
                       double imageCoverage,
                       double garbledRatio) {

    public PdfProbe {
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
    }

    /** 有页但抽不出任何文本 → 没有文本层（扫描件） */
    public boolean textless() {
        return pages > 0 && blocks.isEmpty();
    }
}
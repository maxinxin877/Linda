package com.minicoze.server.knowledge.chunk;

import com.minicoze.server.knowledge.parser.BlockType;
import com.minicoze.server.knowledge.parser.DocBlock;
import com.minicoze.server.knowledge.parser.ParsedDocument;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;

/**
 * 统一的结构感知切片器：吃块序列，产出切片。
 *
 * 三种格式共用这一套算法 —— 差异只在「块从哪来」，不在「怎么切」。
 *
 * 切分规则：
 * - 标题是硬边界（每个标题自带完整标题链作为上下文，标题本体不进正文）；
 * - 表格与代码块是原子块，不跨块切断，超长按行切开并标「（续）」；
 * - 其余按段落累积到字符上限，切点位置由 {@link ChunkBoundary} 决定。
 *
 * 标题链本身也计入 chunk 长度，所以链长有上限（{@code chunkSize - MIN_BODY}），
 * 超长标题会被截短，保证任何 chunk 都不超过上限。
 */
@Component
public class DocumentChunker {

    /** 标题链至少要给正文留的预算，否则正文没地方放 */
    private static final int MIN_BODY = 100;

    /** 超长块被切开后，续块的前缀标记 */
    private static final String CONTINUATION = "（续）";

    /** 段落之间的分隔符：保留 Markdown 源里的空行结构，段落粘成一句会读不懂 */
    private static final String SEPARATOR = "\n\n";

    /**
     * 切片。
     *
     * @param document 解析结果
     * @param config   切片配置；null 按默认档（字符窗 500/50）
     */
    public List<ChunkResult> chunk(ParsedDocument document, ChunkConfig config) {
        return chunk(document, config, null);
    }

    /**
     * 切片（带块类型收集）。
     *
     * <p>{@code blockTypesSink} 非 null 时，每产出一个 chunk 就往里追加该 chunk
     * 正文里出现过的块类型名（与 chunk 一一对应，同序；default 档恒为空列表）。
     * 只读侧（切分预览）用它标注「这块里有哪些内容」，索引链路传 null 不产生额外开销。
     *
     * @param document     解析结果
     * @param config       切片配置；null 按默认档（字符窗 500/50）
     * @param blockTypesSink 块类型收集器；null 表示不收集
     */
    public List<ChunkResult> chunk(ParsedDocument document, ChunkConfig config,
                                   List<List<String>> blockTypesSink) {
        if (document == null) {
            return blockTypesSink == null ? List.of() : new ArrayList<>();
        }
        ChunkConfig effective = config == null ? ChunkConfig.defaults() : config;
        if (ChunkConfig.STRATEGY_DEFAULT.equals(effective.strategy())) {
            return chunkByCharacterWindow(document.toPlainText(), effective, blockTypesSink);
        }
        return chunkByStructure(document, effective, blockTypesSink);
    }

    /**
     * 字符窗切片：历史 default 档的行为。
     *
     * 纯文本投影上开窗：空白片丢弃，重叠按字符回退。
     * 走这一档时页码无从归属（窗口可能横跨两页），page 恒为 null；
     * 块类型同样无从归属（正文是投影），sink 恒收空列表。
     */
    private List<ChunkResult> chunkByCharacterWindow(String text, ChunkConfig config,
                                                      List<List<String>> blockTypesSink) {
        List<ChunkResult> chunks = new ArrayList<>();
        if (text == null) {
            return chunks;
        }
        int length = text.length();
        int start = 0;
        while (start < length) {
            int end = Math.min(start + config.chunkSize(), length);
            String piece = text.substring(start, end);
            if (!piece.isBlank()) {
                chunks.add(new ChunkResult(piece, null, null));
                if (blockTypesSink != null) {
                    blockTypesSink.add(List.of());
                }
            }
            if (end >= length) {
                break;
            }
            start = end - config.overlap();
        }
        return chunks;
    }

    /** 结构感知切片：markdown / custom 档 */
    private List<ChunkResult> chunkByStructure(ParsedDocument document, ChunkConfig config,
                                               List<List<String>> blockTypesSink) {
        List<ChunkResult> chunks = new ArrayList<>();
        Map<Integer, String> titles = new TreeMap<>();
        String chain = "";
        Group group = new Group();

        for (DocBlock block : document.blocks()) {
            if (block.isHeading()) {
                flush(chunks, group, chain, blockTypesSink);
                int level = Math.min(Math.max(block.level(), 1), 6);
                // 新的同级/更高级标题出现时清掉更深层级的旧标题，否则会串到下一节
                titles.keySet().removeIf(key -> key > level);
                titles.put(level, block.text());
                chain = renderChain(titles, config.chunkSize());
                continue;
            }
            if (block.isAtomic()) {
                flush(chunks, group, chain, blockTypesSink);
                emitAtomic(chunks, block, chain, config, blockTypesSink);
                continue;
            }
            appendParagraph(chunks, group, chain, block, config, blockTypesSink);
        }
        flush(chunks, group, chain, blockTypesSink);
        return chunks;
    }

    /** 把段落填进当前组；填不下时在边界处下刀，组满则先刷出去 */
    private void appendParagraph(List<ChunkResult> chunks, Group group, String chain,
                                 DocBlock block, ChunkConfig config, List<List<String>> blockTypesSink) {
        String text = block.text();
        if (text == null || text.isEmpty()) {
            return;
        }
        int budget = config.chunkSize() - chain.length();
        if (budget <= 0) {
            budget = 1;
        }
        int pos = 0;
        while (pos < text.length()) {
            // 分隔符也算进预算：否则每接一段就多出 2 字符，chunk 会一点点超限
            int separator = group.isEmpty() ? 0 : SEPARATOR.length();
            int room = budget - group.length() - separator;
            if (room <= 0) {
                flush(chunks, group, chain, blockTypesSink);
                continue;
            }
            if (text.length() - pos <= room) {
                group.append(text.substring(pos), block.page(), block.type());
                return;
            }
            int cut = findCut(text, pos, room, config.boundary(), budget);
            if (cut < 0) {
                // 当前组的剩余空间放不下一个完整句子/词：整段另起一个 chunk。
                // 宁可这个 chunk 短一点也不切碎句子（切碎的句子 embedding 出来是噪声）
                flush(chunks, group, chain, blockTypesSink);
                continue;
            }
            group.append(text.substring(pos, cut), block.page(), block.type());
            pos = skipWhitespace(text, cut);
            flush(chunks, group, chain, blockTypesSink);
        }
    }

    /**
     * 找下刀位置。
     *
     * 返回 -1 = 「当前剩余空间里没有可用的下刀点」，调用方应当把整段挪到下一个 chunk。
     *
     * 句子边界优先落在句末标点后；找不到就退到最近的空白处 ——
     * 宁可切在词间，也不要把一个词劈成两半（劈开的词 embedding 出来是噪声）。
     * 连空白都没有（中文长句）时，只要这一段能装进一个空 chunk，就整段另起，
     * 不硬切句子。
     */
    private int findCut(String text, int pos, int room, ChunkBoundary boundary, int budget) {
        int limit = pos + room;
        if (boundary == ChunkBoundary.SENTENCE) {
            int cut = lastSentenceEnd(text, pos, limit);
            if (cut > pos) {
                return cut;
            }
            // 剩余空间里放不下一个完整句子
            if (text.length() - pos <= budget) {
                return -1;
            }
            // 这一段本身比一个 chunk 还长：宁可超出上限，也不从句子中间切
            int anySentence = lastSentenceEnd(text, pos, text.length());
            if (anySentence > pos) {
                return anySentence;
            }
            int space = lastWhitespace(text, pos, limit);
            if (space > pos) {
                return space;
            }
            return limit;
        }
        if (boundary == ChunkBoundary.PARAGRAPH) {
            int cut = text.lastIndexOf('\n', limit - 1);
            if (cut > pos) {
                return cut + 1;
            }
            if (text.length() - pos <= budget) {
                return -1;
            }
            return limit;
        }
        return limit;
    }

    /** 区间内最后一个句末标点的后一位；没有返回 -1 */
    private int lastSentenceEnd(String text, int pos, int limit) {
        for (int i = limit - 1; i > pos; i--) {
            char c = text.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '；'
                    || c == '!' || c == '?' || c == ';') {
                return i + 1;
            }
            // 英文句点：后面跟空白才算句末（否则会切在 "3.14" 这种小数上）
            if (c == '.' && i + 1 < text.length() && Character.isWhitespace(text.charAt(i + 1))) {
                return i + 1;
            }
        }
        return -1;
    }

    /** 区间内最后一个空白字符的位置；没有返回 -1 */
    private int lastWhitespace(String text, int pos, int limit) {
        for (int i = limit - 1; i > pos; i--) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /** 跳过切点后的连续空白：下一片不该以空格开头 */
    private int skipWhitespace(String text, int pos) {
        int i = pos;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    /** 原子块独立成片；超长时按行切开，续片带「（续）」标记 */
    private void emitAtomic(List<ChunkResult> chunks, DocBlock block, String chain, ChunkConfig config,
                            List<List<String>> blockTypesSink) {
        int budget = config.chunkSize() - chain.length() - CONTINUATION.length() - 1;
        List<String> pieces = splitByLines(block.text(), budget);
        for (int i = 0; i < pieces.size(); i++) {
            String prefix = i == 0 ? chain : chain + CONTINUATION + "\n";
            chunks.add(new ChunkResult(prefix + stripTrailingNewlines(pieces.get(i)),
                    block.page(), block.page()));
            if (blockTypesSink != null) {
                blockTypesSink.add(List.of(block.type().name()));
            }
        }
    }

    /**
     * 标题链：从外到内逐级展开，末尾留一个空行把标题与正文隔开。
     *
     * 链长必须收敛到上限内：链本身也是 chunk 的一部分，标题再长也不能把 chunk 顶破。
     * 先截最内层（层级最深）的标题文字，不够就逐层丢内层标题。
     */
    private String renderChain(Map<Integer, String> titles, int chunkSize) {
        if (titles.isEmpty()) {
            return "";
        }
        int maxChain = chunkSize - MIN_BODY;
        Map<Integer, String> capped = new TreeMap<>(titles);
        String chain = buildChain(capped);
        while (chain.length() > maxChain && !capped.isEmpty()) {
            int deepest = Collections.max(capped.keySet());
            String title = capped.get(deepest);
            int overflow = chain.length() - maxChain;
            if (title.length() > overflow) {
                capped.put(deepest, title.substring(0, title.length() - overflow));
            } else {
                capped.remove(deepest);
            }
            chain = buildChain(capped);
        }
        return capped.isEmpty() ? "" : chain;
    }

    /** 渲染标题链：每级一行，末尾再补一个空行把标题与正文隔开 */
    private String buildChain(Map<Integer, String> titles) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, String> entry : titles.entrySet()) {
            sb.append("#".repeat(entry.getKey())).append(' ').append(entry.getValue()).append('\n');
        }
        return sb.append('\n').toString();
    }

    /** 把累积的正文刷成一个 chunk；标题链为空时不加前缀 */
    private void flush(List<ChunkResult> chunks, Group group, String chain,
                       List<List<String>> blockTypesSink) {
        if (group.isEmpty()) {
            group.reset();
            return;
        }
        String body = stripTrailingWhitespace(group.body());
        if (!body.isBlank()) {
            chunks.add(new ChunkResult(chain + body, group.pageStart(), group.pageEnd()));
            if (blockTypesSink != null) {
                blockTypesSink.add(group.takeBlockTypes());
            }
        }
        group.reset();
    }

    /** 按行切成不超过 budget 的片段；单行本身就超长时按字符硬切 */
    private List<String> splitByLines(String text, int budget) {
        // 预算至少为 1：预算 ≤ 0 时硬切会切不动（end == start）导致死循环
        int limit = Math.max(budget, 1);
        List<String> pieces = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            String candidate = line + "\n";
            if (current.length() > 0 && current.length() + candidate.length() > limit) {
                pieces.add(current.toString());
                current.setLength(0);
            }
            if (candidate.length() > limit) {
                int start = 0;
                while (start < candidate.length()) {
                    int end = Math.min(start + limit, candidate.length());
                    pieces.add(candidate.substring(start, end));
                    start = end;
                }
                continue;
            }
            current.append(candidate);
        }
        if (current.length() > 0) {
            pieces.add(current.toString());
        }
        return pieces;
    }

    /** 只去掉尾随换行，不动其它空白（代码块的缩进要保留） */
    private String stripTrailingNewlines(String text) {
        int end = text.length();
        while (end > 0 && (text.charAt(end - 1) == '\n' || text.charAt(end - 1) == '\r')) {
            end--;
        }
        return text.substring(0, end);
    }

    /**
     * 去掉尾随空白（含空格）。
     *
     * 只去尾部不去头部：代码块首行的缩进是内容的一部分，头部不能碰。
     * 尾部空白对检索没有任何贡献，留着只会让 chunk 末尾凭空多一个字符。
     */
    private String stripTrailingWhitespace(String text) {
        int end = text.length();
        while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    /** 累积中的正文与它的页码范围 */
    private static final class Group {

        private final StringBuilder text = new StringBuilder();
        private final List<BlockType> blockTypes = new ArrayList<>();
        private Integer pageStart;
        private Integer pageEnd;

        int length() {
            return text.length();
        }

        boolean isEmpty() {
            return text.length() == 0;
        }

        String body() {
            return text.toString();
        }

        Integer pageStart() {
            return pageStart;
        }

        Integer pageEnd() {
            return pageEnd;
        }

        /** 追加一段正文；段落之间保留空行（Markdown 源里的结构，去掉会把两段粘成一句） */
        void append(String piece, Integer page, BlockType blockType) {
            if (piece == null || piece.isEmpty()) {
                return;
            }
            if (text.length() > 0) {
                text.append(SEPARATOR);
            }
            text.append(piece);
            if (blockType != null) {
                blockTypes.add(blockType);
            }
            if (page != null) {
                pageStart = (pageStart == null) ? page : Math.min(pageStart, page);
                pageEnd = (pageEnd == null) ? page : Math.max(pageEnd, page);
            }
        }

        /** 组内出现过的块类型（去重、保序）；取走并清空，供 flush 记入 sink */
        List<String> takeBlockTypes() {
            List<String> names = blockTypes.stream().map(Enum::name).distinct().toList();
            blockTypes.clear();
            return names;
        }

        void reset() {
            text.setLength(0);
            pageStart = null;
            pageEnd = null;
            blockTypes.clear();
        }
    }
}

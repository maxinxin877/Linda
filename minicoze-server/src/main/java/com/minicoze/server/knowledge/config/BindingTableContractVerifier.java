package com.minicoze.server.knowledge.config;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

/**
 * 启动期校验 {@code agent_kb_binding} 表结构是否仍满足 RAG 的依赖契约。
 *
 * <p>这张表由核心 A（Agent 模块）拥有，RAG 的检索与挂库都直接依赖它的列与唯一索引。
 * 契约被破坏时，后果分两类：
 *
 * <ul>
 *   <li>列被改名/改类型 → 挂库与对话检索直接 500（{@code column ... does not exist}）；</li>
 *   <li>列存在但映射不上 → 实体字段为 null → 例如 {@code enabled} 为 null 会让该 Agent
 *       的所有绑定库被跳过，<b>检索恒 0 命中且 code 0</b>，前端与监控都无感知。</li>
 * </ul>
 *
 * <p>因此这里选择<b>启动即失败</b>：宁可服务起不来，也不要等到对话链路静默少召回。
 * 破坏项里会写明「哪一列、RAG 用它做什么」，方便对方直接定位。
 *
 * <p>校验内容见 {@link BindingTableContract}。
 */
@Component
public class BindingTableContractVerifier {

    private static final Logger log = LoggerFactory.getLogger(BindingTableContractVerifier.class);

    private static final String COLUMNS_SQL = """
            SELECT column_name, data_type
            FROM information_schema.columns
            WHERE table_schema = current_schema() AND table_name = ?
            """;

    private static final String INDEXES_SQL = """
            SELECT i.relname AS index_name,
                   ix.indisunique AS is_unique,
                   pg_get_expr(ix.indpred, ix.indrelid) AS predicate,
                   pg_get_indexdef(ix.indexrelid, k, true) AS key_column
            FROM pg_index ix
            JOIN pg_class t ON t.oid = ix.indrelid
            JOIN pg_class i ON i.oid = ix.indexrelid
            JOIN pg_namespace n ON n.oid = t.relnamespace
            CROSS JOIN LATERAL generate_series(1, ix.indnkeyatts::int) k
            WHERE t.relname = ? AND n.nspname = current_schema()
            ORDER BY i.relname, k
            """;

    private final JdbcTemplate jdbc;

    public BindingTableContractVerifier(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 启动后校验；契约被破坏时直接让进程启动失败 */
    @EventListener(ApplicationReadyEvent.class)
    public void verifyOnStartup() {
        BindingTableContract.Snapshot snapshot = readSnapshot();
        List<String> violations = BindingTableContract.verify(snapshot);
        if (!violations.isEmpty()) {
            throw new IllegalStateException(buildFailureMessage(violations));
        }
        for (String warning : BindingTableContract.semanticWarnings(snapshot)) {
            log.warn("[rag] 绑定表契约提醒：{}", warning);
        }
        log.info("[rag] 绑定表契约校验通过：{} 的列与唯一索引满足 RAG 依赖（该表由 {} 拥有，RAG 只消费）",
                BindingTableContract.TABLE, BindingTableContract.OWNER_MODULE);
    }

    /**
     * 契约被破坏时的报错文案。
     *
     * <p>🔴 这条消息是给<b>改表的人</b>（core A）看的，不是给运维看的：
     * 必须当场说清「表归谁」「你改了什么会让 RAG 怎么坏」「你的迁移该怎么写」，
     * 否则对方只能去翻文档或直接问人，故障就会卡在这里。
     */
    static String buildFailureMessage(List<String> violations) {
        StringBuilder sb = new StringBuilder();
        sb.append("知识库绑定表契约校验失败\n");
        sb.append("表 ").append(BindingTableContract.TABLE).append(" 由 ")
                .append(BindingTableContract.OWNER_MODULE).append(" 拥有。")
                .append(BindingTableContract.OWNERSHIP_NOTE).append('\n');
        sb.append("以下改动会让 RAG 侧出问题：\n  - ")
                .append(String.join("\n  - ", violations)).append('\n');
        sb.append("迁移这张表时必须遵守：\n  - ")
                .append(String.join("\n  - ", BindingTableContract.MIGRATION_REQUIREMENTS)).append('\n');
        sb.append("详见 docs/knowledge-binding-table-contract.md");
        return sb.toString();
    }

    /**
     * 现场读取表结构并校验。
     *
     * @return 破坏项列表；空列表表示契约完好
     */
    public List<String> checkNow() {
        return BindingTableContract.verify(readSnapshot());
    }

    /** 读取当前 schema 下的表结构快照 */
    public BindingTableContract.Snapshot readSnapshot() {
        Map<String, String> columnTypes = new LinkedHashMap<>();
        jdbc.query(COLUMNS_SQL, ps -> ps.setString(1, BindingTableContract.TABLE),
                new RowCallbackHandler() {
                    @Override
                    public void processRow(ResultSet rs) throws java.sql.SQLException {
                        columnTypes.put(rs.getString("column_name"), rs.getString("data_type"));
                    }
                });

        Map<String, List<String>> keyColumns = new LinkedHashMap<>();
        Map<String, Boolean> unique = new LinkedHashMap<>();
        Map<String, String> predicate = new LinkedHashMap<>();
        jdbc.query(INDEXES_SQL, ps -> ps.setString(1, BindingTableContract.TABLE),
                new RowCallbackHandler() {
                    @Override
                    public void processRow(ResultSet rs) throws java.sql.SQLException {
                        String name = rs.getString("index_name");
                        keyColumns.computeIfAbsent(name, k -> new ArrayList<>()).add(rs.getString("key_column"));
                        unique.put(name, rs.getBoolean("is_unique"));
                        predicate.put(name, rs.getString("predicate"));
                    }
                });

        List<BindingTableContract.IndexInfo> indexes = new ArrayList<>();
        keyColumns.forEach((name, columns) -> indexes.add(new BindingTableContract.IndexInfo(
                name, Boolean.TRUE.equals(unique.get(name)), columns, predicate.get(name))));
        return new BindingTableContract.Snapshot(columnTypes, indexes);
    }
}

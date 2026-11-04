import java.sql.*;

/**
 * 用 JDBC 直接数库，避免依赖 psql / docker。
 * 运行：java -cp %USERPROFILE%\.m2\repository\org\postgresql\postgresql\42.7.4\postgresql-42.7.4.jar perf\DbCount.java [toolCallId前缀]
 */
public class DbCount {
    public static void main(String[] args) throws Exception {
        String url = System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://127.0.0.1:5432/minicoze");
        String user = System.getenv().getOrDefault("DB_USER", "minicoze");
        String pwd = System.getenv().getOrDefault("DB_PASSWORD", "minicoze");
        String like = args.length > 0 ? args[0] : "perfw_%";

        try (Connection c = DriverManager.getConnection(url, user, pwd)) {
            System.out.println("== connected: " + c.getMetaData().getDatabaseProductVersion());
            one(c, "SELECT count(*) FROM workflow_run", "workflow_run 总数");
            one(c, "SELECT count(*) FROM workflow_run WHERE tool_call_id LIKE '" + like + "'",
                    "本批(tool_call_id LIKE " + like + ")");
            one(c, "SELECT count(*) FROM workflow_run WHERE tool_call_id LIKE '" + like
                    + "' AND status = 'success'", "本批 status=success");
            one(c, "SELECT count(*) FROM workflow_run WHERE tool_call_id LIKE '" + like
                    + "' AND status = 'failed'", "本批 status=failed");
            one(c, "SELECT count(*) FROM workflow_run WHERE tool_call_id LIKE '" + like
                    + "' AND status = 'running'", "本批 status=running(悬挂)");
            one(c, "SELECT count(*) FROM workflow_run_node n JOIN workflow_run r ON n.run_id = r.id"
                    + " WHERE r.tool_call_id LIKE '" + like + "'", "本批 workflow_run_node 行数");
            one(c, "SELECT count(*) FROM pg_stat_activity WHERE datname = 'minicoze'",
                    "当前 datname=minicoze 的会话数");
            one(c, "SELECT xact_commit FROM pg_stat_database WHERE datname = 'minicoze'",
                    "pg_stat_database.xact_commit");
            one(c, "SELECT count(*) FROM pg_stat_activity WHERE datname = 'minicoze' AND state = 'active'",
                    "active 会话数");
        }
    }

    private static void one(Connection c, String sql, String label) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            if (rs.next()) System.out.printf("%-42s %d%n", label, rs.getLong(1));
        }
    }
}

package io.github.git13166956007.aster.security;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

/** Migrates identity comparisons to exact, no-pad semantics before a store can be used. */
public final class MariaDbIdentitySchema {
    private static final String COLLATION = "utf8mb4_nopad_bin";
    // Identifiers are deliberately an allowlist, not SQL constructed from caller input.
    private static final Map<String, List<String>> COLUMNS = Map.ofEntries(
            Map.entry("aster_agent_profile", List.of("tenant_id")),
            Map.entry("aster_sub_agent_profile", List.of("tenant_id")),
            Map.entry("aster_sub_agent_session", List.of("tenant_id")),
            Map.entry("aster_conversation", List.of("tenant_id", "owner_user_id")),
            Map.entry("aster_event_journal", List.of("tenant_id")),
            Map.entry("aster_mcp_server", List.of("tenant_id")),
            Map.entry("aster_memory", List.of("tenant_id", "namespace", "subject_key")),
            Map.entry("aster_memory_outbox", List.of("tenant_id")),
            Map.entry("aster_model_profile", List.of("tenant_id")),
            Map.entry("aster_plan", List.of("tenant_id", "owner_user_id")),
            Map.entry("aster_chat_turn", List.of("tenant_id")),
            Map.entry("aster_run", List.of("tenant_id", "user_id")),
            Map.entry("aster_run_display_item", List.of("tenant_id")),
            Map.entry("aster_run_content_block", List.of("tenant_id")),
            Map.entry("aster_api_key", List.of("tenant_id", "user_id")),
            Map.entry("aster_user", List.of("tenant_id", "user_id")),
            Map.entry("aster_audit_event", List.of("tenant_id", "user_id")),
            Map.entry("aster_session_event", List.of("tenant_id")),
            Map.entry("aster_session_event_head", List.of("tenant_id")),
            Map.entry("aster_skill_state", List.of("tenant_id")),
            Map.entry("aster_todo_task", List.of("tenant_id")),
            Map.entry("aster_tool_definition", List.of("tenant_id")),
            Map.entry("aster_workspace_profile", List.of("tenant_id", "owner_user_id", "active_user_id")),
            Map.entry("aster_workspace_member", List.of("tenant_id", "user_id")),
            Map.entry("aster_workspace_selection", List.of("tenant_id", "user_id")));

    private MariaDbIdentitySchema() { }

    public static void ensure(String url, String username, String password, String... tables) {
        try (Connection connection = DriverManager.getConnection(url, username, password)) {
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("SELECT GET_LOCK('aster_identity_schema_v1', 60)")) {
                if (!rows.next() || rows.getInt(1) != 1) throw new SQLException("identity schema lock unavailable");
            }
            try {
                for (String table : tables) {
                    List<String> columns = COLUMNS.get(table);
                    if (columns == null) throw new SQLException("unknown identity schema table: " + table);
                    for (String column : columns) ensureColumn(connection, table, column);
                }
            } finally {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("SELECT RELEASE_LOCK('aster_identity_schema_v1')");
                }
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to initialize exact MariaDB identity schema", exception);
        }
    }

    private static void ensureColumn(Connection connection, String table, String column) throws SQLException {
        String type;
        String nullable;
        String defaultValue;
        String charset;
        String collation;
        String extra;
        String comment;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT, CHARACTER_SET_NAME, COLLATION_NAME, EXTRA, COLUMN_COMMENT "
                        + "FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=? AND COLUMN_NAME=?")) {
            statement.setString(1, table);
            statement.setString(2, column);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) throw new SQLException("missing identity column " + table + "." + column);
                type = rows.getString(1);
                nullable = rows.getString(2);
                defaultValue = rows.getString(3);
                charset = rows.getString(4);
                collation = rows.getString(5);
                extra = rows.getString(6);
                comment = rows.getString(7);
            }
        }
        // Do not silently discard custom metadata or transcode an existing identity column.
        if (!("varchar(128)".equalsIgnoreCase(type) || "varchar(255)".equalsIgnoreCase(type))
                || !"utf8mb4".equalsIgnoreCase(charset)
                || !("YES".equals(nullable) || "NO".equals(nullable))
                || !(defaultValue == null || "NULL".equalsIgnoreCase(defaultValue)
                     || "'default'".equals(defaultValue))
                || (extra != null && !extra.isBlank()) || (comment != null && !comment.isEmpty())) {
            throw new SQLException("custom identity column needs manual migration: " + table + "." + column);
        }
        if (COLLATION.equalsIgnoreCase(collation)) return;
        String defaultClause = "'default'".equals(defaultValue) ? " DEFAULT 'default'"
                : "YES".equals(nullable) ? " DEFAULT NULL" : "";
        String sql = "ALTER TABLE `" + table + "` MODIFY COLUMN `" + column + "` " + type
                + " CHARACTER SET utf8mb4 COLLATE " + COLLATION
                + ("YES".equals(nullable) ? " NULL" : " NOT NULL") + defaultClause;
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }
}

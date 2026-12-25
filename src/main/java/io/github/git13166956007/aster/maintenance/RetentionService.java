package io.github.git13166956007.aster.maintenance;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Explicit, tenant-scoped retention for append-only runtime tables.
 * Conversations and memories are only touched when their configured age and
 * safety conditions match; active runs are never deleted.
 */
public final class RetentionService {
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public RetentionService(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
    }

    public RetentionReport cleanup(String tenantId, Duration conversationRetention,
                                   Duration runRetention, Duration memoryRetention) throws SQLException {
        if (tenantId == null || tenantId.isBlank()) throw new IllegalArgumentException("tenantId must not be blank");
        positive(conversationRetention, "conversationRetention");
        positive(runRetention, "runRetention");
        positive(memoryRetention, "memoryRetention");
        Instant conversationCutoff = Instant.now().minus(conversationRetention);
        Instant runCutoff = Instant.now().minus(runRetention);
        Instant memoryCutoff = Instant.now().minus(memoryRetention);
        int deletedRows = 0;
        int deletedConversations = 0;
        int deletedRuns = 0;
        int deletedMemories = 0;
        try (Connection connection = DriverManager.getConnection(jdbcUrl, username, password)) {
            connection.setAutoCommit(false);
            try {
                deletedRows += deleteEventJournal(connection, tenantId, conversationCutoff);
                deletedConversations = deleteConversations(connection, tenantId, conversationCutoff);
                deletedRuns = deleteRuns(connection, tenantId, runCutoff);
                deletedRows += deletedConversations;
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM aster_memory WHERE tenant_id=? AND importance < 0.7 AND updated_at < ? "
                                + "AND namespace <> 'conversation' "
                                + "AND namespace <> CONCAT(?, '::conversation')")) {
                    statement.setString(1, tenantId);
                    statement.setTimestamp(2, java.sql.Timestamp.from(memoryCutoff));
                    statement.setString(3, tenantId);
                    deletedMemories = statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException exception) {
                connection.rollback();
                throw exception;
            }
        }
        return new RetentionReport(deletedRuns, deletedConversations, deletedMemories, deletedRows,
                conversationCutoff, runCutoff, memoryCutoff);
    }


    private static int deleteRuns(Connection connection, String tenant, Instant cutoff) throws SQLException {
        List<String> ids = new ArrayList<String>();
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT id FROM aster_run WHERE tenant_id=? AND LOWER(status) IN ('completed','failed','cancelled') "
                        + "AND COALESCE(completed_at, started_at) < ? FOR UPDATE")) {
            select.setString(1, tenant);
            select.setTimestamp(2, java.sql.Timestamp.from(cutoff));
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) ids.add(rows.getString(1));
            }
        }
        int deleted = 0;
        for (String id : ids) {
            for (String table : List.of("aster_run_content_block", "aster_run_display_item")) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM " + table + " WHERE tenant_id=? AND run_id=?")) {
                    statement.setString(1, tenant);
                    statement.setString(2, id);
                    statement.executeUpdate();
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM aster_run WHERE tenant_id=? AND id=?")) {
                statement.setString(1, tenant);
                statement.setString(2, id);
                deleted += statement.executeUpdate();
            }
        }
        return deleted;
    }

    private static int deleteEventJournal(Connection connection, String tenant, Instant cutoff)
            throws SQLException {
        // The current journal schema has no tenant column; retain its rows unless
        // the table explicitly exposes tenant_id. This avoids deleting another
        // tenant's audit stream when the cleanup job is multi-tenant.
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() "
                        + "AND TABLE_NAME='aster_event_journal' AND COLUMN_NAME='tenant_id'")) {
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                if (rows.getInt(1) == 0) return 0;
            }
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM aster_event_journal WHERE tenant_id=? AND occurred_at < ?")) {
            statement.setString(1, tenant);
            statement.setTimestamp(2, java.sql.Timestamp.from(cutoff));
            return statement.executeUpdate();
        }
    }

    private static int deleteConversations(Connection connection, String tenant, Instant cutoff)
            throws SQLException {
        List<String> ids = new ArrayList<String>();
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT c.id FROM aster_conversation c WHERE c.tenant_id=? AND c.retired=0 AND c.updated_at < ? FOR UPDATE")) {
            select.setString(1, tenant);
            select.setTimestamp(2, java.sql.Timestamp.from(cutoff));
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) ids.add(rows.getString(1));
            }
        }
        int deleted = 0;
        for (String id : ids) {
            try (PreparedStatement active = connection.prepareStatement(
                    "SELECT 1 FROM aster_run WHERE tenant_id=? AND conversation_id=? "
                            + "AND LOWER(status) IN ('queued','running','waiting_approval') LIMIT 1 FOR UPDATE")) {
                active.setString(1, tenant);
                active.setString(2, id);
                try (ResultSet rows = active.executeQuery()) { if (rows.next()) continue; }
            }
            for (String table : List.of("aster_session_event", "aster_session_event_head")) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM " + table + " WHERE tenant_id=? AND session_id=?")) {
                    statement.setString(1, tenant);
                    statement.setString(2, id);
                    statement.executeUpdate();
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM aster_retry_version WHERE tenant_id=? AND conversation_id=?")) {
                statement.setString(1, tenant);
                statement.setString(2, id);
                statement.executeUpdate();
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE aster_conversation SET title='', summary_text=NULL, summary_message_count=0, "
                            + "retired=1 WHERE tenant_id=? AND id=? AND retired=0")) {
                statement.setString(1, tenant);
                statement.setString(2, id);
                // Keep the ID tombstone so an old authorized request cannot target a new workspace.
                deleted += statement.executeUpdate();
            }
        }
        return deleted;
    }

    private static void positive(Duration value, String label) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(label + " must be positive");
        }
    }

    public record RetentionReport(int deletedRuns, int deletedConversations, int deletedMemories,
                                  int deletedRows, Instant conversationCutoff, Instant runCutoff,
                                  Instant memoryCutoff) {
    }
}

package io.github.git13166956007.aster.security;

import io.github.git13166956007.aster.persistence.MariaDbConnectionPool;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** MariaDB-backed shared session approval grants for multi-replica deployments. */
public final class MariaDbSessionApprovalStore implements SessionApprovalStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public MariaDbSessionApprovalStore(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        ensureSchema();
    }

    @Override
    public void grant(String tenantId, String conversationId, String toolName) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT IGNORE INTO aster_session_approval (tenant_id, conversation_id, tool_name) VALUES (?, ?, ?)")) {
            statement.setString(1, normalizeTenant(tenantId));
            statement.setString(2, conversationId);
            statement.setString(3, toolName);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to persist session approval", exception);
        }
    }

    @Override
    public boolean isGranted(String tenantId, String conversationId, String toolName) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT 1 FROM aster_session_approval WHERE tenant_id=? AND conversation_id=? AND tool_name=? LIMIT 1")) {
            statement.setString(1, normalizeTenant(tenantId));
            statement.setString(2, conversationId);
            statement.setString(3, toolName);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to check session approval", exception);
        }
    }

    @Override
    public void clearConversation(String tenantId, String conversationId) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "DELETE FROM aster_session_approval WHERE tenant_id=? AND conversation_id=?")) {
            statement.setString(1, normalizeTenant(tenantId));
            statement.setString(2, conversationId);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to clear session approvals", exception);
        }
    }

    private void ensureSchema() {
        String sql = "CREATE TABLE IF NOT EXISTS aster_session_approval ("
                + "tenant_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_nopad_bin NOT NULL, "
                + "conversation_id VARCHAR(64) NOT NULL, "
                + "tool_name VARCHAR(128) NOT NULL, "
                + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                + "PRIMARY KEY (tenant_id, conversation_id, tool_name)) "
                + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to initialize aster_session_approval table", exception);
        }
    }

    private Connection connection() throws SQLException {
        return MariaDbConnectionPool.getConnection(jdbcUrl, username, password);
    }

    private static String normalizeTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? "default" : tenantId;
    }
}

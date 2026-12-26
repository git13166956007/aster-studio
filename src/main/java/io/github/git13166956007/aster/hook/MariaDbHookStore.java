package io.github.git13166956007.aster.hook;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class MariaDbHookStore implements HookStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public MariaDbHookStore(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        ensureSchema();
    }

    @Override
    public void save(String tenantId, HookRule rule) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "INSERT INTO aster_hook_rule (id, tenant_id, name, event_type, tool_pattern, "
                             + "argument_pattern, action_type, target_url, message, enabled, created_at, updated_at) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                             + "ON DUPLICATE KEY UPDATE name=VALUES(name), event_type=VALUES(event_type), "
                             + "tool_pattern=VALUES(tool_pattern), argument_pattern=VALUES(argument_pattern), "
                             + "action_type=VALUES(action_type), target_url=VALUES(target_url), "
                             + "message=VALUES(message), enabled=VALUES(enabled), updated_at=VALUES(updated_at)")) {
            stmt.setString(1, rule.id());
            stmt.setString(2, tenantId);
            stmt.setString(3, rule.name());
            stmt.setString(4, rule.event().name());
            stmt.setString(5, rule.toolPattern());
            stmt.setString(6, rule.argumentPattern());
            stmt.setString(7, rule.action().name());
            stmt.setString(8, rule.targetUrl());
            stmt.setString(9, rule.message());
            stmt.setBoolean(10, rule.enabled());
            stmt.setTimestamp(11, Timestamp.from(rule.createdAt()));
            stmt.setTimestamp(12, Timestamp.from(rule.updatedAt()));
            stmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to save hook rule", e);
        }
    }

    @Override
    public Optional<HookRule> find(String tenantId, String id) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "SELECT id, name, event_type, tool_pattern, argument_pattern, action_type, "
                             + "target_url, message, enabled, created_at, updated_at "
                             + "FROM aster_hook_rule WHERE tenant_id=? AND id=?")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(read(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("failed to find hook rule", e);
        }
    }

    @Override
    public List<HookRule> list(String tenantId) {
        List<HookRule> result = new ArrayList<>();
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "SELECT id, name, event_type, tool_pattern, argument_pattern, action_type, "
                             + "target_url, message, enabled, created_at, updated_at "
                             + "FROM aster_hook_rule WHERE tenant_id=? ORDER BY created_at DESC")) {
            stmt.setString(1, tenantId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) result.add(read(rs));
            }
            return List.copyOf(result);
        } catch (SQLException e) {
            throw new IllegalStateException("failed to list hook rules", e);
        }
    }

    @Override
    public boolean delete(String tenantId, String id) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "DELETE FROM aster_hook_rule WHERE tenant_id=? AND id=?")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, id);
            return stmt.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new IllegalStateException("failed to delete hook rule", e);
        }
    }

    private static HookRule read(ResultSet rs) throws SQLException {
        Timestamp created = rs.getTimestamp("created_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        return new HookRule(
                rs.getString("id"),
                rs.getString("name"),
                HookEvent.valueOf(rs.getString("event_type")),
                rs.getString("tool_pattern"),
                rs.getString("argument_pattern"),
                HookAction.valueOf(rs.getString("action_type")),
                rs.getString("target_url"),
                rs.getString("message"),
                rs.getBoolean("enabled"),
                created == null ? Instant.now() : created.toInstant(),
                updated == null ? Instant.now() : updated.toInstant());
    }

    private void ensureSchema() {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "CREATE TABLE IF NOT EXISTS aster_hook_rule ("
                             + "id CHAR(36) NOT NULL PRIMARY KEY, "
                             + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                             + "name VARCHAR(255) NOT NULL, "
                             + "event_type VARCHAR(32) NOT NULL, "
                             + "tool_pattern VARCHAR(255) NOT NULL DEFAULT '*', "
                             + "argument_pattern VARCHAR(512) NULL, "
                             + "action_type VARCHAR(32) NOT NULL, "
                             + "target_url VARCHAR(1024) NULL, "
                             + "message TEXT NULL, "
                             + "enabled BOOLEAN NOT NULL DEFAULT TRUE, "
                             + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                             + "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), "
                             + "INDEX idx_aster_hook_tenant (tenant_id, event_type, enabled)) "
                             + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci")) {
            stmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to initialize aster_hook_rule schema", e);
        }
    }

    private Connection connection() throws SQLException {
        return io.github.git13166956007.aster.persistence.MariaDbConnectionPool.getConnection(jdbcUrl, username, password);
    }
}

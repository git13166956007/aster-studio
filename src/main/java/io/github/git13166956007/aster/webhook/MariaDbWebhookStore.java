package io.github.git13166956007.aster.webhook;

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

public final class MariaDbWebhookStore implements WebhookStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public MariaDbWebhookStore(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        ensureSchema();
    }

    @Override
    public void save(WebhookSubscription sub) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "INSERT INTO aster_webhook_subscription (id, tenant_id, url, secret, event_filter, "
                             + "channel, enabled, max_retries, created_at, updated_at) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                             + "ON DUPLICATE KEY UPDATE url=VALUES(url), secret=VALUES(secret), "
                             + "event_filter=VALUES(event_filter), channel=VALUES(channel), "
                             + "enabled=VALUES(enabled), max_retries=VALUES(max_retries), updated_at=VALUES(updated_at)")) {
            stmt.setString(1, sub.id());
            stmt.setString(2, sub.tenantId());
            stmt.setString(3, sub.url());
            stmt.setString(4, sub.secret());
            stmt.setString(5, sub.eventFilter());
            stmt.setString(6, sub.channel());
            stmt.setBoolean(7, sub.enabled());
            stmt.setInt(8, sub.maxRetries());
            stmt.setTimestamp(9, Timestamp.from(sub.createdAt()));
            stmt.setTimestamp(10, Timestamp.from(sub.updatedAt()));
            stmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to save webhook subscription", e);
        }
    }

    @Override
    public Optional<WebhookSubscription> find(String tenantId, String id) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "SELECT id, tenant_id, url, secret, event_filter, channel, enabled, max_retries, "
                             + "created_at, updated_at FROM aster_webhook_subscription WHERE tenant_id=? AND id=?")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(read(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("failed to find webhook subscription", e);
        }
    }

    @Override
    public List<WebhookSubscription> list(String tenantId) {
        List<WebhookSubscription> result = new ArrayList<>();
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "SELECT id, tenant_id, url, secret, event_filter, channel, enabled, max_retries, "
                             + "created_at, updated_at FROM aster_webhook_subscription "
                             + "WHERE tenant_id=? ORDER BY created_at DESC")) {
            stmt.setString(1, tenantId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) result.add(read(rs));
            }
            return List.copyOf(result);
        } catch (SQLException e) {
            throw new IllegalStateException("failed to list webhook subscriptions", e);
        }
    }

    @Override
    public boolean delete(String tenantId, String id) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "DELETE FROM aster_webhook_subscription WHERE tenant_id=? AND id=?")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, id);
            return stmt.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new IllegalStateException("failed to delete webhook subscription", e);
        }
    }

    private static WebhookSubscription read(ResultSet rs) throws SQLException {
        Timestamp created = rs.getTimestamp("created_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        return new WebhookSubscription(
                rs.getString("id"),
                rs.getString("tenant_id"),
                rs.getString("url"),
                rs.getString("secret"),
                rs.getString("event_filter"),
                rs.getString("channel"),
                rs.getBoolean("enabled"),
                rs.getInt("max_retries"),
                created == null ? Instant.now() : created.toInstant(),
                updated == null ? Instant.now() : updated.toInstant());
    }

    private void ensureSchema() {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "CREATE TABLE IF NOT EXISTS aster_webhook_subscription ("
                             + "id CHAR(36) NOT NULL PRIMARY KEY, "
                             + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                             + "url VARCHAR(1024) NOT NULL, "
                             + "secret VARCHAR(512) NULL, "
                             + "event_filter VARCHAR(255) NOT NULL DEFAULT '*', "
                             + "channel VARCHAR(32) NOT NULL DEFAULT 'generic', "
                             + "enabled BOOLEAN NOT NULL DEFAULT TRUE, "
                             + "max_retries INT NOT NULL DEFAULT 3, "
                             + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                             + "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), "
                             + "INDEX idx_aster_webhook_tenant (tenant_id, enabled)) "
                             + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci")) {
            stmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to initialize aster_webhook_subscription schema", e);
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }
}

package io.github.git13166956007.aster.quota;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;

public final class MariaDbTenantQuotaStore implements TenantQuotaStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public MariaDbTenantQuotaStore(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        ensureSchema();
    }

    @Override
    public TenantQuota find(String tenantId) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "SELECT tenant_id, daily_token_limit, daily_cost_limit_usd, tokens_used_today, "
                             + "cost_used_today_usd, usage_date, updated_at FROM aster_tenant_quota "
                             + "WHERE tenant_id=?")) {
            stmt.setString(1, tenantId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) return null;
                Timestamp updated = rs.getTimestamp("updated_at");
                return new TenantQuota(
                        rs.getString("tenant_id"),
                        rs.getLong("daily_token_limit"),
                        rs.getDouble("daily_cost_limit_usd"),
                        rs.getLong("tokens_used_today"),
                        rs.getDouble("cost_used_today_usd"),
                        rs.getString("usage_date"),
                        updated == null ? Instant.now() : updated.toInstant());
            }
        } catch (SQLException e) {
            throw new IllegalStateException("failed to load tenant quota", e);
        }
    }

    @Override
    public void save(TenantQuota quota) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "INSERT INTO aster_tenant_quota (tenant_id, daily_token_limit, daily_cost_limit_usd, "
                             + "tokens_used_today, cost_used_today_usd, usage_date, updated_at) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?) "
                             + "ON DUPLICATE KEY UPDATE "
                             + "daily_token_limit=VALUES(daily_token_limit), "
                             + "daily_cost_limit_usd=VALUES(daily_cost_limit_usd), "
                             + "tokens_used_today=VALUES(tokens_used_today), "
                             + "cost_used_today_usd=VALUES(cost_used_today_usd), "
                             + "usage_date=VALUES(usage_date), "
                             + "updated_at=VALUES(updated_at)")) {
            stmt.setString(1, quota.tenantId());
            stmt.setLong(2, quota.dailyTokenLimit());
            stmt.setDouble(3, quota.dailyCostLimitUsd());
            stmt.setLong(4, quota.tokensUsedToday());
            stmt.setDouble(5, quota.costUsedTodayUsd());
            stmt.setString(6, quota.usageDate());
            stmt.setTimestamp(7, Timestamp.from(quota.updatedAt() == null ? Instant.now() : quota.updatedAt()));
            stmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to save tenant quota", e);
        }
    }

    private void ensureSchema() {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "CREATE TABLE IF NOT EXISTS aster_tenant_quota ("
                             + "tenant_id VARCHAR(128) NOT NULL PRIMARY KEY, "
                             + "daily_token_limit BIGINT NOT NULL DEFAULT 0, "
                             + "daily_cost_limit_usd DOUBLE NOT NULL DEFAULT 0, "
                             + "tokens_used_today BIGINT NOT NULL DEFAULT 0, "
                             + "cost_used_today_usd DOUBLE NOT NULL DEFAULT 0, "
                             + "usage_date CHAR(10) NOT NULL, "
                             + "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) "
                             + "ON UPDATE CURRENT_TIMESTAMP(3)) "
                             + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci")) {
            stmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to initialize aster_tenant_quota schema", e);
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }
}

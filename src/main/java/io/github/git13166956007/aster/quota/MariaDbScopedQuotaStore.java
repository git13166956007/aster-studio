package io.github.git13166956007.aster.quota;

import io.github.git13166956007.aster.persistence.MariaDbConnectionPool;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** MariaDB-backed scoped quota store for TENANT / WORKSPACE / USER tiers. */
public final class MariaDbScopedQuotaStore implements ScopedQuotaStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public MariaDbScopedQuotaStore(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        ensureSchema();
    }

    @Override
    public ScopedQuota find(String tenantId, String scopeType, String scopeId) {
        String sql = "SELECT tenant_id, scope_type, scope_id, daily_token_limit, daily_cost_limit_usd, "
                + "tokens_used_today, cost_used_today_usd, usage_date, updated_at "
                + "FROM aster_scoped_quota WHERE tenant_id=? AND scope_type=? AND scope_id=?";
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tenantId);
            statement.setString(2, ScopedQuota.normalizeScopeType(scopeType));
            statement.setString(3, scopeId);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? mapRow(rows) : null;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to load scoped quota", exception);
        }
    }

    @Override
    public void save(ScopedQuota quota) {
        String sql = "INSERT INTO aster_scoped_quota "
                + "(tenant_id, scope_type, scope_id, daily_token_limit, daily_cost_limit_usd, "
                + "tokens_used_today, cost_used_today_usd, usage_date, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE daily_token_limit=VALUES(daily_token_limit), "
                + "daily_cost_limit_usd=VALUES(daily_cost_limit_usd), "
                + "tokens_used_today=VALUES(tokens_used_today), "
                + "cost_used_today_usd=VALUES(cost_used_today_usd), "
                + "usage_date=VALUES(usage_date), updated_at=VALUES(updated_at)";
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, quota.tenantId());
            statement.setString(2, quota.scopeType());
            statement.setString(3, quota.scopeId());
            statement.setLong(4, quota.dailyTokenLimit());
            statement.setDouble(5, quota.dailyCostLimitUsd());
            statement.setLong(6, quota.tokensUsedToday());
            statement.setDouble(7, quota.costUsedTodayUsd());
            statement.setString(8, quota.usageDate());
            statement.setTimestamp(9, Timestamp.from(quota.updatedAt() == null ? Instant.now() : quota.updatedAt()));
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to save scoped quota", exception);
        }
    }

    @Override
    public List<ScopedQuota> listByScope(String tenantId, String scopeType) {
        String sql = "SELECT tenant_id, scope_type, scope_id, daily_token_limit, daily_cost_limit_usd, "
                + "tokens_used_today, cost_used_today_usd, usage_date, updated_at "
                + "FROM aster_scoped_quota WHERE tenant_id=? AND scope_type=? ORDER BY scope_id ASC";
        List<ScopedQuota> result = new ArrayList<>();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tenantId);
            statement.setString(2, ScopedQuota.normalizeScopeType(scopeType));
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) result.add(mapRow(rows));
            }
            return List.copyOf(result);
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to list scoped quotas", exception);
        }
    }

    private static ScopedQuota mapRow(ResultSet rows) throws SQLException {
        Timestamp updated = rows.getTimestamp("updated_at");
        return new ScopedQuota(
                rows.getString("tenant_id"),
                rows.getString("scope_type"),
                rows.getString("scope_id"),
                rows.getLong("daily_token_limit"),
                rows.getDouble("daily_cost_limit_usd"),
                rows.getLong("tokens_used_today"),
                rows.getDouble("cost_used_today_usd"),
                rows.getString("usage_date"),
                updated == null ? Instant.now() : updated.toInstant());
    }

    private void ensureSchema() {
        String sql = "CREATE TABLE IF NOT EXISTS aster_scoped_quota ("
                + "tenant_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_nopad_bin NOT NULL, "
                + "scope_type VARCHAR(16) NOT NULL, "
                + "scope_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_nopad_bin NOT NULL, "
                + "daily_token_limit BIGINT NOT NULL DEFAULT 0, "
                + "daily_cost_limit_usd DOUBLE NOT NULL DEFAULT 0, "
                + "tokens_used_today BIGINT NOT NULL DEFAULT 0, "
                + "cost_used_today_usd DOUBLE NOT NULL DEFAULT 0, "
                + "usage_date VARCHAR(16) NOT NULL, "
                + "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), "
                + "PRIMARY KEY (tenant_id, scope_type, scope_id)) "
                + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to initialize aster_scoped_quota table", exception);
        }
    }

    private Connection connection() throws SQLException {
        return MariaDbConnectionPool.getConnection(jdbcUrl, username, password);
    }
}

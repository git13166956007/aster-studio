package io.github.git13166956007.aster.schedule;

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

public final class MariaDbScheduledJobStore implements ScheduledJobStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public MariaDbScheduledJobStore(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        ensureSchema();
    }

    @Override
    public void save(ScheduledJob job) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "INSERT INTO aster_scheduled_job (id, tenant_id, name, prompt, cron_expression, "
                             + "agent_id, model_id, mode, enabled, last_run_at, last_run_id, last_status, "
                             + "created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                             + "ON DUPLICATE KEY UPDATE name=VALUES(name), prompt=VALUES(prompt), "
                             + "cron_expression=VALUES(cron_expression), agent_id=VALUES(agent_id), "
                             + "model_id=VALUES(model_id), mode=VALUES(mode), enabled=VALUES(enabled), "
                             + "last_run_at=VALUES(last_run_at), last_run_id=VALUES(last_run_id), "
                             + "last_status=VALUES(last_status), updated_at=VALUES(updated_at)")) {
            stmt.setString(1, job.id());
            stmt.setString(2, job.tenantId());
            stmt.setString(3, job.name());
            stmt.setString(4, job.prompt());
            stmt.setString(5, job.cronExpression());
            stmt.setString(6, job.agentId());
            stmt.setString(7, job.modelId());
            stmt.setString(8, job.mode());
            stmt.setBoolean(9, job.enabled());
            stmt.setTimestamp(10, job.lastRunAt() == null ? null : Timestamp.from(job.lastRunAt()));
            stmt.setString(11, job.lastRunId());
            stmt.setString(12, job.lastStatus());
            stmt.setTimestamp(13, Timestamp.from(job.createdAt()));
            stmt.setTimestamp(14, Timestamp.from(job.updatedAt()));
            stmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to save scheduled job", e);
        }
    }

    @Override
    public Optional<ScheduledJob> find(String tenantId, String id) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "SELECT * FROM aster_scheduled_job WHERE tenant_id=? AND id=?")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(read(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("failed to find scheduled job", e);
        }
    }

    @Override
    public List<ScheduledJob> list(String tenantId) {
        List<ScheduledJob> result = new ArrayList<>();
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "SELECT * FROM aster_scheduled_job WHERE tenant_id=? ORDER BY created_at DESC")) {
            stmt.setString(1, tenantId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) result.add(read(rs));
            }
            return List.copyOf(result);
        } catch (SQLException e) {
            throw new IllegalStateException("failed to list scheduled jobs", e);
        }
    }

    @Override
    public List<ScheduledJob> listAll() {
        List<ScheduledJob> result = new ArrayList<>();
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement("SELECT * FROM aster_scheduled_job")) {
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) result.add(read(rs));
            }
            return List.copyOf(result);
        } catch (SQLException e) {
            throw new IllegalStateException("failed to list all scheduled jobs", e);
        }
    }

    @Override
    public boolean delete(String tenantId, String id) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "DELETE FROM aster_scheduled_job WHERE tenant_id=? AND id=?")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, id);
            return stmt.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new IllegalStateException("failed to delete scheduled job", e);
        }
    }

    private static ScheduledJob read(ResultSet rs) throws SQLException {
        Timestamp lastRun = rs.getTimestamp("last_run_at");
        Timestamp created = rs.getTimestamp("created_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        return new ScheduledJob(
                rs.getString("id"),
                rs.getString("tenant_id"),
                rs.getString("name"),
                rs.getString("prompt"),
                rs.getString("cron_expression"),
                rs.getString("agent_id"),
                rs.getString("model_id"),
                rs.getString("mode"),
                rs.getBoolean("enabled"),
                lastRun == null ? null : lastRun.toInstant(),
                rs.getString("last_run_id"),
                rs.getString("last_status"),
                created == null ? Instant.now() : created.toInstant(),
                updated == null ? Instant.now() : updated.toInstant());
    }

    private void ensureSchema() {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "CREATE TABLE IF NOT EXISTS aster_scheduled_job ("
                             + "id CHAR(36) NOT NULL PRIMARY KEY, "
                             + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                             + "name VARCHAR(255) NOT NULL, "
                             + "prompt LONGTEXT NOT NULL, "
                             + "cron_expression VARCHAR(128) NOT NULL, "
                             + "agent_id VARCHAR(128) NULL, "
                             + "model_id VARCHAR(128) NULL, "
                             + "mode VARCHAR(32) NOT NULL DEFAULT 'chat', "
                             + "enabled BOOLEAN NOT NULL DEFAULT TRUE, "
                             + "last_run_at TIMESTAMP(3) NULL, "
                             + "last_run_id CHAR(36) NULL, "
                             + "last_status VARCHAR(32) NULL, "
                             + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                             + "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), "
                             + "INDEX idx_aster_schedule_tenant (tenant_id, enabled)) "
                             + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci")) {
            stmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to initialize aster_scheduled_job schema", e);
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }
}

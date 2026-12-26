package io.github.git13166956007.aster.checkpoint;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public final class MariaDbCheckpointStore implements CheckpointStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public MariaDbCheckpointStore(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        ensureSchema();
    }

    @Override
    public void save(String tenantId, FileChangeRecord record) {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "INSERT INTO aster_run_checkpoint (tenant_id, run_id, workspace_id, relative_path, "
                             + "existed_before, before_content, after_content, recorded_at) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, record.runId());
            stmt.setString(3, record.workspaceId());
            stmt.setString(4, record.relativePath());
            stmt.setBoolean(5, record.existedBefore());
            stmt.setString(6, record.beforeContent());
            stmt.setString(7, record.afterContent());
            stmt.setTimestamp(8, Timestamp.from(record.recordedAt()));
            stmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to save run checkpoint", e);
        }
    }

    @Override
    public List<FileChangeRecord> listByRun(String tenantId, String runId) {
        List<FileChangeRecord> result = new ArrayList<>();
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "SELECT run_id, workspace_id, relative_path, existed_before, before_content, "
                             + "after_content, recorded_at FROM aster_run_checkpoint "
                             + "WHERE tenant_id=? AND run_id=? ORDER BY id ASC")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, runId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Timestamp recorded = rs.getTimestamp("recorded_at");
                    result.add(new FileChangeRecord(
                            rs.getString("run_id"),
                            rs.getString("workspace_id"),
                            rs.getString("relative_path"),
                            rs.getBoolean("existed_before"),
                            rs.getString("before_content"),
                            rs.getString("after_content"),
                            recorded == null ? Instant.now() : recorded.toInstant()));
                }
            }
            return List.copyOf(result);
        } catch (SQLException e) {
            throw new IllegalStateException("failed to list run checkpoints", e);
        }
    }

    private void ensureSchema() {
        try (Connection conn = connection();
             PreparedStatement stmt = conn.prepareStatement(
                     "CREATE TABLE IF NOT EXISTS aster_run_checkpoint ("
                             + "id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY, "
                             + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                             + "run_id VARCHAR(64) NOT NULL, "
                             + "workspace_id VARCHAR(255) NULL, "
                             + "relative_path VARCHAR(1024) NOT NULL, "
                             + "existed_before BOOLEAN NOT NULL, "
                             + "before_content LONGTEXT NULL, "
                             + "after_content LONGTEXT NULL, "
                             + "recorded_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                             + "INDEX idx_aster_checkpoint_run (tenant_id, run_id, id)) "
                             + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci")) {
            stmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to initialize aster_run_checkpoint schema", e);
        }
    }

    private Connection connection() throws SQLException {
        return io.github.git13166956007.aster.persistence.MariaDbConnectionPool.getConnection(jdbcUrl, username, password);
    }
}

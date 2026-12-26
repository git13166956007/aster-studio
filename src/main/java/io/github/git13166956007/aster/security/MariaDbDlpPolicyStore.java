package io.github.git13166956007.aster.security;

import io.github.git13166956007.aster.persistence.MariaDbConnectionPool;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class MariaDbDlpPolicyStore implements DlpPolicyStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final ObjectMapper objectMapper;

    public MariaDbDlpPolicyStore(String jdbcUrl, String username, String password, ObjectMapper objectMapper) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        ensureSchema();
    }

    @Override
    public DlpPolicy find(String tenantId) {
        String key = tenantId == null || tenantId.isBlank() ? "default" : tenantId;
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT tenant_id, mode, detect_secrets, detect_pii, custom_patterns_json, updated_at "
                             + "FROM aster_dlp_policy WHERE tenant_id=?")) {
            statement.setString(1, key);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) return null;
                List<String> patterns = new ArrayList<>();
                String json = rows.getString("custom_patterns_json");
                if (json != null && !json.isBlank()) {
                    JsonNode array = objectMapper.readTree(json);
                    if (array.isArray()) {
                        for (JsonNode node : array) {
                            if (node.isString() && !node.asString().isBlank()) patterns.add(node.asString());
                        }
                    }
                }
                Timestamp updated = rows.getTimestamp("updated_at");
                return new DlpPolicy(
                        rows.getString("tenant_id"),
                        rows.getString("mode"),
                        rows.getBoolean("detect_secrets"),
                        rows.getBoolean("detect_pii"),
                        patterns,
                        updated == null ? Instant.now() : updated.toInstant());
            }
        } catch (Exception exception) {
            throw new IllegalStateException("failed to load DLP policy", exception);
        }
    }

    @Override
    public void save(DlpPolicy policy) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO aster_dlp_policy (tenant_id, mode, detect_secrets, detect_pii, custom_patterns_json, updated_at) "
                             + "VALUES (?, ?, ?, ?, ?, ?) "
                             + "ON DUPLICATE KEY UPDATE mode=VALUES(mode), detect_secrets=VALUES(detect_secrets), "
                             + "detect_pii=VALUES(detect_pii), custom_patterns_json=VALUES(custom_patterns_json), "
                             + "updated_at=VALUES(updated_at)")) {
            statement.setString(1, policy.tenantId());
            statement.setString(2, policy.mode());
            statement.setBoolean(3, policy.detectSecrets());
            statement.setBoolean(4, policy.detectPii());
            statement.setString(5, objectMapper.writeValueAsString(policy.customPatterns()));
            statement.setTimestamp(6, Timestamp.from(policy.updatedAt() == null ? Instant.now() : policy.updatedAt()));
            statement.executeUpdate();
        } catch (Exception exception) {
            throw new IllegalStateException("failed to save DLP policy", exception);
        }
    }

    private void ensureSchema() {
        String sql = "CREATE TABLE IF NOT EXISTS aster_dlp_policy ("
                + "tenant_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_nopad_bin NOT NULL PRIMARY KEY, "
                + "mode VARCHAR(16) NOT NULL DEFAULT 'OFF', "
                + "detect_secrets BOOLEAN NOT NULL DEFAULT TRUE, "
                + "detect_pii BOOLEAN NOT NULL DEFAULT TRUE, "
                + "custom_patterns_json TEXT NOT NULL, "
                + "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)) "
                + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to initialize aster_dlp_policy table", exception);
        }
    }

    private Connection connection() throws SQLException {
        return MariaDbConnectionPool.getConnection(jdbcUrl, username, password);
    }
}

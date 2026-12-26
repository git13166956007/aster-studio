package io.github.git13166956007.aster.memory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import io.github.git13166956007.aster.security.TenantContext;

public class MariaDbMemoryStore implements MemoryStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public MariaDbMemoryStore(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        ensureSchema();
        io.github.git13166956007.aster.security.MariaDbIdentitySchema.ensure(jdbcUrl, username, password,
                "aster_memory", "aster_memory_outbox");
    }

    private static String tenantId() {
        return TenantContext.get();
    }

    @Override
    public MemoryRecordData find(long id) throws SQLException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(
                "SELECT id, namespace, subject_key, memory_type, content, metadata_json, importance, created_at, updated_at "
                        + "FROM aster_memory WHERE id=? AND tenant_id=?")) {
            statement.setLong(1, id);
            statement.setString(2, tenantId());
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? read(rows) : null;
            }
        }
    }

    @Override
    public List<MemoryRecordData> list(String namespace, String subjectKey, int limit) throws SQLException {
        return query(namespace, subjectKey, null, limit);
    }

    @Override
    public List<MemoryRecordData> search(String namespace, String subjectKey, String query, int limit) throws SQLException {
        return query(namespace, subjectKey, query, limit);
    }

    @Override
    public MemoryRecordData save(MemoryRecordData memory) throws SQLException {
        String tenant = tenantId();
        if (memory.id() > 0) {
            try (Connection connection = connection();
                 PreparedStatement statement = connection.prepareStatement(
                         "UPDATE aster_memory SET namespace=?, subject_key=?, memory_type=?, content=?, metadata_json=?, importance=? WHERE id=? AND tenant_id=?")) {
                bind(statement, memory);
                statement.setLong(7, memory.id());
                statement.setString(8, tenant);
                statement.executeUpdate();
                return readById(memory.id());
            }
        }
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO aster_memory (namespace, subject_key, memory_type, content, metadata_json, importance, tenant_id) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?)", java.sql.Statement.RETURN_GENERATED_KEYS)) {
            bind(statement, memory);
            statement.setString(7, tenant);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                keys.next();
                return readById(keys.getLong(1));
            }
        }
    }

    @Override
    public void delete(long id) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("DELETE FROM aster_memory WHERE id=? AND tenant_id=?")) {
            statement.setLong(1, id);
            statement.setString(2, tenantId());
            statement.executeUpdate();
        }
    }

    @Override
    public MemoryRecordData saveWithPending(MemoryRecordData memory, String workspaceId, String content,
                                             String expectedContent) throws SQLException {
        if (!workspaceId.equals(memory.subjectKey())) throw new IllegalArgumentException("workspace mismatch");
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                long id = memory.id();
                if (id > 0) {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "UPDATE aster_memory SET namespace=?, subject_key=?, memory_type=?, content=?, metadata_json=?, importance=? WHERE id=? AND tenant_id=?")) {
                        bind(statement, memory);
                        statement.setLong(7, id);
                        statement.setString(8, tenantId());
                        if (statement.executeUpdate() != 1) throw new SQLException("memory not found: " + id);
                    }
                } else {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "INSERT INTO aster_memory (namespace, subject_key, memory_type, content, metadata_json, importance, tenant_id) VALUES (?, ?, ?, ?, ?, ?, ?)",
                            java.sql.Statement.RETURN_GENERATED_KEYS)) {
                        bind(statement, memory);
                        statement.setString(7, tenantId());
                        statement.executeUpdate();
                        try (ResultSet keys = statement.getGeneratedKeys()) {
                            if (!keys.next()) throw new SQLException("missing generated memory id");
                            id = keys.getLong(1);
                        }
                    }
                }
                MemoryRecordData saved = readById(connection, id);
                insertPending(connection, workspaceId, saved, "write", content, expectedContent);
                connection.commit();
                return saved;
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public void deleteWithPending(MemoryRecordData memory, String workspaceId, String expectedContent)
            throws SQLException {
        if (!workspaceId.equals(memory.subjectKey())) throw new IllegalArgumentException("workspace mismatch");
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM aster_memory WHERE id=? AND tenant_id=? AND subject_key=?")) {
                    statement.setLong(1, memory.id());
                    statement.setString(2, tenantId());
                    statement.setString(3, workspaceId);
                    if (statement.executeUpdate() != 1) throw new SQLException("memory not found in workspace");
                }
                insertPending(connection, workspaceId, memory, "delete", "", expectedContent);
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public List<PendingMemoryMutation> pending(String workspaceId) throws SQLException {
        List<PendingMemoryMutation> result = new ArrayList<>();
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(
                "SELECT operation_id, tenant_id, workspace_id, memory_id, action, content, expected_content, importance, memory_created_at "
                        + "FROM aster_memory_outbox WHERE tenant_id=? AND workspace_id=? ORDER BY created_at, operation_id")) {
            statement.setString(1, tenantId());
            statement.setString(2, workspaceId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) result.add(new PendingMemoryMutation(rows.getString("operation_id"),
                        rows.getString("tenant_id"), rows.getString("workspace_id"), rows.getLong("memory_id"),
                        rows.getString("action"), rows.getString("content"), rows.getString("expected_content"),
                        rows.getDouble("importance"), instant(rows.getTimestamp("memory_created_at"))));
            }
        }
        return result;
    }

    @Override
    public List<PendingWorkspace> pendingWorkspaces() throws SQLException {
        List<PendingWorkspace> result = new ArrayList<>();
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(
                "SELECT DISTINCT tenant_id, workspace_id FROM aster_memory_outbox");
             ResultSet rows = statement.executeQuery()) {
            while (rows.next()) result.add(new PendingWorkspace(rows.getString(1), rows.getString(2)));
        }
        return result;
    }

    @Override
    public void withWorkspaceLock(String workspaceId, LockedAction action) throws Exception {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(
                (tenantId() + "\u0000" + workspaceId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String lockName = "aster_mem:" + java.util.HexFormat.of().formatHex(digest, 0, 24);
        try (Connection connection = connection()) {
            try (PreparedStatement acquire = connection.prepareStatement("SELECT GET_LOCK(?, 10)")) {
                acquire.setString(1, lockName);
                try (ResultSet rows = acquire.executeQuery()) {
                    if (!rows.next() || rows.getInt(1) != 1) {
                        throw new SQLException("timed out acquiring workspace memory recovery lock");
                    }
                }
            }
            try {
                action.run();
            } finally {
                try (PreparedStatement release = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                    release.setString(1, lockName);
                    release.execute();
                }
            }
        }
    }

    @Override
    public void acknowledge(String operationId) throws SQLException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM aster_memory_outbox WHERE operation_id=? AND tenant_id=?")) {
            statement.setString(1, operationId);
            statement.setString(2, tenantId());
            statement.executeUpdate();
        }
    }

    private void insertPending(Connection connection, String workspaceId, MemoryRecordData memory,
                               String action, String content, String expectedContent) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO aster_memory_outbox (operation_id, tenant_id, workspace_id, memory_id, action, content, expected_content, importance, memory_created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            statement.setString(1, java.util.UUID.randomUUID().toString());
            statement.setString(2, tenantId());
            statement.setString(3, workspaceId);
            statement.setLong(4, memory.id());
            statement.setString(5, action);
            statement.setString(6, content == null ? "" : content);
            statement.setString(7, expectedContent == null ? "" : expectedContent);
            statement.setDouble(8, memory.importance());
            statement.setTimestamp(9, Timestamp.from(memory.createdAt() == null ? Instant.now() : memory.createdAt()));
            statement.executeUpdate();
        }
    }

    private MemoryRecordData readById(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT id, namespace, subject_key, memory_type, content, metadata_json, importance, created_at, updated_at FROM aster_memory WHERE id=? AND tenant_id=?")) {
            statement.setLong(1, id);
            statement.setString(2, tenantId());
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) throw new SQLException("memory was not saved: " + id);
                return read(rows);
            }
        }
    }

    private List<MemoryRecordData> query(String namespace, String subjectKey, String query, int limit) throws SQLException {
        String tenant = tenantId();
        String sql = query == null || query.isBlank()
                ? "SELECT id, namespace, subject_key, memory_type, content, metadata_json, importance, created_at, updated_at "
                + "FROM aster_memory WHERE namespace=? AND subject_key=? AND tenant_id=? ORDER BY updated_at DESC LIMIT ?"
                : "SELECT id, namespace, subject_key, memory_type, content, metadata_json, importance, created_at, updated_at "
                + "FROM aster_memory WHERE namespace=? AND subject_key=? AND tenant_id=? AND content LIKE ? ORDER BY importance DESC, updated_at DESC LIMIT ?";
        List<MemoryRecordData> result = new ArrayList<MemoryRecordData>();
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, namespace);
            statement.setString(2, subjectKey);
            statement.setString(3, tenant);
            if (query == null || query.isBlank()) statement.setInt(4, Math.max(1, Math.min(limit, 100)));
            else {
                statement.setString(4, "%" + query.trim() + "%");
                statement.setInt(5, Math.max(1, Math.min(limit, 100)));
            }
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) result.add(read(rows));
            }
        }
        return result;
    }

    private MemoryRecordData readById(long id) throws SQLException {
        MemoryRecordData saved = find(id);
        if (saved == null) throw new SQLException("memory was not saved: " + id);
        return saved;
    }

    private static void bind(PreparedStatement statement, MemoryRecordData memory) throws SQLException {
        statement.setString(1, memory.namespace());
        statement.setString(2, memory.subjectKey());
        statement.setString(3, memory.memoryType());
        statement.setString(4, memory.content());
        statement.setString(5, memory.metadataJson());
        statement.setDouble(6, memory.importance());
    }

    private static MemoryRecordData read(ResultSet rows) throws SQLException {
        return new MemoryRecordData(rows.getLong("id"), rows.getString("namespace"), rows.getString("subject_key"),
                rows.getString("memory_type"), rows.getString("content"), rows.getString("metadata_json"),
                rows.getDouble("importance"), instant(rows.getTimestamp("created_at")), instant(rows.getTimestamp("updated_at")));
    }

    private void ensureSchema() {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(
                "CREATE TABLE IF NOT EXISTS aster_memory (id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY, "
                        + "namespace VARCHAR(128) NOT NULL, subject_key VARCHAR(255) NOT NULL, memory_type VARCHAR(32) NOT NULL, "
                        + "content LONGTEXT NOT NULL, metadata_json TEXT NULL, importance DECIMAL(5,4) NOT NULL DEFAULT 0.5000, "
                        + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                        + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), "
                        + "INDEX idx_aster_memory_subject (namespace, subject_key, updated_at), "
                        + "INDEX idx_aster_memory_tenant (tenant_id, namespace, subject_key)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4")) {
            statement.executeUpdate();
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_memory ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(128) NOT NULL DEFAULT 'default'")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_memory ADD INDEX IF NOT EXISTS idx_aster_memory_tenant (tenant_id, namespace, subject_key)")) {
                alter.executeUpdate();
            }
            try (PreparedStatement createOutbox = connection.prepareStatement(
                    "CREATE TABLE IF NOT EXISTS aster_memory_outbox ("
                            + "operation_id CHAR(36) NOT NULL PRIMARY KEY, tenant_id VARCHAR(128) NOT NULL, "
                            + "workspace_id VARCHAR(255) NOT NULL, memory_id BIGINT UNSIGNED NOT NULL, "
                            + "action VARCHAR(16) NOT NULL, content LONGTEXT NOT NULL, expected_content LONGTEXT NOT NULL, "
                            + "importance DECIMAL(5,4) NOT NULL, memory_created_at TIMESTAMP(3) NOT NULL, "
                            + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                            + "UNIQUE KEY uq_aster_memory_outbox_memory (tenant_id, memory_id), "
                            + "INDEX idx_aster_memory_outbox_workspace (tenant_id, workspace_id)) "
                            + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4")) {
                createOutbox.executeUpdate();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to initialize memory schema", exception);
        }
    }

    protected Connection connection() throws SQLException {
        return io.github.git13166956007.aster.persistence.MariaDbConnectionPool.getConnection(jdbcUrl, username, password);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? Instant.now() : timestamp.toInstant();
    }
}

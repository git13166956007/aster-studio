package io.github.git13166956007.aster.workspace;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import io.github.git13166956007.aster.security.TenantContext;

public final class MariaDbWorkspaceStore implements WorkspaceStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public MariaDbWorkspaceStore(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        ensureSchema();
        io.github.git13166956007.aster.security.MariaDbIdentitySchema.ensure(jdbcUrl, username, password,
                "aster_workspace_profile", "aster_workspace_member", "aster_workspace_selection");
    }

    @Override
    public List<WorkspaceProfileData> list() throws SQLException {
        List<WorkspaceProfileData> result = new ArrayList<WorkspaceProfileData>();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT id, name, directory, enabled, active, write_enabled, max_read_bytes, max_write_bytes, "
                             + "max_process_timeout_seconds, max_process_output_bytes, allowed_commands, tenant_id, "
                             + "owner_user_id, kind, active_user_id, network_name "
                             + "FROM aster_workspace_profile WHERE tenant_id=? ORDER BY created_at, id")) {
            statement.setString(1, TenantContext.get());
            try (ResultSet rows = statement.executeQuery()) {
            while (rows.next()) result.add(new WorkspaceProfileData(rows.getString("id"), rows.getString("name"),
                    rows.getString("directory"), rows.getBoolean("enabled"), rows.getBoolean("active"),
                    rows.getBoolean("write_enabled"), rows.getLong("max_read_bytes"), rows.getLong("max_write_bytes"),
                    rows.getInt("max_process_timeout_seconds"), rows.getLong("max_process_output_bytes"),
                    parseCommands(rows.getString("allowed_commands")), rows.getString("tenant_id"),
                    rows.getString("owner_user_id"), rows.getString("kind"), rows.getString("active_user_id"),
                    rows.getString("network_name")));
            }
        }
        return result;
    }

    @Override
    public void create(WorkspaceProfileData profile) throws SQLException {
        write(profile, true);
    }

    @Override
    public void update(WorkspaceProfileData profile) throws SQLException {
        write(profile, false);
    }

    private void write(WorkspaceProfileData profile, boolean create) throws SQLException {
        if (!TenantContext.get().equals(profile.tenantId())) throw new SQLException("workspace tenant mismatch");
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                boolean exists;
                try (PreparedStatement ownership = connection.prepareStatement(
                        "SELECT tenant_id FROM aster_workspace_profile WHERE id=? FOR UPDATE")) {
                    ownership.setString(1, profile.id());
                    try (ResultSet rows = ownership.executeQuery()) {
                        exists = rows.next();
                        if (exists && !profile.tenantId().equals(rows.getString(1)))
                            throw new SQLException("workspace id is unavailable");
                    }
                }
                if (create == exists) throw new SQLException(create
                        ? "workspace id is unavailable" : "workspace does not exist");
                String sql = create
                        ? "INSERT INTO aster_workspace_profile (name,directory,enabled,active,write_enabled,"
                          + "max_read_bytes,max_write_bytes,max_process_timeout_seconds,max_process_output_bytes,"
                          + "allowed_commands,owner_user_id,kind,active_user_id,network_name,id,tenant_id) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"
                        : "UPDATE aster_workspace_profile SET name=?,directory=?,enabled=?,active=?,write_enabled=?,"
                          + "max_read_bytes=?,max_write_bytes=?,max_process_timeout_seconds=?,max_process_output_bytes=?,"
                          + "allowed_commands=?,owner_user_id=?,kind=?,active_user_id=?,network_name=? WHERE id=? AND tenant_id=?";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, profile.name());
                    statement.setString(2, profile.directory());
                    statement.setBoolean(3, profile.enabled());
                    statement.setBoolean(4, profile.active());
                    statement.setBoolean(5, profile.writeEnabled());
                    statement.setLong(6, profile.maxReadBytes());
                    statement.setLong(7, profile.maxWriteBytes());
                    statement.setInt(8, profile.maxProcessTimeoutSeconds());
                    statement.setLong(9, profile.maxProcessOutputBytes());
                    statement.setString(10, String.join(",", profile.allowedCommands()));
                    statement.setString(11, profile.ownerUserId());
                    statement.setString(12, profile.kind());
                    statement.setString(13, profile.activeUserId());
                    statement.setString(14, profile.networkName());
                    statement.setString(15, profile.id());
                    statement.setString(16, profile.tenantId());
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public void delete(String id) throws SQLException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement lock = connection.prepareStatement(
                        "SELECT id FROM aster_workspace_profile WHERE id=? AND tenant_id=? FOR UPDATE")) {
                    lock.setString(1, id);
                    lock.setString(2, TenantContext.get());
                    try (ResultSet rows = lock.executeQuery()) {
                        if (!rows.next()) { connection.commit(); return; }
                    }
                }
                for (String table : List.of("aster_workspace_member", "aster_workspace_selection")) {
                    try (PreparedStatement remove = connection.prepareStatement(
                            "DELETE FROM " + table + " WHERE workspace_id=? AND tenant_id=?")) {
                        remove.setString(1, id);
                        remove.setString(2, TenantContext.get());
                        remove.executeUpdate();
                    }
                }
                try (PreparedStatement remove = connection.prepareStatement(
                        "DELETE FROM aster_workspace_profile WHERE id=? AND tenant_id=?")) {
                    remove.setString(1, id);
                    remove.setString(2, TenantContext.get());
                    remove.executeUpdate();
                }
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public List<WorkspaceMember> members(String workspaceId) throws SQLException {
        List<WorkspaceMember> result = new ArrayList<WorkspaceMember>();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT workspace_id, user_id, role FROM aster_workspace_member "
                             + "WHERE workspace_id=? AND tenant_id=? ORDER BY user_id")) {
            statement.setString(1, workspaceId);
            statement.setString(2, TenantContext.get());
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) result.add(new WorkspaceMember(rows.getString("workspace_id"),
                        rows.getString("user_id"), rows.getString("role")));
            }
        }
        return result;
    }

    @Override
    public void saveMember(WorkspaceMember member) throws SQLException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement lock = connection.prepareStatement(
                        "SELECT id FROM aster_workspace_profile WHERE id=? AND tenant_id=? FOR UPDATE")) {
                    lock.setString(1, member.workspaceId());
                    lock.setString(2, TenantContext.get());
                    try (ResultSet rows = lock.executeQuery()) {
                        if (!rows.next()) throw new SQLException("workspace does not exist");
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO aster_workspace_member (workspace_id, tenant_id, user_id, role) VALUES (?, ?, ?, ?) "
                                + "ON DUPLICATE KEY UPDATE role=VALUES(role)")) {
                    statement.setString(1, member.workspaceId());
                    statement.setString(2, TenantContext.get());
                    statement.setString(3, member.userId());
                    statement.setString(4, member.role());
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public void deleteMember(String workspaceId, String userId) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "DELETE FROM aster_workspace_member WHERE workspace_id=? AND tenant_id=? AND user_id=?")) {
            statement.setString(1, workspaceId);
            statement.setString(2, TenantContext.get());
            statement.setString(3, userId);
            statement.executeUpdate();
        }
    }

    @Override
    public String selectedWorkspace(String tenantId, String userId) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT workspace_id FROM aster_workspace_selection WHERE tenant_id=? AND user_id=?")) {
            statement.setString(1, tenantId);
            statement.setString(2, userId);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getString(1) : null;
            }
        }
    }

    @Override
    public void saveSelectedWorkspace(String tenantId, String userId, String workspaceId) throws SQLException {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO aster_workspace_selection (tenant_id, user_id, workspace_id) VALUES (?, ?, ?) "
                             + "ON DUPLICATE KEY UPDATE workspace_id=VALUES(workspace_id)")) {
            statement.setString(1, tenantId);
            statement.setString(2, userId);
            statement.setString(3, workspaceId);
            statement.executeUpdate();
        }
    }

    @Override
    public void markActive(String tenantId, String userId, String workspaceId) throws SQLException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement clear = connection.prepareStatement(
                        "UPDATE aster_workspace_profile SET active=FALSE, active_user_id=NULL "
                                + "WHERE tenant_id=? AND active_user_id=?")) {
                    clear.setString(1, tenantId);
                    clear.setString(2, userId);
                    clear.executeUpdate();
                }
                try (PreparedStatement activate = connection.prepareStatement(
                        "UPDATE aster_workspace_profile SET active=TRUE, active_user_id=? "
                                + "WHERE id=? AND tenant_id=?")) {
                    activate.setString(1, userId);
                    activate.setString(2, workspaceId);
                    activate.setString(3, tenantId);
                    activate.executeUpdate();
                }
                try (PreparedStatement selection = connection.prepareStatement(
                        "INSERT INTO aster_workspace_selection (tenant_id,user_id,workspace_id) VALUES (?,?,?) "
                                + "ON DUPLICATE KEY UPDATE workspace_id=VALUES(workspace_id)")) {
                    selection.setString(1, tenantId);
                    selection.setString(2, userId);
                    selection.setString(3, workspaceId);
                    selection.executeUpdate();
                }
                connection.commit();
            } catch (SQLException exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    private Connection connection() throws SQLException {
        return io.github.git13166956007.aster.persistence.MariaDbConnectionPool.getConnection(jdbcUrl, username, password);
    }

    private void ensureSchema() {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "CREATE TABLE IF NOT EXISTS aster_workspace_profile (id VARCHAR(64) NOT NULL PRIMARY KEY, "
                             + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                             + "name VARCHAR(128) NOT NULL, directory VARCHAR(1000) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE, "
                             + "active BOOLEAN NOT NULL DEFAULT FALSE, write_enabled BOOLEAN NOT NULL DEFAULT FALSE, "
                             + "max_read_bytes BIGINT NOT NULL DEFAULT 1000000, max_write_bytes BIGINT NOT NULL DEFAULT 1000000, "
                             + "max_process_timeout_seconds INT NOT NULL DEFAULT 120, max_process_output_bytes BIGINT NOT NULL DEFAULT 1000000, "
                             + "allowed_commands TEXT NULL, created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                             + "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), "
                             + "INDEX idx_aster_workspace_active (active, enabled), "
                             + "UNIQUE KEY uq_aster_workspace_tenant_name (tenant_id, name)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4")) {
            statement.executeUpdate();
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_workspace_profile ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(128) NOT NULL DEFAULT 'default'")) {
                alter.executeUpdate();
            }
            for (String index : singleColumnUniqueNameIndexes(connection)) {
                try (PreparedStatement alter = connection.prepareStatement(
                        "ALTER TABLE aster_workspace_profile DROP INDEX `" + index.replace("`", "``") + "`")) {
                    alter.executeUpdate();
                }
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_workspace_profile ADD UNIQUE KEY IF NOT EXISTS "
                            + "uq_aster_workspace_tenant_name (tenant_id, name)")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_workspace_profile ADD COLUMN IF NOT EXISTS owner_user_id VARCHAR(128) NULL")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_workspace_profile ADD COLUMN IF NOT EXISTS kind VARCHAR(32) NOT NULL DEFAULT 'legacy'")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_workspace_profile ADD COLUMN IF NOT EXISTS active_user_id VARCHAR(128) NULL")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_workspace_profile ADD COLUMN IF NOT EXISTS network_name VARCHAR(64) NULL")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "CREATE TABLE IF NOT EXISTS aster_workspace_member ("
                            + "workspace_id VARCHAR(64) NOT NULL, tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                            + "user_id VARCHAR(128) NOT NULL, role VARCHAR(32) NOT NULL, "
                            + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                            + "PRIMARY KEY (workspace_id, tenant_id, user_id), "
                            + "INDEX idx_aster_workspace_member_user (tenant_id, user_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "CREATE TABLE IF NOT EXISTS aster_workspace_selection ("
                            + "tenant_id VARCHAR(128) NOT NULL, user_id VARCHAR(128) NOT NULL, "
                            + "workspace_id VARCHAR(64) NOT NULL, updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) "
                            + "ON UPDATE CURRENT_TIMESTAMP(3), PRIMARY KEY (tenant_id, user_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4")) {
                alter.executeUpdate();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to initialize workspace schema", exception);
        }
    }

    private static Set<String> parseCommands(String value) {
        Set<String> result = new LinkedHashSet<String>();
        if (value == null || value.isBlank()) return result;
        for (String command : value.split(",")) if (!command.isBlank()) result.add(command.trim());
        return result;
    }

    private static List<String> singleColumnUniqueNameIndexes(Connection connection) throws SQLException {
        List<String> result = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT INDEX_NAME, COUNT(*) AS columns_count, MIN(COLUMN_NAME) AS first_column "
                        + "FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() "
                        + "AND TABLE_NAME='aster_workspace_profile' AND NON_UNIQUE=0 "
                        + "GROUP BY INDEX_NAME")) {
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    if (rows.getInt("columns_count") == 1
                            && "name".equalsIgnoreCase(rows.getString("first_column"))
                            && !"PRIMARY".equalsIgnoreCase(rows.getString("INDEX_NAME"))) {
                        result.add(rows.getString("INDEX_NAME"));
                    }
                }
            }
        }
        return result;
    }
}

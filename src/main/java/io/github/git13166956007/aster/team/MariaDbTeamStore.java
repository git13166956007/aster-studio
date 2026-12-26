package io.github.git13166956007.aster.team;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** MariaDB-backed, tenant-isolated persistence for teams, task boards, and mailboxes. */
public final class MariaDbTeamStore implements TeamStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final ObjectMapper mapper;

    public MariaDbTeamStore(String jdbcUrl, String username, String password, ObjectMapper mapper) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        this.mapper = mapper;
        ensureSchema();
    }

    @Override
    public void saveTeam(String tenantId, TeamDefinition team) {
        try (Connection connection = connection();
             PreparedStatement stmt = connection.prepareStatement(
                     "INSERT INTO aster_team (id, tenant_id, name, description, goal, "
                             + "member_profile_ids_json, allowed_tool_names_json, skill_ids_json, "
                             + "max_concurrent_tasks, created_at, updated_at) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                             + "ON DUPLICATE KEY UPDATE name=VALUES(name), description=VALUES(description), "
                             + "goal=VALUES(goal), member_profile_ids_json=VALUES(member_profile_ids_json), "
                             + "allowed_tool_names_json=VALUES(allowed_tool_names_json), "
                             + "skill_ids_json=VALUES(skill_ids_json), "
                             + "max_concurrent_tasks=VALUES(max_concurrent_tasks), updated_at=VALUES(updated_at)")) {
            stmt.setString(1, team.id());
            stmt.setString(2, tenantId);
            stmt.setString(3, team.name());
            stmt.setString(4, team.description() == null ? "" : team.description());
            stmt.setString(5, team.goal() == null ? "" : team.goal());
            stmt.setString(6, mapper.writeValueAsString(team.memberProfileIds()));
            stmt.setString(7, mapper.writeValueAsString(team.allowedToolNames()));
            stmt.setString(8, mapper.writeValueAsString(team.skillIds()));
            stmt.setInt(9, team.maxConcurrentTasks());
            stmt.setTimestamp(10, Timestamp.from(team.createdAt()));
            stmt.setTimestamp(11, Timestamp.from(team.updatedAt()));
            stmt.executeUpdate();
        } catch (Exception exception) {
            throw new IllegalStateException("failed to save team", exception);
        }
    }

    @Override
    public Optional<TeamDefinition> findTeam(String tenantId, String teamId) {
        try (Connection connection = connection();
             PreparedStatement stmt = connection.prepareStatement(
                     "SELECT id, name, description, goal, member_profile_ids_json, allowed_tool_names_json, "
                             + "skill_ids_json, max_concurrent_tasks, created_at, updated_at "
                             + "FROM aster_team WHERE tenant_id=? AND id=?")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, teamId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(readTeam(rs)) : Optional.empty();
            }
        } catch (Exception exception) {
            throw new IllegalStateException("failed to load team", exception);
        }
    }

    @Override
    public List<TeamDefinition> listTeams(String tenantId) {
        List<TeamDefinition> result = new ArrayList<>();
        try (Connection connection = connection();
             PreparedStatement stmt = connection.prepareStatement(
                     "SELECT id, name, description, goal, member_profile_ids_json, allowed_tool_names_json, "
                             + "skill_ids_json, max_concurrent_tasks, created_at, updated_at "
                             + "FROM aster_team WHERE tenant_id=? ORDER BY updated_at DESC")) {
            stmt.setString(1, tenantId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) result.add(readTeam(rs));
            }
            return List.copyOf(result);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to list teams", exception);
        }
    }

    @Override
    public boolean deleteTeam(String tenantId, String teamId) {
        try (Connection connection = connection()) {
            try (PreparedStatement msg = connection.prepareStatement(
                    "DELETE FROM aster_team_message WHERE tenant_id=? AND team_id=?")) {
                msg.setString(1, tenantId);
                msg.setString(2, teamId);
                msg.executeUpdate();
            }
            try (PreparedStatement task = connection.prepareStatement(
                    "DELETE FROM aster_team_task WHERE tenant_id=? AND team_id=?")) {
                task.setString(1, tenantId);
                task.setString(2, teamId);
                task.executeUpdate();
            }
            try (PreparedStatement team = connection.prepareStatement(
                    "DELETE FROM aster_team WHERE tenant_id=? AND id=?")) {
                team.setString(1, tenantId);
                team.setString(2, teamId);
                return team.executeUpdate() > 0;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to delete team", exception);
        }
    }

    @Override
    public void saveTask(String tenantId, TeamTask task) {
        try (Connection connection = connection();
             PreparedStatement stmt = connection.prepareStatement(
                     "INSERT INTO aster_team_task (id, tenant_id, team_id, title, description, assigned_to, "
                             + "status, priority, depends_on_task_id, result_text, created_at, updated_at) "
                             + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                             + "ON DUPLICATE KEY UPDATE title=VALUES(title), description=VALUES(description), "
                             + "assigned_to=VALUES(assigned_to), status=VALUES(status), priority=VALUES(priority), "
                             + "depends_on_task_id=VALUES(depends_on_task_id), result_text=VALUES(result_text), "
                             + "updated_at=VALUES(updated_at)")) {
            stmt.setString(1, task.id());
            stmt.setString(2, tenantId);
            stmt.setString(3, task.teamId());
            stmt.setString(4, task.title());
            stmt.setString(5, task.description() == null ? "" : task.description());
            stmt.setString(6, task.assignedTo());
            stmt.setString(7, task.status().name());
            stmt.setInt(8, task.priority());
            stmt.setString(9, task.dependsOnTaskId());
            stmt.setString(10, task.resultText());
            stmt.setTimestamp(11, Timestamp.from(task.createdAt()));
            stmt.setTimestamp(12, Timestamp.from(task.updatedAt()));
            stmt.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to save team task", exception);
        }
    }

    @Override
    public List<TeamTask> listTasks(String tenantId, String teamId) {
        List<TeamTask> result = new ArrayList<>();
        try (Connection connection = connection();
             PreparedStatement stmt = connection.prepareStatement(
                     "SELECT id, team_id, title, description, assigned_to, status, priority, "
                             + "depends_on_task_id, result_text, created_at, updated_at "
                             + "FROM aster_team_task WHERE tenant_id=? AND team_id=? "
                             + "ORDER BY priority DESC, created_at ASC")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, teamId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    result.add(new TeamTask(
                            rs.getString("id"),
                            rs.getString("team_id"),
                            rs.getString("title"),
                            rs.getString("description"),
                            rs.getString("assigned_to"),
                            TeamTask.TaskStatus.valueOf(rs.getString("status")),
                            rs.getInt("priority"),
                            rs.getString("depends_on_task_id"),
                            rs.getString("result_text"),
                            instant(rs.getTimestamp("created_at")),
                            instant(rs.getTimestamp("updated_at"))));
                }
            }
            return List.copyOf(result);
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to list team tasks", exception);
        }
    }

    @Override
    public void enqueueMessage(String tenantId, String teamId, String mailboxKey, TeamMailbox.Message message) {
        try (Connection connection = connection();
             PreparedStatement stmt = connection.prepareStatement(
                     "INSERT INTO aster_team_message (id, tenant_id, team_id, mailbox_key, sender, "
                             + "recipient, subject, content, sent_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            stmt.setString(1, message.id());
            stmt.setString(2, tenantId);
            stmt.setString(3, teamId);
            stmt.setString(4, mailboxKey);
            stmt.setString(5, message.from() == null ? "system" : message.from());
            stmt.setString(6, message.to() == null ? mailboxKey : message.to());
            stmt.setString(7, message.subject() == null ? "" : message.subject());
            stmt.setString(8, message.content() == null ? "" : message.content());
            stmt.setTimestamp(9, Timestamp.from(message.sentAt()));
            stmt.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to enqueue team message", exception);
        }
    }

    @Override
    public List<TeamMailbox.Message> drainMessages(String tenantId, String teamId, String mailboxKey, int max) {
        List<TeamMailbox.Message> result = new ArrayList<>();
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement select = connection.prepareStatement(
                        "SELECT id, sender, recipient, subject, content, sent_at "
                                + "FROM aster_team_message WHERE tenant_id=? AND team_id=? AND mailbox_key=? "
                                + "ORDER BY sent_at ASC LIMIT ? FOR UPDATE")) {
                    select.setString(1, tenantId);
                    select.setString(2, teamId);
                    select.setString(3, mailboxKey);
                    select.setInt(4, max);
                    try (ResultSet rs = select.executeQuery()) {
                        while (rs.next()) {
                            result.add(new TeamMailbox.Message(
                                    rs.getString("id"),
                                    rs.getString("sender"),
                                    rs.getString("recipient"),
                                    rs.getString("subject"),
                                    rs.getString("content"),
                                    instant(rs.getTimestamp("sent_at"))));
                        }
                    }
                }
                if (!result.isEmpty()) {
                    try (PreparedStatement delete = connection.prepareStatement(
                            "DELETE FROM aster_team_message WHERE tenant_id=? AND id=?")) {
                        for (TeamMailbox.Message msg : result) {
                            delete.setString(1, tenantId);
                            delete.setString(2, msg.id());
                            delete.addBatch();
                        }
                        delete.executeBatch();
                    }
                }
                connection.commit();
                return List.copyOf(result);
            } catch (Exception ex) {
                connection.rollback();
                throw ex;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to drain team messages", exception);
        }
    }

    @Override
    public List<String> listMailboxKeys(String tenantId, String teamId) {
        List<String> keys = new ArrayList<>();
        try (Connection connection = connection();
             PreparedStatement stmt = connection.prepareStatement(
                     "SELECT DISTINCT mailbox_key FROM aster_team_message WHERE tenant_id=? AND team_id=?")) {
            stmt.setString(1, tenantId);
            stmt.setString(2, teamId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) keys.add(rs.getString("mailbox_key"));
            }
            return List.copyOf(keys);
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to list mailbox keys", exception);
        }
    }

    private TeamDefinition readTeam(ResultSet rs) throws SQLException {
        return new TeamDefinition(
                rs.getString("id"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("goal"),
                parseList(rs.getString("member_profile_ids_json")),
                parseSet(rs.getString("allowed_tool_names_json")),
                parseSet(rs.getString("skill_ids_json")),
                rs.getInt("max_concurrent_tasks"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")));
    }

    private List<String> parseList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            List<String> result = new ArrayList<>();
            JsonNode node = mapper.readTree(json);
            if (node.isArray()) {
                for (JsonNode item : node) result.add(item.asString());
            }
            return List.copyOf(result);
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private Set<String> parseSet(String json) {
        return new LinkedHashSet<>(parseList(json));
    }

    private void ensureSchema() {
        try (Connection connection = connection()) {
            try (PreparedStatement stmt = connection.prepareStatement(
                    "CREATE TABLE IF NOT EXISTS aster_team ("
                            + "id CHAR(36) NOT NULL PRIMARY KEY, "
                            + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                            + "name VARCHAR(255) NOT NULL, description TEXT NOT NULL, goal TEXT NOT NULL, "
                            + "member_profile_ids_json LONGTEXT NOT NULL, allowed_tool_names_json LONGTEXT NOT NULL, "
                            + "skill_ids_json LONGTEXT NOT NULL, max_concurrent_tasks INT NOT NULL DEFAULT 4, "
                            + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                            + "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), "
                            + "INDEX idx_aster_team_tenant (tenant_id, updated_at)) "
                            + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci")) {
                stmt.executeUpdate();
            }
            try (PreparedStatement stmt = connection.prepareStatement(
                    "CREATE TABLE IF NOT EXISTS aster_team_task ("
                            + "id CHAR(36) NOT NULL PRIMARY KEY, "
                            + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                            + "team_id CHAR(36) NOT NULL, title VARCHAR(255) NOT NULL, description TEXT NOT NULL, "
                            + "assigned_to VARCHAR(128) NULL, status VARCHAR(32) NOT NULL, priority INT NOT NULL DEFAULT 50, "
                            + "depends_on_task_id CHAR(36) NULL, result_text LONGTEXT NULL, "
                            + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                            + "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), "
                            + "INDEX idx_aster_team_task_team (tenant_id, team_id, priority)) "
                            + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci")) {
                stmt.executeUpdate();
            }
            try (PreparedStatement stmt = connection.prepareStatement(
                    "CREATE TABLE IF NOT EXISTS aster_team_message ("
                            + "id CHAR(36) NOT NULL PRIMARY KEY, "
                            + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                            + "team_id CHAR(36) NOT NULL, mailbox_key VARCHAR(255) NOT NULL, "
                            + "sender VARCHAR(128) NOT NULL, recipient VARCHAR(255) NOT NULL, "
                            + "subject VARCHAR(255) NOT NULL, content LONGTEXT NOT NULL, "
                            + "sent_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                            + "INDEX idx_aster_team_msg_box (tenant_id, team_id, mailbox_key, sent_at)) "
                            + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci")) {
                stmt.executeUpdate();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to initialize team schema", exception);
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? Instant.now() : timestamp.toInstant();
    }
}

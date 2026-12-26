package io.github.git13166956007.aster.team;

import java.util.List;
import java.util.Optional;

/** Tenant-scoped persistence contract for teams, task boards, and mailboxes. */
public interface TeamStore {
    void saveTeam(String tenantId, TeamDefinition team);

    Optional<TeamDefinition> findTeam(String tenantId, String teamId);

    List<TeamDefinition> listTeams(String tenantId);

    boolean deleteTeam(String tenantId, String teamId);

    void saveTask(String tenantId, TeamTask task);

    List<TeamTask> listTasks(String tenantId, String teamId);

    void enqueueMessage(String tenantId, String teamId, String mailboxKey, TeamMailbox.Message message);

    List<TeamMailbox.Message> drainMessages(String tenantId, String teamId, String mailboxKey, int max);

    List<String> listMailboxKeys(String tenantId, String teamId);
}

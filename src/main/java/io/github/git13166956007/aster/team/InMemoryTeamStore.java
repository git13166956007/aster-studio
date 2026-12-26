package io.github.git13166956007.aster.team;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/** In-memory tenant-isolated TeamStore for tests and non-persistent mode. */
public final class InMemoryTeamStore implements TeamStore {
    private final Map<String, Map<String, TeamDefinition>> teamsByTenant = new ConcurrentHashMap<>();
    private final Map<String, Map<String, TeamTask>> tasksByTenantTeam = new ConcurrentHashMap<>();
    private final Map<String, Map<String, ConcurrentLinkedDeque<TeamMailbox.Message>>> mailboxesByTenantTeam =
            new ConcurrentHashMap<>();

    @Override
    public void saveTeam(String tenantId, TeamDefinition team) {
        teamsByTenant.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>()).put(team.id(), team);
    }

    @Override
    public Optional<TeamDefinition> findTeam(String tenantId, String teamId) {
        Map<String, TeamDefinition> map = teamsByTenant.get(tenantId);
        return map == null ? Optional.empty() : Optional.ofNullable(map.get(teamId));
    }

    @Override
    public List<TeamDefinition> listTeams(String tenantId) {
        Map<String, TeamDefinition> map = teamsByTenant.get(tenantId);
        if (map == null) return List.of();
        return map.values().stream()
                .sorted(Comparator.comparing(TeamDefinition::createdAt).reversed())
                .toList();
    }

    @Override
    public boolean deleteTeam(String tenantId, String teamId) {
        Map<String, TeamDefinition> map = teamsByTenant.get(tenantId);
        if (map == null || map.remove(teamId) == null) return false;
        String key = scopeKey(tenantId, teamId);
        tasksByTenantTeam.remove(key);
        mailboxesByTenantTeam.remove(key);
        return true;
    }

    @Override
    public void saveTask(String tenantId, TeamTask task) {
        tasksByTenantTeam.computeIfAbsent(scopeKey(tenantId, task.teamId()), k -> new ConcurrentHashMap<>())
                .put(task.id(), task);
    }

    @Override
    public List<TeamTask> listTasks(String tenantId, String teamId) {
        Map<String, TeamTask> map = tasksByTenantTeam.get(scopeKey(tenantId, teamId));
        if (map == null) return List.of();
        return map.values().stream()
                .sorted(Comparator.comparingInt(TeamTask::priority).reversed()
                        .thenComparing(TeamTask::createdAt))
                .toList();
    }

    @Override
    public void enqueueMessage(String tenantId, String teamId, String mailboxKey, TeamMailbox.Message message) {
        mailboxesByTenantTeam
                .computeIfAbsent(scopeKey(tenantId, teamId), k -> new ConcurrentHashMap<>())
                .computeIfAbsent(mailboxKey, k -> new ConcurrentLinkedDeque<>())
                .add(message);
    }

    @Override
    public List<TeamMailbox.Message> drainMessages(String tenantId, String teamId, String mailboxKey, int max) {
        Map<String, ConcurrentLinkedDeque<TeamMailbox.Message>> boxes =
                mailboxesByTenantTeam.get(scopeKey(tenantId, teamId));
        if (boxes == null) return List.of();
        ConcurrentLinkedDeque<TeamMailbox.Message> deque = boxes.get(mailboxKey);
        if (deque == null) return List.of();
        List<TeamMailbox.Message> result = new ArrayList<>();
        for (int i = 0; i < max; i++) {
            TeamMailbox.Message msg = deque.poll();
            if (msg == null) break;
            result.add(msg);
        }
        return result;
    }

    @Override
    public List<String> listMailboxKeys(String tenantId, String teamId) {
        Map<String, ConcurrentLinkedDeque<TeamMailbox.Message>> boxes =
                mailboxesByTenantTeam.get(scopeKey(tenantId, teamId));
        return boxes == null ? List.of() : List.copyOf(boxes.keySet());
    }

    private static String scopeKey(String tenantId, String teamId) {
        return tenantId + "\u0000" + teamId;
    }
}

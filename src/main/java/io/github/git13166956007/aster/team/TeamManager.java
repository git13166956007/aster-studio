package io.github.git13166956007.aster.team;

import io.github.git13166956007.aster.security.TenantContext;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages tenant-scoped team definitions, task boards, and mailboxes.
 * Each team gets one shared task board and one shared mailbox bus backed by TeamStore.
 */
public final class TeamManager {
    private final TeamStore store;
    private final Map<String, TeamTaskBoard> boards = new ConcurrentHashMap<>();
    private final Map<String, TeamMailbox> mailboxes = new ConcurrentHashMap<>();

    public TeamManager() {
        this(new InMemoryTeamStore());
    }

    public TeamManager(TeamStore store) {
        this.store = store == null ? new InMemoryTeamStore() : store;
    }

    // ── Team lifecycle ──────────────────────────────────────────────

    public TeamDefinition createTeam(String name, String description, String goal,
                                      List<String> memberProfileIds,
                                      java.util.Set<String> allowedToolNames,
                                      java.util.Set<String> skillIds,
                                      int maxConcurrentTasks) {
        String tenantId = TenantContext.get();
        String id = UUID.randomUUID().toString();
        TeamDefinition team = new TeamDefinition(id, name, description, goal,
                memberProfileIds, allowedToolNames, skillIds,
                maxConcurrentTasks, Instant.now(), Instant.now());
        store.saveTeam(tenantId, team);
        String key = scopeKey(tenantId, id);
        TeamMailbox teamMailbox = new TeamMailbox();
        mailboxes.put(key, teamMailbox);
        boards.put(key, new TeamTaskBoard(id, teamMailbox, task -> store.saveTask(tenantId, task), List.of()));
        return team;
    }

    public Optional<TeamDefinition> find(String teamId) {
        return store.findTeam(TenantContext.get(), teamId);
    }

    public List<TeamDefinition> listAll() {
        return store.listTeams(TenantContext.get());
    }

    public boolean deleteTeam(String teamId) {
        String tenantId = TenantContext.get();
        boolean removed = store.deleteTeam(tenantId, teamId);
        if (removed) {
            String key = scopeKey(tenantId, teamId);
            boards.remove(key);
            mailboxes.remove(key);
        }
        return removed;
    }

    // ── Task board ──────────────────────────────────────────────────

    public TeamTaskBoard board(String teamId) {
        String tenantId = TenantContext.get();
        String key = scopeKey(tenantId, teamId);
        TeamTaskBoard existing = boards.get(key);
        if (existing != null) return existing;
        if (store.findTeam(tenantId, teamId).isEmpty()) {
            throw new IllegalArgumentException("unknown team: " + teamId);
        }
        TeamMailbox teamMailbox = mailbox(teamId);
        List<TeamTask> persisted = store.listTasks(tenantId, teamId);
        return boards.computeIfAbsent(key, ignored ->
                new TeamTaskBoard(teamId, teamMailbox, task -> store.saveTask(tenantId, task), persisted));
    }

    // ── Mailbox ─────────────────────────────────────────────────────

    public TeamMailbox mailbox(String teamId) {
        String tenantId = TenantContext.get();
        return mailboxes.computeIfAbsent(scopeKey(tenantId, teamId), id -> new TeamMailbox());
    }

    /** Sends a message between team members (persisted to TeamStore as well). */
    public void sendMessage(String teamId, String from, String to, String subject, String content) {
        String tenantId = TenantContext.get();
        if (store.findTeam(tenantId, teamId).isEmpty()) {
            throw new IllegalArgumentException("unknown team: " + teamId);
        }
        TeamMailbox mailbox = mailbox(teamId);
        TeamMailbox.Message msg = TeamMailbox.Message.direct(from, to, subject, content);
        if (to.startsWith("team:")) {
            mailbox.broadcast(teamId, msg);
            store.enqueueMessage(tenantId, teamId, TeamMailbox.teamMailbox(teamId), msg);
        } else {
            mailbox.send(msg);
            store.enqueueMessage(tenantId, teamId, to, msg);
        }
    }

    /** Drains messages for a member (preferring in-memory live mailbox, falling back to persisted store). */
    public List<TeamMailbox.Message> drainMessages(String teamId, String profileId, int max) {
        String tenantId = TenantContext.get();
        if (store.findTeam(tenantId, teamId).isEmpty()) {
            throw new IllegalArgumentException("unknown team: " + teamId);
        }
        String boxKey = TeamMailbox.memberMailbox(profileId);
        List<TeamMailbox.Message> drained = mailbox(teamId).drain(boxKey, max);
        if (!drained.isEmpty()) {
            // Also clear persisted copy best-effort so restart doesn't replay already-drained direct messages
            store.drainMessages(tenantId, teamId, boxKey, drained.size());
            return drained;
        }
        return store.drainMessages(tenantId, teamId, boxKey, max);
    }

    // ── Status ──────────────────────────────────────────────────────

    public Map<String, Object> status(String teamId) {
        Optional<TeamDefinition> found = find(teamId);
        if (found.isEmpty()) return Map.of("error", "unknown team: " + teamId);
        TeamDefinition team = found.get();

        TeamTaskBoard board = board(teamId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("teamId", team.id());
        result.put("name", team.name());
        result.put("goal", team.goal());
        result.put("memberCount", team.memberProfileIds().size());
        result.put("pendingTasks", board.pendingCount());
        result.put("totalTasks", board.allTasks().size());
        return result;
    }

    private static String scopeKey(String tenantId, String teamId) {
        return tenantId + "\u0000" + teamId;
    }
}

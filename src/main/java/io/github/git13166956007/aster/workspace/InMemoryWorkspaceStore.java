package io.github.git13166956007.aster.workspace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class InMemoryWorkspaceStore implements WorkspaceStore {
    private final Map<String, WorkspaceProfileData> profiles = new LinkedHashMap<String, WorkspaceProfileData>();
    private final Map<String, Map<String, WorkspaceMember>> memberships =
            new LinkedHashMap<String, Map<String, WorkspaceMember>>();
    private final Map<String, String> selections = new LinkedHashMap<String, String>();
    private final Map<String, String> activeMarkers = new LinkedHashMap<String, String>();

    @Override
    public synchronized List<WorkspaceProfileData> list() {
        return new ArrayList<WorkspaceProfileData>(profiles.values());
    }

    @Override
    public synchronized void create(WorkspaceProfileData profile) {
        if (profiles.containsKey(profile.id())) {
            throw new IllegalArgumentException("workspace ID is unavailable");
        }
        profiles.put(profile.id(), profile);
    }

    @Override
    public synchronized void update(WorkspaceProfileData profile) {
        WorkspaceProfileData existing = profiles.get(profile.id());
        if (existing == null || !java.util.Objects.equals(existing.tenantId(), profile.tenantId())) {
            throw new IllegalArgumentException("workspace does not exist");
        }
        profiles.put(profile.id(), profile);
    }

    @Override
    public synchronized void delete(String id) {
        profiles.remove(id);
        memberships.remove(id);
    }

    @Override
    public synchronized List<WorkspaceMember> members(String workspaceId) {
        return List.copyOf(memberships.getOrDefault(workspaceId, Map.of()).values());
    }

    @Override
    public synchronized void saveMember(WorkspaceMember member) {
        memberships.computeIfAbsent(member.workspaceId(), ignored -> new LinkedHashMap<String, WorkspaceMember>())
                .put(member.userId(), member);
    }

    @Override
    public synchronized void deleteMember(String workspaceId, String userId) {
        Map<String, WorkspaceMember> values = memberships.get(workspaceId);
        if (values != null) values.remove(userId);
    }

    @Override
    public synchronized String selectedWorkspace(String tenantId, String userId) {
        return selections.get(tenantId + "\u0000" + userId);
    }

    @Override
    public synchronized void saveSelectedWorkspace(String tenantId, String userId, String workspaceId) {
        selections.put(tenantId + "\u0000" + userId, workspaceId);
    }

    @Override
    public synchronized void markActive(String tenantId, String userId, String workspaceId) {
        activeMarkers.put(tenantId + "\u0000" + userId, workspaceId);
        selections.put(tenantId + "\u0000" + userId, workspaceId);
    }
}

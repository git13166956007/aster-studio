package io.github.git13166956007.aster.workspace;

import java.util.List;

public interface WorkspaceStore {
    List<WorkspaceProfileData> list() throws Exception;

    /** Insert a new profile; fail if the ID already exists. */
    void create(WorkspaceProfileData profile) throws Exception;

    /** Update an existing profile; fail if it no longer exists. */
    void update(WorkspaceProfileData profile) throws Exception;

    void delete(String id) throws Exception;

    List<WorkspaceMember> members(String workspaceId) throws Exception;

    void saveMember(WorkspaceMember member) throws Exception;

    void deleteMember(String workspaceId, String userId) throws Exception;

    String selectedWorkspace(String tenantId, String userId) throws Exception;

    void saveSelectedWorkspace(String tenantId, String userId, String workspaceId) throws Exception;

    /** Updates only the caller's active marker, leaving other users' choices untouched. */
    void markActive(String tenantId, String userId, String workspaceId) throws Exception;
}

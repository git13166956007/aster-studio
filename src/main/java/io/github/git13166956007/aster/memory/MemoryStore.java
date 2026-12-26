package io.github.git13166956007.aster.memory;

import java.util.List;

public interface MemoryStore {
    MemoryRecordData find(long id) throws Exception;

    List<MemoryRecordData> list(String namespace, String subjectKey, int limit) throws Exception;

    List<MemoryRecordData> search(String namespace, String subjectKey, String query, int limit) throws Exception;

    MemoryRecordData save(MemoryRecordData memory) throws Exception;

    void delete(long id) throws Exception;

    /** Commit metadata and its document mutation together, or commit neither. */
    MemoryRecordData saveWithPending(MemoryRecordData memory, String workspaceId, String content,
                                     String expectedContent) throws Exception;

    /** Commit deletion and its document mutation together, or commit neither. */
    void deleteWithPending(MemoryRecordData memory, String workspaceId, String expectedContent) throws Exception;

    List<PendingMemoryMutation> pending(String workspaceId) throws Exception;

    /** Internal maintenance enumeration; callers must use the recorded tenant for replay. */
    List<PendingWorkspace> pendingWorkspaces() throws Exception;

    void withWorkspaceLock(String workspaceId, LockedAction action) throws Exception;

    void acknowledge(String operationId) throws Exception;

    record PendingWorkspace(String tenantId, String workspaceId) { }

    @FunctionalInterface
    interface LockedAction { void run() throws Exception; }
}

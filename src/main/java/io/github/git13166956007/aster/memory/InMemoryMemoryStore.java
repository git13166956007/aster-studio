package io.github.git13166956007.aster.memory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

public final class InMemoryMemoryStore implements MemoryStore {
    private final AtomicLong ids = new AtomicLong();
    private final Map<Long, MemoryRecordData> memories = new LinkedHashMap<Long, MemoryRecordData>();
    private final Map<Long, String> memoryTenants = new LinkedHashMap<>();
    private final Map<String, PendingMemoryMutation> pending = new LinkedHashMap<>();

    @Override
    public synchronized MemoryRecordData find(long id) {
        return tenant().equals(memoryTenants.get(id)) ? memories.get(id) : null;
    }

    @Override
    public synchronized List<MemoryRecordData> list(String namespace, String subjectKey, int limit) {
        return memories.values().stream().filter(memory -> tenant().equals(memoryTenants.get(memory.id())))
                .filter(memory -> matches(memory, namespace, subjectKey))
                .sorted(Comparator.comparing(MemoryRecordData::updatedAt).reversed())
                .limit(limit).toList();
    }

    @Override
    public synchronized List<MemoryRecordData> search(String namespace, String subjectKey, String query, int limit) {
        String normalized = query == null ? "" : query.trim().toLowerCase();
        return memories.values().stream().filter(memory -> tenant().equals(memoryTenants.get(memory.id())))
                .filter(memory -> matches(memory, namespace, subjectKey))
                .filter(memory -> normalized.isEmpty() || memory.content().toLowerCase().contains(normalized))
                .sorted(Comparator.comparingDouble(MemoryRecordData::importance).reversed()
                        .thenComparing(MemoryRecordData::updatedAt, Comparator.reverseOrder()))
                .limit(limit).toList();
    }

    @Override
    public synchronized MemoryRecordData save(MemoryRecordData memory) {
        if (memory.id() > 0 && !tenant().equals(memoryTenants.get(memory.id()))) {
            throw new IllegalArgumentException("memory not found for current tenant");
        }
        long id = memory.id() > 0 ? memory.id() : ids.incrementAndGet();
        Instant now = Instant.now();
        MemoryRecordData saved = new MemoryRecordData(id, memory.namespace(), memory.subjectKey(), memory.memoryType(),
                memory.content(), memory.metadataJson(), memory.importance(),
                memory.createdAt() == null ? now : memory.createdAt(), now);
        memories.put(id, saved);
        memoryTenants.put(id, tenant());
        return saved;
    }

    @Override
    public synchronized void delete(long id) {
        if (tenant().equals(memoryTenants.get(id))) {
            memories.remove(id);
            memoryTenants.remove(id);
        }
    }

    @Override
    public synchronized MemoryRecordData saveWithPending(MemoryRecordData memory, String workspaceId,
                                                          String content, String expectedContent) {
        if (!workspaceId.equals(memory.subjectKey())) throw new IllegalArgumentException("workspace mismatch");
        if (memory.id() > 0) requireNoPending(memory.id());
        MemoryRecordData saved = save(memory);
        addPending(workspaceId, saved.id(), "write", content, expectedContent,
                saved.importance(), saved.createdAt());
        return saved;
    }

    @Override
    public synchronized void deleteWithPending(MemoryRecordData memory, String workspaceId,
                                                String expectedContent) {
        if (!workspaceId.equals(memory.subjectKey()) || find(memory.id()) == null) {
            throw new IllegalArgumentException("memory not found in workspace");
        }
        requireNoPending(memory.id());
        delete(memory.id());
        addPending(workspaceId, memory.id(), "delete", "", expectedContent,
                memory.importance(), memory.createdAt());
    }

    @Override
    public synchronized List<PendingMemoryMutation> pending(String workspaceId) {
        String tenant = io.github.git13166956007.aster.security.TenantContext.get();
        return pending.values().stream().filter(item -> tenant.equals(item.tenantId())
                && workspaceId.equals(item.workspaceId())).toList();
    }

    @Override
    public synchronized List<PendingWorkspace> pendingWorkspaces() {
        return pending.values().stream().map(item -> new PendingWorkspace(item.tenantId(), item.workspaceId()))
                .distinct().toList();
    }

    @Override
    public synchronized void withWorkspaceLock(String workspaceId, LockedAction action) throws Exception {
        action.run();
    }

    @Override
    public synchronized void acknowledge(String operationId) {
        PendingMemoryMutation item = pending.get(operationId);
        if (item != null && item.tenantId().equals(io.github.git13166956007.aster.security.TenantContext.get())) {
            pending.remove(operationId);
        }
    }

    private void requireNoPending(long id) {
        if (pending.values().stream().anyMatch(item -> item.memoryId() == id)) {
            throw new IllegalStateException("memory already has a pending document operation");
        }
    }

    private void addPending(String workspaceId, long id, String action, String content,
                            String expectedContent, double importance, Instant createdAt) {
        String operationId = java.util.UUID.randomUUID().toString();
        pending.put(operationId, new PendingMemoryMutation(operationId,
                io.github.git13166956007.aster.security.TenantContext.get(), workspaceId, id, action,
                content == null ? "" : content, expectedContent == null ? "" : expectedContent,
                importance, createdAt == null ? Instant.now() : createdAt));
    }

    private static boolean matches(MemoryRecordData memory, String namespace, String subjectKey) {
        return memory.namespace().equals(namespace) && memory.subjectKey().equals(subjectKey);
    }

    private static String tenant() {
        return io.github.git13166956007.aster.security.TenantContext.get();
    }
}

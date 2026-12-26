package io.github.git13166956007.aster.memory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Workspace-isolated replay log. An entry is acknowledged only after the
 * MEMORY.md mutation has been applied, so acknowledged user edits are never
 * overwritten during a later maintenance pass.
 */
public final class MemorySyncOutbox {
    private final WorkspaceMemoryDocument documents;
    private final MemoryStore store;
    private final Map<String, Pending> pending = new ConcurrentHashMap<String, Pending>();
    private final ThreadLocal<String> heldWorkspace = new ThreadLocal<>();

    public MemorySyncOutbox(WorkspaceMemoryDocument documents) {
        this(documents, null);
    }

    public MemorySyncOutbox(WorkspaceMemoryDocument documents, MemoryStore store) {
        this.documents = documents;
        this.store = store;
    }

    public boolean transactional() {
        return store != null;
    }

    public java.util.List<MemoryStore.PendingWorkspace> pendingWorkspaces() throws Exception {
        return store == null ? java.util.List.of() : store.pendingWorkspaces();
    }

    public synchronized MemoryRecordData save(MemoryRecordData memory, String workspaceId, String content,
                                               String expectedContent) throws Exception {
        if (store == null) throw new IllegalStateException("transactional memory store is unavailable");
        return store.saveWithPending(memory, workspaceId, content, expectedContent);
    }

    public synchronized void delete(MemoryRecordData memory, String workspaceId, String expectedContent)
            throws Exception {
        if (store == null) throw new IllegalStateException("transactional memory store is unavailable");
        store.deleteWithPending(memory, workspaceId, expectedContent);
    }

    public synchronized void write(String workspaceId, long memoryId, String content, double importance,
                      java.time.Instant createdAt) throws Exception {
        write(workspaceId, memoryId, content, importance, createdAt, "");
    }

    public synchronized void write(String workspaceId, long memoryId, String content, double importance,
                      java.time.Instant createdAt, String expectedContent) throws Exception {
        restore(workspaceId);
        pending.put(key(workspaceId, memoryId), new Pending(workspaceId, memoryId, content,
                importance, createdAt == null ? java.time.Instant.now() : createdAt, "write",
                expectedContent == null ? "" : expectedContent));
        persist(workspaceId);
    }

    public synchronized void delete(String workspaceId, long memoryId) throws Exception {
        restore(workspaceId);
        pending.put(key(workspaceId, memoryId), new Pending(workspaceId, memoryId, "", 0,
                java.time.Instant.now(), "delete", ""));
        persist(workspaceId);
    }

    public synchronized void ack(String workspaceId, long memoryId) throws Exception {
        restore(workspaceId);
        pending.remove(key(workspaceId, memoryId));
        persist(workspaceId);
    }

    public synchronized void replay(String workspaceId) throws Exception {
        if (store == null || workspaceId.equals(heldWorkspace.get())) {
            replayLocked(workspaceId);
        } else {
            withWorkspaceLock(workspaceId, () -> { replayLocked(workspaceId); return null; });
        }
    }

    public synchronized <T> T withWorkspaceLock(String workspaceId, java.util.concurrent.Callable<T> action)
            throws Exception {
        if (store == null || workspaceId.equals(heldWorkspace.get())) return action.call();
        if (heldWorkspace.get() != null) throw new IllegalStateException("nested workspace memory locks are not supported");
        java.util.concurrent.atomic.AtomicReference<T> result = new java.util.concurrent.atomic.AtomicReference<>();
        store.withWorkspaceLock(workspaceId, () -> {
            heldWorkspace.set(workspaceId);
            try { result.set(action.call()); }
            finally { heldWorkspace.remove(); }
        });
        return result.get();
    }

    private void replayLocked(String workspaceId) throws Exception {
        if (store != null) {
            for (PendingMemoryMutation operation : store.pending(workspaceId)) {
                apply(operation);
                store.acknowledge(operation.operationId());
            }
        }
        restore(workspaceId);
        for (Map.Entry<String, Pending> entry : pending.entrySet()) {
            Pending operation = entry.getValue();
            if (!workspaceId.equals(operation.workspaceId())) continue;
            try {
                if ("delete".equals(operation.action())) {
                    MemoryRecordData metadata = store == null ? null : store.find(operation.memoryId());
                    if (metadata != null && !workspaceId.equals(metadata.subjectKey())) {
                        throw new IllegalStateException("outbox memory belongs to another workspace");
                    }
                    if (!documents.contentForMemoryId(operation.workspaceId(), operation.memoryId()).isBlank()) {
                        documents.removeEntryById(operation.workspaceId(), operation.memoryId());
                    }
                    if (metadata != null) store.delete(operation.memoryId());
                } else {
                    String current = documents.contentForMemoryId(operation.workspaceId(), operation.memoryId());
                    if (current.isBlank()) {
                        documents.appendIndexed(operation.workspaceId(), operation.memoryId(),
                                operation.content(), operation.importance(), operation.createdAt());
                    } else if (current.trim().equals(operation.content().trim())) {
                        // The write was already applied before the crash; only
                        // its acknowledgement is outstanding.
                    } else if (!operation.expectedContent().isBlank()
                            && current.trim().equals(operation.expectedContent().trim())) {
                        documents.replaceEntryById(operation.workspaceId(), operation.memoryId(),
                                operation.content(), operation.importance(), operation.createdAt());
                    } else {
                        // A user edit is newer than the pending write. Preserve
                        // the human version and mark the stale operation done.
                    }
                    documents.rebuildIndex(operation.workspaceId());
                }
                pending.remove(entry.getKey(), operation);
            } catch (Exception ignored) {
                // Leave the specific operation for the next maintenance pass only if it is still pending.
            }
        }
        persist(workspaceId);
    }

    private void apply(PendingMemoryMutation operation) throws Exception {
        String workspaceId = operation.workspaceId();
        String current = documents.contentForMemoryId(workspaceId, operation.memoryId());
        if ("delete".equals(operation.action())) {
            if (!current.isBlank() && current.trim().equals(operation.expectedContent().trim())) {
                documents.removeEntryById(workspaceId, operation.memoryId());
            }
        } else if ("write".equals(operation.action())) {
            if (current.isBlank()) {
                if (!operation.expectedContent().isBlank()) {
                    throw new IllegalStateException("pending memory update conflicts with a removed entry");
                }
                documents.appendIndexed(workspaceId, operation.memoryId(), operation.content(),
                        operation.importance(), operation.createdAt());
            } else if (!current.trim().equals(operation.content().trim())
                    && current.trim().equals(operation.expectedContent().trim())) {
                documents.replaceEntryById(workspaceId, operation.memoryId(), operation.content(),
                        operation.importance(), operation.createdAt());
            }
            // If neither the expected nor the requested text matches, a human
            // has edited the document since the operation was committed.
        } else {
            throw new IllegalStateException("unknown memory operation: " + operation.action());
        }
        documents.rebuildIndex(workspaceId);
    }

    public synchronized void persist(String workspaceId) throws Exception {
        Path snapshot = documents.outboxPath(workspaceId);
        var values = pending.values().stream()
                .filter(operation -> workspaceId.equals(operation.workspaceId())).toList();
        if (values.isEmpty()) {
            Files.deleteIfExists(snapshot);
            return;
        }
        Path temporary = Files.createTempFile(snapshot.getParent(), ".memory-outbox-", ".tmp");
        try {
            Files.writeString(temporary, new tools.jackson.databind.ObjectMapper().writeValueAsString(values),
                    java.nio.charset.StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, snapshot, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public synchronized void restore(String workspaceId) throws Exception {
        Path snapshot = documents.outboxPath(workspaceId);
        if (!Files.exists(snapshot, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        tools.jackson.databind.JsonNode array;
        try (var input = Files.newInputStream(snapshot, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(2_000_001);
            if (bytes.length > 2_000_000) throw new IllegalArgumentException("memory outbox is too large");
            array = new tools.jackson.databind.ObjectMapper().readTree(bytes);
        }
        if (array == null || !array.isArray()) throw new IllegalArgumentException("invalid memory outbox");
        for (var node : array) {
            if (!workspaceId.equals(node.path("workspaceId").asText(workspaceId))) {
                throw new IllegalArgumentException("outbox workspace does not match the requested workspace");
            }
            String createdAt = node.path("createdAt").asText("");
            Pending operation = new Pending(workspaceId,
                    node.path("memoryId").asLong(), node.path("content").asText(""),
                    node.path("importance").asDouble(0), createdAt.isBlank() ? java.time.Instant.now()
                            : java.time.Instant.parse(createdAt),
                    node.path("action").asText("write"), node.path("expectedContent").asText(""));
            pending.put(key(workspaceId, operation.memoryId()), operation);
        }
    }

    private static String key(String workspaceId, long memoryId) {
        return workspaceId + ":" + memoryId;
    }

    private record Pending(String workspaceId, long memoryId, String content, double importance,
                           java.time.Instant createdAt, String action, String expectedContent) {
    }
}

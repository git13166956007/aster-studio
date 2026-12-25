package io.github.git13166956007.aster.memory;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class TransactionalMemoryRecoveryTest {
    @TempDir Path root;

    @AfterEach void clear() { SecurityContext.clear(); }

    @Test
    void accessRecoversCommittedCreateUpdateAndDeleteWithoutRetention() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        String workspaceId = workspaces.active().id();
        WorkspaceMemoryDocument document = new WorkspaceMemoryDocument(workspaces);
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        MemoryRecordData pending = store.saveWithPending(new MemoryRecordData(0, "acme::conversation",
                workspaceId, "fact", "", null, 0.9, null, null), workspaceId, "before", "");

        MemoryManager restarted = new MemoryManager(store, new ObjectMapper(), document, workspaces,
                null, new MemorySyncOutbox(document, store));
        assertEquals("before", restarted.list("conversation", workspaceId, 10).get(0).content());
        assertTrue(store.pending(workspaceId).isEmpty());

        store.saveWithPending(pending, workspaceId, "after", "before");
        // Simulate termination after the atomic file replacement but before acknowledgement.
        document.replaceEntryById(workspaceId, pending.id(), "after", 0.9, pending.createdAt());
        restarted.recoverWorkspace(workspaceId);
        assertEquals("after", document.contentForMemoryId(workspaceId, pending.id()));
        assertTrue(store.pending(workspaceId).isEmpty());

        store.deleteWithPending(pending, workspaceId, "after");
        restarted.recoverWorkspace(workspaceId);
        assertEquals("", document.contentForMemoryId(workspaceId, pending.id()));
        assertNull(store.find(pending.id()));
        assertTrue(store.pending(workspaceId).isEmpty());
    }

    @Test
    void pendingUpdatePreservesANewerHumanEdit() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        String workspaceId = workspaces.active().id();
        WorkspaceMemoryDocument document = new WorkspaceMemoryDocument(workspaces);
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        MemorySyncOutbox outbox = new MemorySyncOutbox(document, store);
        MemoryManager manager = new MemoryManager(store, new ObjectMapper(), document, workspaces, null, outbox);
        MemoryRecord saved = manager.save("conversation", workspaceId, "fact", "old", null, 0.9);
        MemoryRecordData metadata = store.find(saved.id());
        store.saveWithPending(metadata, workspaceId, "queued", "old");
        document.replaceEntryById(workspaceId, saved.id(), "human", 0.9, metadata.createdAt());
        manager.recoverWorkspace(workspaceId);
        assertEquals("human", document.contentForMemoryId(workspaceId, saved.id()));
        assertTrue(store.pending(workspaceId).isEmpty());
    }

    @Test
    void viewerCanTriggerRecoveryWithoutGainingWriteAccessOrCrossingTenants() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        String workspaceId = workspaces.active().id();
        workspaces.addMember(workspaceId, "bob", "viewer");
        WorkspaceMemoryDocument document = new WorkspaceMemoryDocument(workspaces);
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        store.saveWithPending(new MemoryRecordData(0, "acme::conversation", workspaceId,
                "fact", "", null, 0.9, null, null), workspaceId, "recover me", "");
        MemoryManager manager = new MemoryManager(store, new ObjectMapper(), document, workspaces,
                null, new MemorySyncOutbox(document, store));

        SecurityContext.set(new Principal("bob", "acme", Set.of()));
        assertEquals("recover me", manager.list("conversation", workspaceId, 10).get(0).content());
        assertEquals("bob", SecurityContext.get().userId());
        assertThrows(IllegalArgumentException.class,
                () -> document.write(workspaceId, null, "unauthorized change"));
        SecurityContext.set(new Principal("bob", "other", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> manager.recoverWorkspace(workspaceId));
    }

    @Test
    void missingUpdatedBlockLeavesPendingOperationForResolution() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        String workspaceId = workspaces.active().id();
        WorkspaceMemoryDocument document = new WorkspaceMemoryDocument(workspaces);
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        MemorySyncOutbox outbox = new MemorySyncOutbox(document, store);
        MemoryManager manager = new MemoryManager(store, new ObjectMapper(), document, workspaces, null, outbox);
        MemoryRecord saved = manager.save("conversation", workspaceId, "fact", "old", null, 0.9);
        store.saveWithPending(store.find(saved.id()), workspaceId, "queued", "old");
        document.removeEntryById(workspaceId, saved.id());
        assertThrows(IllegalStateException.class, () -> manager.recoverWorkspace(workspaceId));
        assertEquals(1, store.pending(workspaceId).size());
        assertEquals("", document.contentForMemoryId(workspaceId, saved.id()));
    }

    @Test
    void legacyTenantWideNamespacesCannotBypassUserIsolation() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        MemoryRecordData old = store.save(new MemoryRecordData(0, "acme::legacy", "alice",
                "fact", "private", null, 0.8, null, null));
        MemoryManager manager = new MemoryManager(store, new ObjectMapper(),
                new WorkspaceMemoryDocument(workspaces), workspaces);
        SecurityContext.set(new Principal("bob", "acme", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> manager.list("legacy", "alice", 10));
        assertThrows(IllegalArgumentException.class, () -> manager.search("legacy", "alice", "private", 10));
        assertThrows(IllegalArgumentException.class, () -> manager.update(old.id(), null, "changed", null, null));
        assertThrows(IllegalArgumentException.class, () -> manager.delete(old.id()));
    }

    @Test
    void recentlyUpdatedMemoryIsNotPrunedJustBecauseItsCreationMarkerIsOld() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        String workspace = workspaces.active().id();
        var files = new WorkspaceMemoryDocument(workspaces);
        var store = new InMemoryMemoryStore();
        var old = java.time.Instant.now().minus(java.time.Duration.ofDays(20));
        var saved = store.save(new MemoryRecordData(0, "acme::conversation", workspace,
                "fact", "", null, 0.2, old, old));
        files.appendIndexed(workspace, saved.id(), "recently verified", 0.2, old);
        Files.setLastModifiedTime(Path.of(files.path(workspace)),
                java.nio.file.attribute.FileTime.from(old));
        var manager = new MemoryManager(store, new ObjectMapper(), files, workspaces, null,
                new MemorySyncOutbox(files, store));
        assertFalse(manager.pruneExpiredWorkspaceMemory(workspace, saved.id(), java.time.Duration.ofDays(10), 0.7));
        assertEquals("recently verified", files.contentForMemoryId(workspace, saved.id()));
    }
}

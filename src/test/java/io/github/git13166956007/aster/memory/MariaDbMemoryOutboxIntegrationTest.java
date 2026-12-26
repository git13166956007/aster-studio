package io.github.git13166956007.aster.memory;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** Runs against an explicitly provided disposable MariaDB database. */
class MariaDbMemoryOutboxIntegrationTest {
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path root;
    @AfterEach void clear() { SecurityContext.clear(); }

    @Test
    void metadataAndPendingMutationCommitAndRollbackTogether() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        String user = System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root");
        String password = System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", "");
        SecurityContext.set(new Principal("alice", "test-tenant", Set.of()));
        var store = new MariaDbMemoryStore(url, user, password);
        String workspace = "test-" + java.util.UUID.randomUUID();
        MemoryRecordData original = store.saveWithPending(new MemoryRecordData(0,
                "test-tenant::conversation", workspace, "fact", "", null, 0.9, null, null),
                workspace, "hello", "");
        var operation = store.pending(workspace).get(0);
        assertEquals("hello", operation.content());

        MemoryRecordData changed = new MemoryRecordData(original.id(), original.namespace(), workspace,
                "preference", "", null, 0.8, original.createdAt(), original.updatedAt());
        assertThrows(Exception.class, () -> store.saveWithPending(changed, workspace, "new", "hello"));
        assertEquals("fact", store.find(original.id()).memoryType());
        assertEquals(1, store.pending(workspace).size());

        var restarted = new MariaDbMemoryStore(url, user, password);
        assertEquals(operation.operationId(), restarted.pending(workspace).get(0).operationId());
        restarted.acknowledge(operation.operationId());
        restarted.saveWithPending(changed, workspace, "new", "hello");
        assertEquals("preference", restarted.find(original.id()).memoryType());
        restarted.acknowledge(restarted.pending(workspace).get(0).operationId());
        restarted.deleteWithPending(changed, workspace, "new");
        assertNull(restarted.find(original.id()));
        assertEquals("delete", restarted.pending(workspace).get(0).action());
        restarted.acknowledge(restarted.pending(workspace).get(0).operationId());
    }

    @Test
    void recoveryUsesDatabaseWorkspaceLockAndReplaysAfterRestart() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        String user = System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root");
        String password = System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", "");
        SecurityContext.set(new Principal("alice", "recovery-tenant", Set.of()));
        var workspaces = new io.github.git13166956007.aster.workspace.WorkspaceRegistry(
                new io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        String workspace = workspaces.active().id();
        var files = new WorkspaceMemoryDocument(workspaces);
        var store = new MariaDbMemoryStore(url, user, password);
        var saved = store.saveWithPending(new MemoryRecordData(0, "recovery-tenant::conversation", workspace,
                "fact", "", null, 0.8, null, null), workspace, "survives restart", "");
        var restartedStore = new MariaDbMemoryStore(url, user, password);
        new MemorySyncOutbox(files, restartedStore).replay(workspace);
        assertEquals("survives restart", files.contentForMemoryId(workspace, saved.id()));
        assertTrue(restartedStore.pending(workspace).isEmpty());
        restartedStore.delete(saved.id());
    }

    @Test
    void separateManagersSerializeConcurrentUpdates() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        String user = System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root");
        String password = System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", "");
        var principal = new Principal("alice", "concurrency-tenant", Set.of());
        SecurityContext.set(principal);
        var workspaces = new io.github.git13166956007.aster.workspace.WorkspaceRegistry(
                new io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        String workspace = workspaces.active().id();
        var files = new WorkspaceMemoryDocument(workspaces);
        var store = new MariaDbMemoryStore(url, user, password);
        var first = new MemoryManager(store, new tools.jackson.databind.ObjectMapper(), files, workspaces,
                null, new MemorySyncOutbox(files, store));
        var secondStore = new MariaDbMemoryStore(url, user, password);
        var second = new MemoryManager(secondStore, new tools.jackson.databind.ObjectMapper(), files, workspaces,
                null, new MemorySyncOutbox(files, secondStore));
        var saved = first.save("conversation", workspace, "fact", "initial", null, 0.8);
        var start = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var tasks = java.util.List.of(first, second).stream().map(manager -> executor.submit(() -> {
                SecurityContext.set(principal);
                try {
                    start.await();
                    for (int i = 0; i < 8; i++) {
                        String value = Thread.currentThread().getName() + "-" + i;
                        assertEquals(value, manager.update(saved.id(), null, value, null, null).content());
                    }
                } finally { SecurityContext.clear(); }
                return null;
            })).toList();
            start.countDown();
            for (var task : tasks) task.get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(store.pending(workspace).isEmpty());
        } finally {
            executor.shutdownNow();
            first.delete(saved.id());
        }
    }

    @Test
    void concurrentDocumentEditsRejectAStaleVersionAcrossInstances() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        String user = System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root");
        String password = System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", "");
        var principal = new Principal("alice", "document-concurrency-tenant", Set.of());
        SecurityContext.set(principal);
        var workspaces = new io.github.git13166956007.aster.workspace.WorkspaceRegistry(
                new io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        String workspace = workspaces.active().id();
        var firstFile = new WorkspaceMemoryDocument(workspaces);
        var secondFile = new WorkspaceMemoryDocument(workspaces);
        var firstStore = new MariaDbMemoryStore(url, user, password);
        var secondStore = new MariaDbMemoryStore(url, user, password);
        var first = new MemoryManager(firstStore, new tools.jackson.databind.ObjectMapper(), firstFile, workspaces,
                null, new MemorySyncOutbox(firstFile, firstStore));
        var second = new MemoryManager(secondStore, new tools.jackson.databind.ObjectMapper(), secondFile, workspaces,
                null, new MemorySyncOutbox(secondFile, secondStore));
        String version = firstFile.read(workspace, 0, 10).version();
        var start = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var tasks = java.util.stream.IntStream.range(0, 2).mapToObj(i -> executor.submit(() -> {
                SecurityContext.set(principal);
                try {
                    start.await();
                    var manager = i == 0 ? first : second;
                    var file = i == 0 ? firstFile : secondFile;
                    try {
                        manager.editWorkspaceDocument(workspace, () -> file.write(workspace, version, "value-" + i));
                        return true;
                    } catch (IllegalArgumentException conflict) {
                        assertTrue(conflict.getMessage().startsWith("MEMORY.md changed"));
                        return false;
                    }
                } finally { SecurityContext.clear(); }
            })).toList();
            start.countDown();
            int successes = 0;
            for (var task : tasks) if (task.get(30, java.util.concurrent.TimeUnit.SECONDS)) successes++;
            assertEquals(1, successes);
        } finally { executor.shutdownNow(); }
    }
}

package io.github.git13166956007.aster.run;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.context.MariaDbConversationStore;
import io.github.git13166956007.aster.event.MariaDbEventJournal;
import io.github.git13166956007.aster.maintenance.RetentionService;
import io.github.git13166956007.aster.memory.MariaDbMemoryStore;
import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class MariaDbRunRetentionConcurrencyTest {
    @AfterEach void clear() { SecurityContext.clear(); }

    @Test
    void activeRunAndRetentionSerializeThroughConversationLock() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank());
        String user = System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root");
        String password = System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", "");
        var principal = new Principal("alice", "run-retention-test", Set.of());
        SecurityContext.set(principal);
        var conversations = new MariaDbConversationStore(url, user, password);
        var runs = new MariaDbRunStore(url, user, password);
        new MariaDbMemoryStore(url, user, password);
        new MariaDbEventJournal(url, user, password, new ObjectMapper());
        String id = conversations.open(null, "old", "workspace");
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.prepareStatement("UPDATE aster_conversation SET updated_at=DATE_SUB(NOW(), INTERVAL 3 DAY) WHERE id=?")) {
            statement.setString(1, id);
            statement.executeUpdate();
        }
        RunData run = new RunData(UUID.randomUUID().toString(), principal.tenantId(), null, RunKind.CHAT,
                RunStatus.RUNNING, id, null, null, null, null, "workspace", "alice", Instant.now(), null, null, null);
        var executor = Executors.newSingleThreadExecutor();
        try (var lockConnection = DriverManager.getConnection(url, user, password)) {
            lockConnection.setAutoCommit(false);
            try (var lock = lockConnection.prepareStatement("SELECT id FROM aster_conversation WHERE id=? FOR UPDATE")) {
                lock.setString(1, id);
                try (var rows = lock.executeQuery()) { assertTrue(rows.next()); }
            }
            var pending = executor.submit(() -> {
                SecurityContext.set(principal);
                try { runs.createRun(run); } finally { SecurityContext.clear(); }
                return null;
            });
            assertThrows(java.util.concurrent.TimeoutException.class, () -> pending.get(300, TimeUnit.MILLISECONDS));
            lockConnection.commit();
            pending.get(10, TimeUnit.SECONDS);
        } finally { executor.shutdownNow(); }
        var retention = new RetentionService(url, user, password);
        retention.cleanup(principal.tenantId(), Duration.ofDays(1), Duration.ofDays(1), Duration.ofDays(1));
        assertTrue(conversations.sourceExists(id));
        assertTrue(runs.listRuns().stream().anyMatch(item -> item.id().equals(run.id())));
    }

    @Test
    void upsertCannotModifyAnotherTenantsRun() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank());
        var store = new MariaDbRunStore(url, System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""));
        String id = UUID.randomUUID().toString();
        var initial = new RunData(id, "run-owner-a", null, RunKind.CHAT, RunStatus.RUNNING,
                null, null, null, null, null, Instant.now(), null, null, "original");
        SecurityContext.set(new Principal("alice", "run-owner-a", Set.of()));
        store.createRun(initial);
        SecurityContext.set(new Principal("bob", "run-owner-b", Set.of()));
        var attempted = new RunData(id, "run-owner-b", null, RunKind.CHAT, RunStatus.FAILED,
                null, null, null, null, null, Instant.now(), Instant.now(), "tampered", "tampered");
        assertThrows(java.sql.SQLException.class, () -> store.saveRun(attempted));
        assertTrue(store.listRuns().isEmpty());
        SecurityContext.set(new Principal("alice", "run-owner-a", Set.of()));
        var saved = store.listRuns().stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow();
        assertEquals("original", saved.output());
        assertEquals(RunStatus.RUNNING, saved.status());
    }

    @Test
    void cleanupBlocksRunCreationAndRetiredConversationStaysClosed() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank());
        String user = System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root");
        String password = System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", "");
        var principal = new Principal("alice", "cleanup-first-test", Set.of());
        SecurityContext.set(principal);
        var conversations = new MariaDbConversationStore(url, user, password);
        var runs = new MariaDbRunStore(url, user, password);
        String id = conversations.open(null, "old", "workspace");
        RunData run = new RunData(UUID.randomUUID().toString(), principal.tenantId(), null, RunKind.CHAT,
                RunStatus.RUNNING, id, null, null, null, null, "workspace", "alice", Instant.now(), null, null, null);
        var executor = Executors.newSingleThreadExecutor();
        try (var connection = DriverManager.getConnection(url, user, password)) {
            connection.setAutoCommit(false);
            try (var update = connection.prepareStatement("UPDATE aster_conversation SET retired=1 WHERE id=?")) {
                update.setString(1, id);
                assertEquals(1, update.executeUpdate());
            }
            var future = executor.submit(() -> {
                SecurityContext.set(principal);
                try { runs.createRun(run); } finally { SecurityContext.clear(); }
                return null;
            });
            assertThrows(java.util.concurrent.TimeoutException.class, () -> future.get(300, TimeUnit.MILLISECONDS));
            connection.commit();
            var failure = assertThrows(java.util.concurrent.ExecutionException.class, () -> future.get(10, TimeUnit.SECONDS));
            assertInstanceOf(java.sql.SQLException.class, failure.getCause());
        } finally { executor.shutdownNow(); }
        assertFalse(conversations.sourceExists(id));
        assertTrue(runs.listRuns().stream().noneMatch(item -> item.id().equals(run.id())));
    }
}

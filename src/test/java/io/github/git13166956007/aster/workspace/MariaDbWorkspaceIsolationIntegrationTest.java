package io.github.git13166956007.aster.workspace;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MariaDbWorkspaceIsolationIntegrationTest {
    @TempDir Path root;

    @AfterEach void clear() { SecurityContext.clear(); }

    private MariaDbWorkspaceStore store() {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank());
        return new MariaDbWorkspaceStore(url, System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""));
    }

    @Test void distinctUsersProvisionIndependentlyAndRestartPreservesTheirWorkspaces() {
        var store = store();
        String tenant = "workspace-" + UUID.randomUUID();
        var registry = new WorkspaceRegistry(store, root.resolve("legacy").toString(), 10000, 10000,
                true, 60, 10000, Set.of(), root.resolve("managed").toString());
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        var alice = registry.active();
        SecurityContext.set(new Principal("bob", tenant, Set.of()));
        var bob = registry.active();
        assertNotEquals(alice.id(), bob.id());
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        var restarted = new WorkspaceRegistry(store, root.resolve("legacy").toString(), 10000, 10000,
                true, 60, 10000, Set.of(), root.resolve("managed").toString());
        assertEquals(alice.id(), restarted.active().id());
        assertThrows(IllegalArgumentException.class, () -> restarted.requireAccessible(bob.id()));
    }

    @Test void conflictingNameDoesNotOverwriteExistingWorkspaceAndDeleteClearsMembers() throws Exception {
        var store = store();
        String tenant = "workspace-" + UUID.randomUUID();
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        String id = UUID.randomUUID().toString();
        var original = profile(id, tenant, "shared name", "/original");
        store.create(original);
        store.saveMember(new WorkspaceMember(id, "bob", "member"));
        store.saveSelectedWorkspace(tenant, "bob", id);
        assertThrows(SQLException.class, () -> store.create(profile(UUID.randomUUID().toString(), tenant,
                "shared name", "/replacement")));
        assertEquals("/original", store.list().get(0).directory());
        store.delete(id);
        store.create(original);
        assertTrue(store.members(id).isEmpty());
        assertNull(store.selectedWorkspace(tenant, "bob"));
    }

    @Test void sharedWorkspaceSelectionIsPerUser() throws Exception {
        var store = store();
        String tenant = "workspace-" + UUID.randomUUID();
        var registry = new WorkspaceRegistry(store, root.resolve("legacy").toString(), 10000, 10000,
                true, 60, 10000, Set.of(), root.resolve("managed").toString());
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        var shared = registry.active();
        store.saveMember(new WorkspaceMember(shared.id(), "bob", "member"));
        SecurityContext.set(new Principal("bob", tenant, Set.of()));
        registry.active();
        registry.activate(shared.id());
        assertTrue(registry.active().active());
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        registry.activate(shared.id());
        SecurityContext.set(new Principal("bob", tenant, Set.of()));
        assertEquals(shared.id(), registry.active().id());
        assertTrue(registry.active().active());
    }

    @Test void reprovisionAfterDeletionUsesNewLifecycleAndDirectory() throws Exception {
        var store = store();
        String tenant = "workspace-" + UUID.randomUUID();
        var registry = new WorkspaceRegistry(store, root.resolve("legacy").toString(), 10000, 10000,
                true, 60, 10000, Set.of(), root.resolve("managed").toString());
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        var old = registry.active();
        store.saveMember(new WorkspaceMember(old.id(), "bob", "member"));
        assertTrue(registry.delete(old.id()));
        var replacement = registry.active();
        assertNotEquals(old.id(), replacement.id());
        assertNotEquals(old.directory(), replacement.directory());
        assertTrue(store.members(replacement.id()).stream().noneMatch(member -> member.userId().equals("bob")));
        assertThrows(IllegalArgumentException.class, () -> registry.requireAccessible(old.id()));
    }

    @Test void concurrentDifferentTenantsCannotOverwriteSameWorkspaceId() throws Exception {
        var store = store();
        String id = UUID.randomUUID().toString();
        String tenantA = "workspace-a-" + UUID.randomUUID();
        String tenantB = "workspace-b-" + UUID.randomUUID();
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> saveAfterSignal(store, start, id, tenantA, "/a"));
            var second = executor.submit(() -> saveAfterSignal(store, start, id, tenantB, "/b"));
            start.countDown();
            boolean savedA = first.get(15, TimeUnit.SECONDS);
            boolean savedB = second.get(15, TimeUnit.SECONDS);
            assertNotEquals(savedA, savedB);
            SecurityContext.set(new Principal("alice", savedA ? tenantA : tenantB, Set.of()));
            assertEquals(savedA ? "/a" : "/b", store.list().get(0).directory());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test void staleUpdateCannotRecreateDeletedWorkspace() throws Exception {
        var store = store();
        String tenant = "workspace-" + UUID.randomUUID();
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        var profile = profile(UUID.randomUUID().toString(), tenant, "name", "/original");
        store.create(profile);
        assertThrows(SQLException.class, () -> store.create(profile));
        store.delete(profile.id());
        assertThrows(SQLException.class, () -> store.update(profile));
        assertTrue(store.list().isEmpty());
    }

    private boolean saveAfterSignal(MariaDbWorkspaceStore store, CountDownLatch start, String id,
                                    String tenant, String directory) throws InterruptedException {
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        try {
            start.await();
            store.create(profile(id, tenant, "name", directory));
            return true;
        } catch (SQLException expected) {
            return false;
        } finally {
            SecurityContext.clear();
        }
    }

    private WorkspaceProfileData profile(String id, String tenant, String name, String directory) {
        return new WorkspaceProfileData(id, name, directory, true, false, true, 10000, 10000,
                60, 10000, Set.of(), tenant, "alice", "personal", null, null);
    }
}

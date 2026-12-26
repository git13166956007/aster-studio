package io.github.git13166956007.aster.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import io.github.git13166956007.aster.memory.WorkspaceMemoryDocument;
import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManagedWorkspaceProvisioningTest {
    @TempDir
    Path root;

    @AfterEach
    void clearPrincipal() {
        SecurityContext.clear();
    }

    @Test
    void eachAuthenticatedUserGetsAnIdempotentPersonalWorkspaceUnderTheManagedRoot() throws Exception {
        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(),
                root.resolve("legacy").toString(), 1_000_000, 1_000_000, true, 60, 1_000_000,
                Set.of(), root.resolve("managed").toString());

        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceProfile first = registry.active();
        WorkspaceProfile again = registry.active();
        assertEquals(first.id(), again.id());
        assertEquals("alice", first.ownerUserId());
        assertEquals(true, first.directory().startsWith(root.resolve("managed").toRealPath().toString()));

        SecurityContext.set(new Principal("bob", "acme", Set.of()));
        WorkspaceProfile bob = registry.active();
        assertEquals("bob", bob.ownerUserId());
        assertThrows(IllegalArgumentException.class,
                () -> new WorkspaceMemoryDocument(registry).read(first.id(), 0, 10));
    }

    @Test
    void tenantAndUserSeparatorsCannotCollide() {
        var store = new InMemoryWorkspaceStore();
        var registry = new WorkspaceRegistry(store, root.resolve("legacy").toString(),
                10000, 10000, true, 60, 10000, Set.of(), root.resolve("managed").toString());
        SecurityContext.set(new Principal("c", "a:b", Set.of()));
        var first = registry.active();
        SecurityContext.set(new Principal("b:c", "a", Set.of()));
        var second = registry.active();
        assertNotEquals(first.id(), second.id());
        SecurityContext.set(new Principal("c", "a:b", Set.of()));
        assertEquals(first.id(), registry.active().id());
    }

    @Test
    void disabledPersonalWorkspaceCannotBeUsedOrProvisionedAsActive() throws Exception {
        var registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.resolve("legacy").toString(),
                10000, 10000, true, 60, 10000, Set.of(), root.resolve("managed").toString());
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        var personal = registry.active();
        registry.update(personal.id(), new tools.jackson.databind.ObjectMapper().readTree("{\"enabled\":false}"));
        assertThrows(IllegalArgumentException.class, () -> registry.requireAccessible(personal.id()));
        assertThrows(IllegalStateException.class, registry::active);
    }
}

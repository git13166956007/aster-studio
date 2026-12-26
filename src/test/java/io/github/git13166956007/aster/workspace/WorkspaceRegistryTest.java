package io.github.git13166956007.aster.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Set;
import io.github.git13166956007.aster.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class WorkspaceRegistryTest {
    @TempDir
    Path root;

    @AfterEach
    void clearPrincipal() {
        io.github.git13166956007.aster.security.SecurityContext.clear();
    }

    @Test
    void seedsAndSwitchesActiveWorkspace() {
        InMemoryWorkspaceStore store = new InMemoryWorkspaceStore();
        WorkspaceRegistry registry = new WorkspaceRegistry(store, root.toString(), 1000, 2000,
                false, 60, 3000, Set.of("git"));

        assertEquals("default", registry.active().id());
        WorkspaceProfile second = registry.create("Scratch", root.resolve("scratch").toString(),
                true, true, true, 10_000L, 20_000L, 90, 30_000L, Set.of("npm"));

        assertEquals(second.id(), registry.active().id());
        assertFalse(registry.find("default").active());
        assertTrue(registry.find(second.id()).writeEnabled());
        assertEquals(Set.of("npm"), registry.find(second.id()).allowedCommands());
        assertFalse(registry.addMember(second.id(), "viewer", "viewer").canWrite());
    }

    @Test
    void disablingActiveWorkspaceSelectsAnotherEnabledWorkspace() throws Exception {
        InMemoryWorkspaceStore store = new InMemoryWorkspaceStore();
        WorkspaceRegistry registry = new WorkspaceRegistry(store, root.toString(), 1000, 2000,
                false, 60, 3000, Set.of());
        WorkspaceProfile second = registry.create("Scratch", root.resolve("scratch").toString(),
                true, true, false, null, null, null, null, Set.of());

        registry.update(second.id(), new ObjectMapper().readTree("{\"enabled\":false}"));

        assertEquals("default", registry.active().id());
        assertFalse(registry.find(second.id()).active());
        assertFalse(registry.find(second.id()).enabled());
    }

    @Test
    void rejectsUnsafeAllowlistedCommands() {
        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1000, 2000, false, 60, 3000, Set.of());
        assertThrows(IllegalArgumentException.class, () -> registry.create("Unsafe", root.toString(),
                true, false, false, null, null, null, null, Set.of("sh -c")));
    }

    @Test
    void selectionIsStoredPerTenantAndUserAndDoesNotLeakBetweenMembers() {
        InMemoryWorkspaceStore store = new InMemoryWorkspaceStore();
        SecurityContext.set(new io.github.git13166956007.aster.security.Principal(
                "alice", "acme", Set.of()));
        WorkspaceRegistry registry = new WorkspaceRegistry(store, root.toString(),
                1000, 2000, true, 60, 3000, Set.of());
        WorkspaceProfile second = registry.create("Second", root.resolve("second").toString(),
                true, true, true, null, null, null, null, Set.of(), "personal");
        registry.activate(second.id());
        assertEquals(second.id(), store.selectedWorkspace("acme", "alice"));
        assertEquals(null, store.selectedWorkspace("acme", "bob"));
        io.github.git13166956007.aster.security.SecurityContext.clear();
    }

    @Test
    void staleUpdateCannotRecreateWorkspaceDeletedAfterAuthorization() throws Exception {
        InMemoryWorkspaceStore underlying = new InMemoryWorkspaceStore();
        String[] target = new String[1];
        WorkspaceStore racing = (WorkspaceStore) Proxy.newProxyInstance(
                WorkspaceStore.class.getClassLoader(), new Class<?>[]{WorkspaceStore.class}, (proxy, method, args) -> {
                    if ("update".equals(method.getName()) && target[0] != null
                            && target[0].equals(((WorkspaceProfileData) args[0]).id())) {
                        underlying.delete(target[0]);
                    }
                    try {
                        return method.invoke(underlying, args);
                    } catch (InvocationTargetException exception) {
                        throw exception.getCause();
                    }
                });
        WorkspaceRegistry registry = new WorkspaceRegistry(racing, root.toString(), 1000, 2000,
                false, 60, 3000, Set.of());
        WorkspaceProfile workspace = registry.create("Deleted concurrently", root.resolve("target").toString(),
                true, false, false, null, null, null, null, Set.of());
        target[0] = workspace.id();

        assertThrows(IllegalStateException.class,
                () -> registry.update(workspace.id(), new ObjectMapper().readTree("{\"name\":\"stale\"}")));
        assertFalse(underlying.list().stream().anyMatch(profile -> profile.id().equals(workspace.id())));
    }
}

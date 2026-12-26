package io.github.git13166956007.aster.context;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConversationUserIsolationTest {
    @TempDir Path tempDir;

    @AfterEach
    void cleanup() {
        SecurityContext.clear();
    }

    @Test
    void privateConversationIsHiddenFromOtherUsersInSameWorkspaceAndTenant() throws Exception {
        WorkspaceRegistry workspaces = new WorkspaceRegistry(
                new InMemoryWorkspaceStore(), tempDir.toString(),
                100000L, 100000L, true, 30, 100000L, Set.of());
        InMemoryConversationStore store = new InMemoryConversationStore();
        ContextManager manager = new ContextManager(store, 20, 10000, 4000, workspaces);

        SecurityContext.set(new Principal("alice", "acme", Set.of("user")));
        String wsId = workspaces.create("shared-ws", tempDir.toString(),
                true, true, true, 100000L, 100000L, 30, 100000L, Set.of()).id();
        workspaces.addMember(wsId, "bob", "member");
        String convId = manager.createInWorkspace(wsId, "Alice private chat", "PRIVATE");
        assertEquals(1, manager.conversations(50).size());

        // Bob is in the same tenant & workspace but cannot see or change Alice's PRIVATE chat.
        SecurityContext.set(new Principal("bob", "acme", Set.of("user")));
        assertEquals(0, manager.conversations(50).size());
        assertThrows(IllegalArgumentException.class, () -> manager.assertAccessible(convId));
        assertThrows(IllegalArgumentException.class, () -> manager.updateVisibility(convId, "TENANT"));

        // Alice promotes visibility to WORKSPACE -> Bob can now see it, still cannot mutate visibility.
        SecurityContext.set(new Principal("alice", "acme", Set.of("user")));
        ConversationInfo updated = manager.updateVisibility(convId, "WORKSPACE");
        assertEquals("WORKSPACE", updated.visibility());

        SecurityContext.set(new Principal("bob", "acme", Set.of("user")));
        assertEquals(1, manager.conversations(50).size());
        assertDoesNotThrow(() -> manager.assertAccessible(convId));
        assertThrows(SecurityException.class, () -> manager.updateVisibility(convId, "PRIVATE"));

        // Tenant admin can access and change visibility.
        SecurityContext.set(new Principal("tadmin", "acme", Set.of("tenant_admin")));
        assertEquals(1, manager.conversations(50).size());
        assertEquals("TENANT", manager.updateVisibility(convId, "TENANT").visibility());

        // Different tenant cannot see it even when visibility=TENANT.
        SecurityContext.set(new Principal("charlie", "other-tenant", Set.of("user")));
        assertEquals(0, manager.conversations(50).size());
    }
}

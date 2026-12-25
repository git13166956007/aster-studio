package io.github.git13166956007.aster.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceMembershipTest {
    @TempDir
    Path root;

    @AfterEach
    void clearSecurityContext() {
        SecurityContext.clear();
    }

    @Test
    void usersHaveIndependentWorkspaceListsAndSelections() throws Exception {
        InMemoryWorkspaceStore store = new InMemoryWorkspaceStore();
        WorkspaceRegistry registry = new WorkspaceRegistry(store, root.resolve("default").toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceProfile aliceWorkspace = registry.create("Alice project", root.resolve("alice").toString(),
                true, true, true, null, null, null, null, Set.of(), "personal");
        registry.addMember(aliceWorkspace.id(), "shared-user", "viewer");
        SecurityContext.set(new Principal("bob", "acme", Set.of()));
        WorkspaceProfile bobWorkspace = registry.create("Bob project", root.resolve("bob").toString(),
                true, true, true, null, null, null, null, Set.of(), "personal");

        long bobVisible = registry.list().stream().filter(profile ->
                profile.id().equals(bobWorkspace.id()) || profile.ownerUserId().equals("bob")).count();
        assertEquals(1, bobVisible, registry.list().toString());
        assertNull(registry.find(aliceWorkspace.id()));
        assertEquals(bobWorkspace.id(), registry.active().id());
        assertTrue(registry.list().stream().anyMatch(profile -> profile.id().equals(bobWorkspace.id())));
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        assertEquals(aliceWorkspace.id(), registry.active().id());
        assertNotNull(registry.find(aliceWorkspace.id()));
        assertEquals("owner", registry.membership(aliceWorkspace.id()).role());
        WorkspaceMember shared = registry.members(aliceWorkspace.id()).stream()
                .filter(member -> member.userId().equals("shared-user")).findFirst().orElseThrow();
        assertEquals("viewer", shared.role());
        SecurityContext.set(new Principal("shared-user", "acme", Set.of()));
        assertEquals("viewer", registry.membership(aliceWorkspace.id()).role());
        assertThrows(IllegalArgumentException.class,
                () -> new io.github.git13166956007.aster.memory.WorkspaceMemoryDocument(registry)
                        .write(aliceWorkspace.id(), null, "- should not write"));
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        assertThrows(IllegalArgumentException.class,
                () -> registry.removeMember(aliceWorkspace.id(), "alice"));
    }

    @Test
    void differentTenantsNeverShareWorkspaceVisibility() throws Exception {
        InMemoryWorkspaceStore store = new InMemoryWorkspaceStore();
        WorkspaceRegistry registry = new WorkspaceRegistry(store, root.resolve("default").toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceProfile acme = registry.create("Project", root.resolve("acme").toString(),
                true, true, true, null, null, null, null, Set.of(), "personal");

        SecurityContext.set(new Principal("alice", "other", Set.of()));
        assertNull(registry.find(acme.id()));
        assertThrows(IllegalArgumentException.class, () -> registry.requireAccessible(acme.id()));
    }

    @Test
    void newConversationUsesExplicitWorkspaceAndExistingConversationKeepsItsBinding() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        var registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.resolve("default").toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        var first = registry.create("First", root.resolve("first").toString(),
                true, true, true, null, null, null, null, Set.of(), "personal");
        var second = registry.create("Second", root.resolve("second").toString(),
                true, true, true, null, null, null, null, Set.of(), "personal");
        registry.activate(second.id());
        var contexts = new io.github.git13166956007.aster.context.ContextManager(
                new io.github.git13166956007.aster.context.InMemoryConversationStore(), 20, 1000, 500, registry);
        String conversation = contexts.createInWorkspace(first.id(), "新会话");
        assertEquals(first.id(), contexts.workspaceId(conversation));
        assertEquals(second.id(), registry.active().id());
        assertEquals(conversation, contexts.open(conversation, "first message"));
        assertEquals(first.id(), contexts.workspaceId(conversation));
        contexts.append(conversation, io.github.git13166956007.aster.agent.ChatMessage.user("项目的第一个问题"));
        assertEquals("项目的第一个问题", contexts.conversations(20).stream()
                .filter(item -> item.id().equals(conversation)).findFirst().orElseThrow().title());
        SecurityContext.set(new Principal("bob", "acme", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> contexts.createInWorkspace(first.id(), "foreign"));
        assertThrows(IllegalArgumentException.class, () -> contexts.open(conversation, "foreign"));
        SecurityContext.set(new Principal("alice", "other", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> contexts.createInWorkspace(first.id(), "foreign tenant"));
        assertThrows(IllegalArgumentException.class, () -> contexts.replay(conversation));
    }
}

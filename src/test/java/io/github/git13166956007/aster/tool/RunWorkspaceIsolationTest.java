package io.github.git13166956007.aster.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunWorkspaceIsolationTest {
    @TempDir
    Path root;

    @AfterEach
    void clear() {
        SecurityContext.clear();
        ToolExecutionContext.clear();
    }

    @Test
    void toolContextWorkspaceWinsAfterUserSwitchesActiveWorkspace() {
        SecurityContext.set(new Principal("alice", "acme", Set.of("admin")));
        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(),
                root.resolve("default").toString(), 1_000_000, 1_000_000, true, 60,
                1_000_000, Set.of(), root.resolve("managed").toString());
        var first = registry.create("First", null, true, true, true,
                null, null, null, null, Set.of(), "personal");
        var second = registry.create("Second", null, true, true, true,
                null, null, null, null, Set.of(), "personal");
        registry.activate(first.id());

        ToolExecutionContext.set(new ToolExecutionContext.Context(
                "run-1", null, "agent", "execution", first.id()));
        registry.activate(second.id());

        assertEquals(first.id(), registry.current().id());
    }
}

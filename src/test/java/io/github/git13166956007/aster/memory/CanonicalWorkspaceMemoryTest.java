package io.github.git13166956007.aster.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.List;
import java.util.ArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CanonicalWorkspaceMemoryTest {
    @TempDir
    Path root;

    @AfterEach
    void clear() {
        SecurityContext.clear();
    }

    @Test
    void markdownIsAuthoritativeWhileDatabaseKeepsMetadata() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(),
                root.resolve("default").toString(), 1_000_000, 1_000_000, true, 60,
                1_000_000, Set.of());
        WorkspaceProfile workspace = workspaces.active();
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        WorkspaceMemoryDocument files = new WorkspaceMemoryDocument(workspaces);
        MemoryManager manager = new MemoryManager(store, new tools.jackson.databind.ObjectMapper(),
                files, workspaces);

        MemoryRecord saved = manager.save("conversation", workspace.id(), "preference",
                "Prefer concise answers", null, 0.9);
        assertTrue(Files.readString(Path.of(workspace.directory()).resolve("MEMORY.md"))
                .contains("Prefer concise answers"));
        assertTrue(store.find(saved.id()).content().isEmpty());

        MemoryRecord changed = manager.update(saved.id(), "preference",
                "Prefer concise answers with evidence", null, 0.9);
        assertEquals("Prefer concise answers with evidence", changed.content());
        String markdown = Files.readString(Path.of(workspace.directory()).resolve("MEMORY.md"));
        assertEquals(1, markdown.lines().filter(line -> line.contains("Prefer concise answers with evidence")).count());
        assertFalse(markdown.contains("Prefer concise answers <!--") && markdown.contains("<!-- aster:memory:id=1 confidence"));
        assertFalse(markdown.lines().anyMatch(line -> line.equals("- Prefer concise answers")), markdown);
        assertTrue(markdown.contains("Prefer concise answers with evidence"));

        manager.delete(saved.id());
        assertFalse(Files.readString(Path.of(workspace.directory()).resolve("MEMORY.md"))
                .contains("Prefer concise answers with evidence"));
    }

    @Test
    void manualEditWithStableMarkerSurvivesUpdateAndDelete() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(),
                root.resolve("manual-default").toString(), 1_000_000, 1_000_000, true, 60,
                1_000_000, Set.of());
        WorkspaceProfile workspace = workspaces.active();
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        WorkspaceMemoryDocument files = new WorkspaceMemoryDocument(workspaces);
        MemoryManager manager = new MemoryManager(store, new tools.jackson.databind.ObjectMapper(),
                files, workspaces);
        MemoryRecord saved = manager.save("conversation", workspace.id(), "fact",
                "original fact", null, 0.5);
        Path file = Path.of(workspace.directory()).resolve("MEMORY.md");
        Files.writeString(file, Files.readString(file).replace("original fact", "human edited fact"));
        assertEquals("human edited fact", manager.list("conversation", workspace.id(), 10).get(0).content());
        manager.update(saved.id(), "fact", "updated fact", null, 0.6);
        manager.delete(saved.id());
        assertFalse(Files.readString(file).contains("human edited fact"));
    }

    @Test
    void outboxReplaysAnUnappliedUpdateButPreservesNewerHumanEdits() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(),
                root.resolve("replay-default").toString(), 1_000_000, 1_000_000, true, 60,
                1_000_000, Set.of());
        WorkspaceProfile workspace = workspaces.active();
        WorkspaceMemoryDocument files = new WorkspaceMemoryDocument(workspaces);
        files.appendIndexed(workspace.id(), 42, "before", 0.8, java.time.Instant.now());
        new MemorySyncOutbox(files).write(workspace.id(), 42, "after", 0.8,
                java.time.Instant.parse("2026-01-01T00:00:00Z"), "before");
        new MemorySyncOutbox(files).replay(workspace.id());
        assertEquals("after", files.contentForMemoryId(workspace.id(), 42));

        new MemorySyncOutbox(files).write(workspace.id(), 42, "stale update", 0.8,
                java.time.Instant.now(), "after");
        files.replaceEntryById(workspace.id(), 42, "human edit", 0.8, java.time.Instant.now());
        new MemorySyncOutbox(files).replay(workspace.id());
        assertEquals("human edit", files.contentForMemoryId(workspace.id(), 42));
        assertFalse(Files.exists(files.outboxPath(workspace.id())));
    }

    @Test
    void outboxFinishesDeletingMetadataAfterAInterruptedFileDelete() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(),
                root.resolve("delete-recovery").toString(), 1_000_000, 1_000_000, true, 60,
                1_000_000, Set.of());
        WorkspaceProfile workspace = workspaces.active();
        WorkspaceMemoryDocument files = new WorkspaceMemoryDocument(workspaces);
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        MemoryManager manager = new MemoryManager(store, new tools.jackson.databind.ObjectMapper(), files, workspaces);
        MemoryRecord saved = manager.save("conversation", workspace.id(), "fact", "delete me", null, 0.8);
        new MemorySyncOutbox(files, store).delete(workspace.id(), saved.id());
        files.removeEntryById(workspace.id(), saved.id());
        new MemorySyncOutbox(files, store).replay(workspace.id());
        assertEquals(null, store.find(saved.id()));
        assertFalse(Files.exists(files.outboxPath(workspace.id())));
    }
}

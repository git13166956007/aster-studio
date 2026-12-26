package io.github.git13166956007.aster.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceMemoryDocumentTest {
    @TempDir
    Path root;

    @AfterEach
    void clearSecurityContext() {
        SecurityContext.clear();
    }

    @Test
    void writesOnlyInsideTheCurrentWorkspaceAndPagesALongDocument() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.resolve("default").toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        WorkspaceProfile workspace = registry.create("Project", root.resolve("project").toString(),
                true, true, true, null, null, null, null, Set.of(), "personal");
        WorkspaceMemoryDocument document = new WorkspaceMemoryDocument(registry);
        WorkspaceMemoryDocument.MemoryDocument first = document.append(workspace.id(), null,
                "## Preferences\n\n- use tests");
        assertEquals("MEMORY.md", first.path());
        assertTrue(Files.exists(Path.of(workspace.directory()).resolve("MEMORY.md")));
        assertTrue(first.content().contains("use tests"));

        document.write(workspace.id(), first.version(), "line1\nline2\nline3\nline4");
        WorkspaceMemoryDocument.MemoryDocument page = document.read(workspace.id(), 1, 2);
        assertEquals("line2\nline3", page.content());
        assertTrue(page.hasMore());
        assertFalse(page.version().isBlank());
        assertThrows(IllegalArgumentException.class,
                () -> document.readVersion(workspace.id(), first.version(), 0, 2));
    }

    @Test
    void characterEditingPreservesLongLinesAndRejectsStaleVersionsOrSplitSurrogates() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        var registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.resolve("characters").toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        var document = new WorkspaceMemoryDocument(registry);
        String id = registry.active().id();
        String value = "A".repeat(3999) + "😀" + "Z".repeat(5000);
        document.write(id, null, value);
        var first = document.readCharacters(id, null, 0, 4000);
        assertEquals(3999, first.nextOffset());
        var second = document.readCharacters(id, first.version(), first.nextOffset(), 4000);
        assertThrows(IllegalArgumentException.class,
                () -> document.replaceCharacters(id, first.version(), 4000, 4001, "x"));
        document.replaceCharacters(id, second.version(), second.offset(), second.nextOffset(), "edited");
        String expected = value.substring(0, second.offset()) + "edited" + value.substring(second.nextOffset());
        assertEquals(expected, Files.readString(Path.of(registry.active().directory()).resolve("MEMORY.md")));
        assertThrows(IllegalArgumentException.class,
                () -> document.replaceCharacters(id, first.version(), 0, 1, "x"));
    }

    @Test
    void pagesKeepCrLfTogetherAndRejectInvalidUtf8() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        var registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.resolve("crlf").toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        var document = new WorkspaceMemoryDocument(registry);
        String id = registry.active().id();
        document.write(id, null, "abc\r\nxyz");
        var page = document.readCharacters(id, null, 0, 4);
        assertEquals("abc", page.content());
        assertThrows(IllegalArgumentException.class,
                () -> document.replaceCharacters(id, page.version(), 0, 4, "bad"));
        Path file = Path.of(registry.active().directory()).resolve("MEMORY.md");
        byte[] invalid = {(byte) 0xff};
        Files.write(file, invalid);
        assertThrows(Exception.class, () -> document.readCharacters(id, null, 0, 10));
        org.junit.jupiter.api.Assertions.assertArrayEquals(invalid, Files.readAllBytes(file));
    }

    @Test
    void viewerCannotWriteMemoryAndFilterRejectsSecrets() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.resolve("default").toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        WorkspaceProfile workspace = registry.create("Shared", root.resolve("shared").toString(),
                true, true, true, null, null, null, null, Set.of(), "shared");
        registry.addMember(workspace.id(), "bob", "viewer");
        WorkspaceMemoryDocument document = new WorkspaceMemoryDocument(registry);
        SecurityContext.set(new Principal("bob", "acme", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> document.write(workspace.id(), null, "- nope"));
        assertFalse(WorkspaceMemoryPolicy.acceptable("API key: sk-abc1234567890"));
        assertTrue(WorkspaceMemoryPolicy.acceptable("Project uses Java 17 for the main runtime."));
    }

    @Test
    void memoryWritesRejectQuotaOverflowBeforeChangingExistingContent() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(),
                root.resolve("quota").toString(), 1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        WorkspaceProfile workspace = registry.active();
        WorkspaceMemoryDocument document = new WorkspaceMemoryDocument(registry);
        String oldLimit = System.getProperty("aster.workspace.max-total-bytes");
        try {
            System.setProperty("aster.workspace.max-total-bytes", "100");
            document.write(workspace.id(), null, "existing\n");
            assertThrows(IllegalStateException.class,
                    () -> document.append(workspace.id(), null, "x".repeat(150)));
            assertThrows(IllegalStateException.class,
                    () -> document.appendIndexed(workspace.id(), 1, "x".repeat(150), 0.8, null));
            assertThrows(IllegalStateException.class,
                    () -> document.write(workspace.id(), null, "x".repeat(150)));
            assertThrows(IllegalStateException.class,
                    () -> document.replaceRange(workspace.id(), null, 0, 1, "x".repeat(150)));
            assertEquals("existing", document.read(workspace.id(), 0, 10).content());
        } finally {
            if (oldLimit == null) System.clearProperty("aster.workspace.max-total-bytes");
            else System.setProperty("aster.workspace.max-total-bytes", oldLimit);
        }
    }

    @Test
    void memoryOperationsNeverFollowAWorkspaceSymlinkToAHostFile() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.resolve("sandbox").toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        WorkspaceProfile workspace = registry.active();
        Path secret = Files.writeString(root.resolve("host-secret.txt"), "host-private-data");
        Path memory = Path.of(workspace.directory()).resolve("MEMORY.md");
        Files.createSymbolicLink(memory, secret);
        WorkspaceMemoryDocument document = new WorkspaceMemoryDocument(registry);
        assertThrows(Exception.class, () -> document.read(workspace.id(), 0, 20));
        assertThrows(Exception.class, () -> document.append(workspace.id(), null, "appended"));
        assertThrows(Exception.class, () -> document.appendIndexed(workspace.id(), 5, "appended", 0.5, null));
        assertThrows(Exception.class, () -> document.write(workspace.id(), null, "overwrite"));
        assertThrows(Exception.class, () -> document.contentForMemoryId(workspace.id(), 5));
        assertEquals("host-private-data", Files.readString(secret));
        assertTrue(Files.isSymbolicLink(memory));
    }

    @Test
    void damagedBlockCannotDeleteOrOverwriteFollowingMemory() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.resolve("damaged").toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        WorkspaceProfile workspace = registry.active();
        WorkspaceMemoryDocument document = new WorkspaceMemoryDocument(registry);
        document.appendIndexed(workspace.id(), 1, "first", 0.5, null);
        document.appendIndexed(workspace.id(), 2, "second", 0.5, null);
        Path file = Path.of(workspace.directory()).resolve("MEMORY.md");
        String damaged = Files.readString(file).replace("<!-- /aster:memory:1 -->", "");
        Files.writeString(file, damaged);
        assertThrows(IllegalArgumentException.class, () -> document.contentForMemoryId(workspace.id(), 1));
        assertThrows(IllegalArgumentException.class, () -> document.removeEntryById(workspace.id(), 1));
        assertThrows(IllegalArgumentException.class,
                () -> document.replaceEntryById(workspace.id(), 1, "replacement", 0.5, null));
        assertEquals(damaged, Files.readString(file));
        assertTrue(Files.readString(file).contains("second"));
    }

    @Test
    void characterPagesCanReadOneVeryLongLineWithoutSplittingSurrogatePairs() throws Exception {
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        WorkspaceRegistry registry = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.resolve("characters").toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        String workspace = registry.active().id();
        WorkspaceMemoryDocument document = new WorkspaceMemoryDocument(registry);
        String original = "记忆😀".repeat(4000);
        document.write(workspace, null, original);
        StringBuilder recovered = new StringBuilder();
        int offset = 0;
        String version = null;
        do {
            var page = document.readCharacters(workspace, version, offset, 999);
            version = page.version();
            assertTrue(page.content().length() <= 1000);
            recovered.append(page.content());
            offset = page.nextOffset();
        } while (offset < original.length());
        assertEquals(original, recovered.toString());
        document.write(workspace, null, "changed");
        String staleVersion = version;
        assertThrows(IllegalArgumentException.class,
                () -> document.readCharacters(workspace, staleVersion, 0, 100));
    }
}

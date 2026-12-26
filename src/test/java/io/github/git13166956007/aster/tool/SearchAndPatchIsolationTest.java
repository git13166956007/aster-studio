package io.github.git13166956007.aster.tool;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class SearchAndPatchIsolationTest {
    @TempDir Path root;

    @Test
    void searchReportsSkippedFilesAndResultLimit() throws Exception {
        Files.writeString(root.resolve("large.txt"), "needle".repeat(50));
        Files.writeString(root.resolve("small.txt"), "needle\nneedle\n");
        var workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                32, 1_000_000, true, 60, 1_000_000, Set.of());
        var mapper = new ObjectMapper();
        var registry = new ToolRegistry();
        new SearchToolProvider(workspaces, mapper).register(registry);
        String skipped = registry.execute("workspace_search_content", mapper.readTree("{\"query\":\"absent\"}"));
        assertTrue(skipped.contains("partial search"), skipped);
        String limited = registry.execute("workspace_search_content", mapper.readTree("{\"query\":\"needle\",\"maxResults\":1}"));
        assertTrue(limited.contains("result limit reached"), limited);
    }

    @Test
    void atomicPatchKeepsOriginalWhenTheSourceChanged() throws Exception {
        Path target = root.resolve("source.txt");
        Files.writeString(target, "newer content\n");
        var workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        var provider = new WorkspaceToolProvider(workspaces, new ObjectMapper());
        var profile = workspaces.current();
        assertThrows(java.io.IOException.class, () -> provider.atomicReplace(profile, target,
                "old content\n".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "replacement\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertEquals("newer content\n", Files.readString(target));
        try (var entries = Files.list(root)) {
            assertFalse(entries.anyMatch(path -> path.getFileName().toString().startsWith(".aster-patch-")));
        }
    }

    @Test
    void patchPreservesLineEndingsAndRejectsNonUtf8() throws Exception {
        var workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        var mapper = new ObjectMapper();
        var registry = new ToolRegistry();
        new PatchToolProvider(workspaces, mapper).register(registry);
        Files.writeString(root.resolve("crlf.txt"), "first\r\nsecond");
        String result = registry.execute("workspace_patch", mapper.readTree(
                "{\"file\":\"crlf.txt\",\"hunks\":[{\"type\":\"replace\",\"context\":[\"second\"],\"content\":[\"updated\"]}]}"));
        assertTrue(result.startsWith("patched"), result);
        assertEquals("first\r\nupdated", Files.readString(root.resolve("crlf.txt")));
        byte[] binary = {(byte) 0xff, (byte) 0xfe};
        Files.write(root.resolve("binary.txt"), binary);
        result = registry.execute("workspace_patch", mapper.readTree(
                "{\"file\":\"binary.txt\",\"hunks\":[{\"type\":\"add\",\"content\":[\"x\"]}]}"));
        assertTrue(result.startsWith("error"), result);
        assertArrayEquals(binary, Files.readAllBytes(root.resolve("binary.txt")));
        Files.writeString(root.resolve("mixed.txt"), "first\r\nsecond\n");
        result = registry.execute("workspace_patch", mapper.readTree(
                "{\"file\":\"mixed.txt\",\"hunks\":[{\"type\":\"add\",\"content\":[\"x\"]}]}"));
        assertTrue(result.startsWith("error"), result);
        assertEquals("first\r\nsecond\n", Files.readString(root.resolve("mixed.txt")));
        Files.writeString(root.resolve("ending.txt"), "first\r\n");
        result = registry.execute("workspace_patch", mapper.readTree(
                "{\"file\":\"ending.txt\",\"hunks\":[{\"type\":\"add\",\"content\":[\"second\"]}]}"));
        assertTrue(result.startsWith("patched"), result);
        assertEquals("first\r\nsecond\r\n", Files.readString(root.resolve("ending.txt")));
        Files.writeString(root.resolve("delete.txt"), "first\nsecond\nthird\n");
        result = registry.execute("workspace_patch", mapper.readTree(
                "{\"file\":\"delete.txt\",\"hunks\":[{\"type\":\"delete\",\"context\":[\"first\"],\"content\":[\"x\",\"y\"]}]}"));
        assertTrue(result.startsWith("patched"), result);
        assertEquals("second\nthird\n", Files.readString(root.resolve("delete.txt")));
        result = registry.execute("workspace_patch", mapper.readTree(
                "{\"file\":\"delete.txt\",\"hunks\":[{\"type\":\"add\",\"content\":[\"x\\ny\"]}]}"));
        assertTrue(result.startsWith("error"), result);
        assertEquals("second\nthird\n", Files.readString(root.resolve("delete.txt")));
    }

    @Test
    void searchAndPatchCannotFollowAParentSymlink(@TempDir Path outside) throws Exception {
        Files.createDirectory(root.resolve("nested"));
        Files.writeString(root.resolve("nested/inside.txt"), "local needle\n");
        Files.writeString(outside.resolve("secret.txt"), "outside needle\n");
        Files.createSymbolicLink(root.resolve("link"), outside);
        var workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(),
                1_000_000, 1_000_000, true, 60, 1_000_000, Set.of());
        var mapper = new ObjectMapper();
        var registry = new ToolRegistry();
        new SearchToolProvider(workspaces, mapper).register(registry);
        new PatchToolProvider(workspaces, mapper).register(registry);
        String search = registry.execute("workspace_search_content", mapper.readTree("{\"query\":\"needle\",\"contextLines\":0}"));
        assertTrue(search.contains("nested/inside.txt"), search);
        assertFalse(search.contains("outside needle"), search);
        String denied = registry.execute("workspace_patch", mapper.readTree(
                "{\"file\":\"link/secret.txt\",\"hunks\":[{\"type\":\"add\",\"content\":[\"tamper\"]}]}"));
        assertTrue(denied.startsWith("error"), denied);
        assertEquals("outside needle\n", Files.readString(outside.resolve("secret.txt")));
        String success = registry.execute("workspace_patch", mapper.readTree(
                "{\"file\":\"nested/inside.txt\",\"hunks\":[{\"type\":\"add\",\"content\":[\"added\"]}]}"));
        assertTrue(success.startsWith("patched"), success);
        assertTrue(Files.readString(root.resolve("nested/inside.txt")).contains("added"));
    }
}
